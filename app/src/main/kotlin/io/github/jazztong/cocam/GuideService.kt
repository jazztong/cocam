package io.github.jazztong.cocam

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.camera2.CameraManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.IntentCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.jazztong.cocam.cloud.wishFor
import io.github.jazztong.cocam.coach.Operator
import io.github.jazztong.cocam.coach.Box
import io.github.jazztong.cocam.coach.Panel
import io.github.jazztong.cocam.coach.KeptPicture
import io.github.jazztong.cocam.coach.Presence
import io.github.jazztong.cocam.coach.SampleTiming
import io.github.jazztong.cocam.coach.Shot
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** The smart guide: floats over the phone's camera app and coaches from what is on the screen. */
class GuideService : LifecycleService(), SavedStateRegistryOwner {
    private val savedState = SavedStateRegistryController.create(this)
    override val savedStateRegistry get() = savedState.savedStateRegistry

    private val main = Handler(Looper.getMainLooper())
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private val displays by lazy { getSystemService(DisplayManager::class.java) }
    private val tilt by lazy { TiltSensor(this) }

    private var projection: MediaProjection? = null
    private var reader: ScreenReader? = null
    private var guide: View? = null
    private var card: View? = null
    private var sample: View? = null

    /** The best shot in the corner of the picture, null while there is none. */
    private var thumb: View? = null
    private var thumbShows by mutableStateOf<Sample?>(null)
    private var thumbWanted by mutableStateOf(true)
    private var thumbArea: Box? = null

    /** Whether the menu is open. It covers the picture, so the guide waits meanwhile. */
    private var menu by mutableStateOf(false)

    /** Whether no camera is in front, which hides everything. So it starts, until it is known. */
    @Volatile private var away = true
    private var presence = Presence()

    /** Whether the app in front is a camera app, as far as the camera control can tell. */
    @Volatile private var cameraApp: Boolean? = null

    /** The cameras that some app has open. */
    private val openCameras = mutableSetOf<String>()
    private val cameras by lazy { getSystemService(CameraManager::class.java) }
    private val cameraUse = object : CameraManager.AvailabilityCallback() {
        override fun onCameraAvailable(id: String) {
            openCameras -= id
        }

        override fun onCameraUnavailable(id: String) {
            openCameras += id
        }
    }

    /** What is hidden for a moment to get a clean picture. */
    private var hiding = emptyList<View>()

    /** Since when no camera picture was on the screen, null while there is one. */
    private var lostMs: Long? = null

    private val timing = SampleTiming()
    private var taking = false
    private var screenHeight = 0
    private var screenWidth = 0

    private var seen by mutableStateOf<ScreenAdvice?>(null)
    private var shot by mutableStateOf(Shot.AUTO)
    private var zoom by mutableFloatStateOf(1f)

    private var operating: ScheduledExecutorService? = null
    private var automatic by mutableStateOf(true)
    private var stuck by mutableStateOf(false)

    /** What the camera app should be set to, since when, and when it was read last. Only touched while operating. */
    private var wish: Any? = null
    private var wishMs = 0L
    private var lookedMs = 0L

    /** What was found in the camera app last, to tell why its controls were not recognized. */
    @Volatile private var report = ""

    private val screenChanges = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit
        override fun onDisplayChanged(id: Int) {
            if (id == Display.DEFAULT_DISPLAY) measure()
        }
    }

    override fun onCreate() {
        DebugLog.open(this)
        savedState.performRestore(null)
        super.onCreate()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val consent = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_CONSENT, Intent::class.java) }
        if (intent?.action == ACTION_STOP || consent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        end()
        begin(intent.getIntExtra(EXTRA_RESULT, 0), consent)
        // Without a fresh consent there is nothing to restart.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        end()
        super.onDestroy()
    }

    private fun begin(result: Int, consent: Intent) {
        val projection = getSystemService(MediaProjectionManager::class.java).getMediaProjection(result, consent)
        if (projection == null) {
            stopSelf()
            return
        }
        this.projection = projection
        running = true
        projection.registerCallback(object : MediaProjection.Callback() {
            // The user can end screen sharing from the system, and locking the phone ends it too.
            override fun onStop() = stopSelf()
        }, main)
        reader = ScreenReader(this, projection, tilt, mainLensMm(this)) { main.post { show(it) } }
        tilt.start()
        displays.registerDisplayListener(screenChanges, main)
        cameras.registerAvailabilityCallback(cameraUse, main)
        measure()
        showWindows()
        arrange()
        main.postDelayed(::refreshThumb, SAMPLE, TICK_MS)
        DebugLog.note("Smart guide started, lens ${mainLensMm(this)} mm")
        val operator = Operator()
        operating = Executors.newSingleThreadScheduledExecutor().also {
            it.scheduleWithFixedDelay({ operate(operator) }, 1000, 700, TimeUnit.MILLISECONDS)
        }
    }

    /** Hides the guide and lets the phone rest while no camera is in front, and brings it back with the camera. */
    private fun attend() {
        presence.ownScreen = MainActivity.inFront
        presence.inUse = openCameras.isNotEmpty()
        presence.cameraApp = if (CameraControl.alsoCamera != null) true else cameraApp
        val now = presence.isAway(SystemClock.elapsedRealtime())
        DebugLog.noteChange(
            "In front", "own screen ${presence.ownScreen}, cameras open $openCameras, camera app ${presence.cameraApp}, guide hidden $now",
        )
        if (away != now) {
            away = now
            reader?.rest(now)
            if (now) {
                tilt.stop()
                seen = null
                closeSample()
                open(menu = false)
            } else {
                tilt.start()
            }
            arrange()
        }
        if (now) stopWhenForgotten(found = false)
    }

    private fun arrange() {
        for (view in listOfNotNull(guide, thumb, card)) {
            // The guide and the small picture would lie on top of the menu.
            val shows = !away && view !in hiding && (!menu || view === card)
            view.visibility = if (shows) View.VISIBLE else View.INVISIBLE
        }
    }

    private fun show(advice: ScreenAdvice?) {
        if (away) return
        seen = advice
        val reader = reader ?: return
        stopWhenForgotten(advice != null)
        if (!DebugLog.on) return
        val covered = reader.covered?.let { "%.2f to %.2f".format(Locale.ROOT, it.start, it.endInclusive) }
        DebugLog.noteChange("Camera picture", when {
            advice != null -> "${DebugLog.textOf(advice.area)}, turned ${advice.turn}, card $covered"
            reader.hidden -> "covered by the phone"
            else -> "not found, card $covered"
        })
        if (advice == null) return
        val settings = "chosen $shot, zoom $zoom${if (reader.zoomKnown) "" else " assumed"}, roll ${advice.rollDeg}"
        DebugLog.saw(advice.advice, resources.instruction(advice.advice), settings, reader::picture)
    }

    /** Reads the screen no longer than it is of use. */
    private fun stopWhenForgotten(found: Boolean) {
        val now = SystemClock.elapsedRealtime()
        val since = lostMs
        if (found) lostMs = null
        else if (since == null) lostMs = now
        else if (now - since > FORGOTTEN_MS) {
            Toast.makeText(this, R.string.guide_forgotten, Toast.LENGTH_LONG).show()
            stopSelf()
        }
    }

    private fun open(menu: Boolean) {
        this.menu = menu
        reader?.paused = menu
        arrange()
    }

    /** Sets the mode and zoom in the camera app, and keeps up with the zoom chosen there. */
    private fun operate(operator: Operator) {
        val control = CameraControl.running
        cameraApp = control?.seesCamera()
        if (away || reader?.paused != false) return
        if (control == null) {
            DebugLog.noteChange("Camera control", "not turned on")
            return
        }
        val covered = control.isCovered()
        reader?.hidden = covered
        if (covered) return
        // Reading a whole camera app is a lot of work for the phone, so it is done less often once all is set.
        val wanted = seen?.advice?.let { it.mode to it.zoom }
        val now = SystemClock.elapsedRealtime()
        if (wanted != wish) {
            wish = wanted
            wishMs = now
        } else if (now - wishMs > SET_MS && now - lookedMs < REREAD_MS) {
            return
        }
        lookedMs = now
        val look = control.look()
        if (look == null) {
            report = control.windowNames()
            DebugLog.noteChange("Camera control", "no camera app in sight")
            DebugLog.keep("Apps on the screen", report)
            main.post { stuck = true }
            return
        }
        report = look.toString()
        DebugLog.keep("Texts in the camera", report)
        DebugLog.keep("Parts of the camera", look.parts.joinToString("\n"))
        val panel = Panel.read(look.controls)
        DebugLog.noteChange(
            "Camera control",
            "modes ${panel.modes.keys} on ${panel.mode}, zooms ${panel.zooms.keys} on ${panel.zoom}, elsewhere ${panel.elsewhere}, " +
                "automatic $automatic, stuck ${operator.stuck}",
        )
        val advice = seen?.advice
        // Not while waiting for someone, so the camera is left alone until it is needed.
        val tap = if (automatic && advice?.framing != null) {
            operator.next(panel, advice.mode, advice.zoom, SystemClock.elapsedRealtime())
        } else {
            null
        }
        val guide = reader?.guide
        if (tap != null && advice != null && guide != null) {
            // The zoom matters for the shot of a person only.
            if (advice.subject != null) guide.keepShotAt(panel.zoom ?: zoom)
            DebugLog.note("Tapped ${look.controls[tap].text}, for ${advice.mode} at ${advice.zoom}")
            control.tap(look.node(tap))
        }
        val stuckNow = operator.stuck
        main.post {
            stuck = stuckNow
            panel.zoom?.let {
                zoom = it
                reader?.zoom = it
                reader?.zoomKnown = true
            }
        }
    }

    private fun end() {
        running = false
        if (reader != null) DebugLog.note("Smart guide stopped")
        operating?.shutdown()
        operating = null
        displays.unregisterDisplayListener(screenChanges)
        cameras.unregisterAvailabilityCallback(cameraUse)
        openCameras.clear()
        presence = Presence()
        cameraApp = null
        away = true
        hiding = emptyList()
        tilt.stop()
        reader?.close()
        reader = null
        projection?.stop()
        projection = null
        main.removeCallbacksAndMessages(SAMPLE)
        listOfNotNull(guide, card, sample, thumb).forEach(windows::removeView)
        thumb = null
        thumbShows = null
        // One that is still being made shows up when the guide runs again.
        if (!ChatGpt.get(this).pictures.drawing) {
            made = null
            ChatGpt.get(this).pictures.forget()
        }
        timing.forget()
        taking = false
        guide = null
        card = null
        sample = null
        seen = null
        menu = false
        lostMs = null
    }

    private fun measure() {
        val display = displays.getDisplay(Display.DEFAULT_DISPLAY) ?: return
        val size = DisplayMetrics()
        // The newer replacement needs a visual context, which a service lacks on older versions.
        @Suppress("DEPRECATION")
        display.getRealMetrics(size)
        screenHeight = size.heightPixels
        if (screenWidth != size.widthPixels) {
            // Unfolded or turned, everything is somewhere else.
            dropThumb()
            timing.forget()
        }
        screenWidth = size.widthPixels
        reader?.displayRotation = display.rotation
        reader?.watch(size.widthPixels, size.heightPixels, size.densityDpi)
    }

    private fun showWindows() {
        val guideParams = params(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        ).apply {
            height = WindowManager.LayoutParams.MATCH_PARENT
            // Above this opacity Android stops touches from reaching the camera underneath.
            alpha = 0.79f
        }
        guide = compose { ScreenGuide(seen) }.also { windows.addView(it, guideParams) }

        val cardParams = params(WindowManager.LayoutParams.MATCH_PARENT, 0).apply {
            y = (CARD_TOP_DP * resources.displayMetrics.density).roundToInt()
        }
        card = compose {
            GuideCard(
                advice = seen?.advice,
                turn = seen?.turn ?: 0,
                shot = shot,
                zoom = zoom,
                settings = cameraSettings(),
                chatGpt = ChatGpt.get(this),
                sampleShown = thumbWanted,
                menu = menu,
                actions = actions(cardParams),
            )
        }.also {
            it.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> cover(cardParams.y) }
            windows.addView(it, cardParams)
        }
    }

    private fun actions(cardParams: WindowManager.LayoutParams) = GuideActions(
        onMenu = ::open,
        onShot = {
            shot = it
            reader?.guide?.shot = it
            reader?.wake()
        },
        onZoom = {
            zoom = it
            reader?.zoom = it
            reader?.zoomKnown = true
        },
        onNextPose = {
            reader?.guide?.apply { poseTurn++ }
            reader?.wake()
        },
        onAsk = {
            open(menu = false)
            reader?.let {
                ChatGpt.get(this).ask(it.picture(), it.guide) {
                    // The guide needs a few pictures to follow the new plan.
                    thumbWanted = true
                    timing.forget()
                    if (ChatGpt.get(this).pictures.drawing) main.postDelayed(::drawPicture, SAMPLE, PLAN_MS)
                }
            }
        },
        onSample = {
            thumbWanted = !thumbWanted
            timing.forget()
            if (!thumbWanted) {
                made = null
                ChatGpt.get(this).pictures.forget()
                dropThumb()
            }
        },
        onOpenApp = { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) },
        onDrag = { dy ->
            val lowest = resources.displayMetrics.heightPixels * 0.8f
            cardParams.y = (cardParams.y + dy).coerceIn(0f, lowest).roundToInt()
            card?.let { windows.updateViewLayout(it, cardParams) }
            cover(cardParams.y)
        },
        onClose = ::stopSelf,
    )

    private fun cameraSettings() = when {
        !CameraControl.isOffered(this) -> CameraSettings()
        CameraControl.running == null -> CameraSettings(ControlState.NOT_ALLOWED) { CameraControl.askFor(this) }
        !automatic -> CameraSettings(ControlState.BY_HAND) { automatic = true }
        !stuck -> CameraSettings(ControlState.AUTOMATIC) { automatic = false }
        else -> CameraSettings(ControlState.LOST) {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Co Cam", report))
            Toast.makeText(this, R.string.camera_copied, Toast.LENGTH_LONG).show()
        }
    }

    /** Keeps the small picture up to date. */
    private fun refreshThumb() {
        val reader = reader ?: return
        main.postDelayed(::refreshThumb, SAMPLE, TICK_MS)
        attend()
        if (!thumbWanted && made == null || taking || sample != null || menu) return
        val now = seen
        if (now == null) {
            dropThumb()
            timing.forget()
            return
        }
        if (thumb != null && thumbArea != now.area) {
            // Another app, or the phone was unfolded.
            dropThumb()
            timing.forget()
        }
        if (made != null && reader.clear && !ChatGpt.get(this).pictures.drawing) {
            val look = reader.look()
            if (look != null && kept?.outdated(look, SystemClock.elapsedRealtime()) == true) {
                made = null
                dropThumb()
                timing.forget()
            }
        }
        made?.let {
            thumbWanted = true
            if (thumbShows !== it) showThumb(it, now.area, reader)
            return
        }
        if (!reader.clear) return
        val look = reader.look() ?: return
        if (timing.due(now.advice, look, SystemClock.elapsedRealtime(), listOf(now.area, now.turn))) takeSample(reader)
    }

    /** Draws what the scene could become. */
    private fun takeSample(reader: ScreenReader) = takeClean(reader) { from, picture ->
        Thread {
            val photo = if (from == null || picture == null) null else samplePhoto(picture, from.advice)
            main.post {
                // The guide may have been stopped in the meantime.
                if (this.reader !== reader) return@post
                taking = false
                if (photo == null || from == null || menu) timing.forget()
                else if (thumbWanted && made == null) showThumb(Sample(photo, from.advice, from.turn), from.area, reader)
            }
        }.start()
    }

    /** Has ChatGPT make a picture of what the scene could become. */
    private fun drawPicture() {
        val reader = reader ?: return
        if (!ChatGpt.get(this).pictures.drawing) return
        if (taking || sample != null || menu || !reader.clear) {
            main.postDelayed(::drawPicture, SAMPLE, TICK_MS)
            return
        }
        takeClean(reader) { from, picture ->
            taking = false
            if (from == null) {
                main.postDelayed(::drawPicture, SAMPLE, TICK_MS)
                return@takeClean
            }
            val asked = SystemClock.elapsedRealtime()
            ChatGpt.get(this).pictures.draw(picture, wishFor(from.advice)) {
                kept = picture?.let { KeptPicture(lookOf(it), asked) }
                made = Sample(it, from.advice, from.turn, byChatGpt = true)
            }
        }
    }

    /** Hides the guide for a moment, to get a clean picture of the scene. The caller ends [taking]. */
    private fun takeClean(reader: ScreenReader, use: (ScreenAdvice?, Bitmap?) -> Unit) {
        taking = true
        val area = seen?.area
        val onPicture = card.takeIf { area != null && (reader.covered?.endInclusive ?: 0f) > area.top + 0.01f }
        hiding = listOfNotNull(guide, thumb, onPicture)
        arrange()
        val since = SystemClock.elapsedRealtime()
        fun whenClean() {
            val waited = SystemClock.elapsedRealtime() - since
            if (reader.seenMs < since + CLEAN_MS && waited < GIVE_UP_MS) {
                if (waited >= CLEAN_MS) reader.wake()
                main.postDelayed(::whenClean, SAMPLE, 50)
                return
            }
            val from = seen.takeIf { reader.clear }
            val picture = reader.picture()
            hiding = emptyList()
            arrange()
            use(from, picture)
        }
        whenClean()
    }

    /** In an upper corner of the picture, away from where the person should be. */
    private fun showThumb(shown: Sample, area: Box, reader: ScreenReader) {
        if (screenWidth == 0 || screenHeight == 0) return
        val long = minOf(area.width * screenWidth, area.height * screenHeight) * THUMB
        val picture = shown.picture
        val scale = long / maxOf(picture.width, picture.height)
        val upright = shown.turn % 180 == 0
        val width = ((if (upright) picture.width else picture.height) * scale).roundToInt()
        val height = ((if (upright) picture.height else picture.width) * scale).roundToInt()
        val margin = (THUMB_MARGIN_DP * resources.displayMetrics.density).roundToInt()
        val onRight = !upright || (shown.advice.target?.centerX ?: 0f) <= 0.55f
        val left = if (onRight) (area.right * screenWidth).roundToInt() - width - margin
        else (area.left * screenWidth).roundToInt() + margin
        val top = (maxOf(area.top, reader.covered?.endInclusive?.takeIf { it < area.bottom - 0.3f } ?: 0f) * screenHeight).roundToInt() + margin

        val params = params(width, WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS).apply {
            this.height = height
            x = left
            y = top
        }
        thumbShows = shown
        thumbArea = area
        reader.patch = Box(
            left.toFloat() / screenWidth, top.toFloat() / screenHeight,
            (left + width).toFloat() / screenWidth, (top + height).toFloat() / screenHeight,
        )
        val old = thumb
        if (old != null) {
            windows.updateViewLayout(old, params)
            return
        }
        thumb = compose {
            thumbShows?.let { SampleThumb(it, Modifier.fillMaxSize()) { open(it, reader) } }
        }.also { windows.addView(it, params) }
    }

    private fun dropThumb() {
        thumb?.let(windows::removeView)
        thumb = null
        thumbShows = null
        reader?.patch = null
    }

    private fun open(shown: Sample, reader: ScreenReader) {
        if (sample != null) return
        reader.paused = true
        val params = params(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
            .apply { height = WindowManager.LayoutParams.MATCH_PARENT }
        sample = compose {
            SampleScreen(shown, ::closeSample)
        }.also { windows.addView(it, params) }
    }

    private fun closeSample() {
        sample?.let(windows::removeView)
        sample = null
        reader?.paused = false
    }

    /** Tells the reader which rows of the screen the card hides. */
    private fun cover(top: Int) {
        val height = card?.height ?: return
        if (screenHeight > 0) reader?.covered = top.toFloat() / screenHeight..(top + height).toFloat() / screenHeight
    }

    private fun params(width: Int, flags: Int) = WindowManager.LayoutParams(
        width,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (Build.VERSION.SDK_INT >= 30) {
            // Cover the whole display, so positions match the copy of the screen.
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
    }

    private fun compose(content: @Composable () -> Unit) = ComposeView(this).apply {
        setViewTreeLifecycleOwner(this@GuideService)
        setViewTreeSavedStateRegistryOwner(this@GuideService)
        setContent(content)
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.guide_title), NotificationManager.IMPORTANCE_LOW),
        )
        val stop = PendingIntent.getService(
            this, 0, Intent(this, GuideService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_foreground)
            .setContentTitle(getString(R.string.guide_running))
            .addAction(Notification.Action.Builder(null, getString(R.string.guide_stop), stop).build())
            .build()
    }

    companion object {
        var running by mutableStateOf(false)
            private set

        /**
         * What ChatGPT made. It stays while the camera is in the same place, because it takes a while and costs usage.
         * It is not lost when the guide is started again meanwhile.
         */
        private var made: Sample? = null
        private var kept: KeptPicture? = null

        private const val ACTION_STOP = "stop"
        private const val EXTRA_RESULT = "result"
        private const val EXTRA_CONSENT = "consent"
        private const val CHANNEL = "guide"
        private const val NOTIFICATION_ID = 1

        /** Marks delayed work for the sample photo. */
        private val SAMPLE = Any()

        /** Until the copy of the screen no longer has the guide on it. */
        private const val CLEAN_MS = 250L
        private const val GIVE_UP_MS = 2500L
        private const val TICK_MS = 400L
        private const val SET_MS = 6000L
        private const val REREAD_MS = 2000L
        private const val FORGOTTEN_MS = 5 * 60_000L

        /** The long side of the small picture, as a part of the short side of the camera's picture. */
        private const val THUMB = 0.38f
        private const val THUMB_MARGIN_DP = 8

        /** Leaves the card inside the black bar that most camera apps have above their picture. */
        private const val CARD_TOP_DP = 34

        /** @param consent what Android returned when the user agreed to share the screen */
        fun start(context: Context, result: Int, consent: Intent) {
            context.startForegroundService(
                Intent(context, GuideService::class.java)
                    .putExtra(EXTRA_RESULT, result)
                    .putExtra(EXTRA_CONSENT, consent),
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, GuideService::class.java))
        }
    }
}
