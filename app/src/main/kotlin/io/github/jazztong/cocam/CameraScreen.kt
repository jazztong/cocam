package io.github.jazztong.cocam

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.jazztong.cocam.coach.Shot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CameraScreen() {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val resources = LocalResources.current
    val haptics = LocalHapticFeedback.current

    var shot by rememberSaveable { mutableStateOf(Shot.AUTO) }
    var voiceOn by rememberSaveable { mutableStateOf(false) }
    var autoShutter by rememberSaveable { mutableStateOf(false) }

    val session = remember { CameraSession(context.applicationContext) }
    val voice = remember { Voice(context.applicationContext) }
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    session.guide.shot = shot

    DisposableEffect(session) {
        onDispose {
            session.close()
            voice.close()
        }
    }
    FollowDisplayRotation(session::rotateTo)
    LaunchedEffect(session) { session.start(owner, previewView) }
    LifecycleResumeEffect(session) {
        session.startSensors()
        onPauseOrDispose {
            session.stopSensors()
            voice.hush()
        }
    }

    val shoot = {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        session.takePhoto(previewView.bitmap)
    }

    val chatGpt = remember { ChatGpt.get(context) }
    val startGuide = rememberGuideStarter()
    var sample by remember { mutableStateOf<Sample?>(null) }
    val advice = session.advice
    val move = advice?.instruction?.move
    val ready = advice?.ready == true
    LaunchedEffect(ready, autoShutter, sample == null) {
        if (!ready || sample != null) return@LaunchedEffect
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        if (autoShutter) {
            // Long enough for everyone to settle; moving away cancels it.
            delay(800)
            shoot()
        }
    }
    LaunchedEffect(session.notice, session.saving) {
        if (session.notice != null && !session.saving) {
            delay(5000)
            session.clearNotice()
        }
    }
    LaunchedEffect(move, voiceOn) {
        if (!voiceOn) {
            voice.hush()
            return@LaunchedEffect
        }
        delay(400)
        while (true) {
            session.advice?.let { voice.say(resources.instruction(it)) }
            delay(6000)
        }
    }

    val scope = rememberCoroutineScope()
    val showSample: () -> Unit = {
        val picture = previewView.bitmap
        val now = session.advice
        scope.launch {
            val photo = if (picture == null || now == null) null
            else withContext(Dispatchers.Default) { samplePhoto(picture, now) }
            if (photo != null && now != null) sample = Sample(photo, now)
            else Toast.makeText(context, R.string.sample_nothing, Toast.LENGTH_LONG).show()
        }
    }

    CameraLayout(
        state = CameraState(
            advice = advice,
            rollDeg = session.rollDeg,
            aspect = session.aspect,
            zoom = session.zoom,
            zoomRange = session.zoomRange,
            shot = shot,
            voice = voiceOn,
            autoShutter = autoShutter,
            failed = session.failed,
            thumbnail = session.thumbnail,
            saving = session.saving,
            notice = session.notice,
            chatGpt = chatGpt,
        ),
        actions = CameraActions(
            onShot = {
                shot = it
                session.zoomTo(suggestedZoom(it))
            },
            onZoom = session::zoomTo,
            onNextPose = { session.guide.poseTurn++ },
            onVoice = { voiceOn = it },
            onAutoShutter = { autoShutter = it },
            onShutter = shoot,
            onSmartGuide = startGuide,
            onAskChatGpt = {
                shot = Shot.AUTO
                chatGpt.ask(previewView.bitmap, session.guide) {
                    scope.launch {
                        // The guide needs a few pictures to follow the new plan.
                        delay(SETTLE_MS)
                        showSample()
                    }
                }
            },
            onSample = showSample,
            onOpenPhoto = { session.lastPhoto?.let { openPhoto(context, it) } },
        ),
        preview = { AndroidView({ previewView }, Modifier.fillMaxSize()) },
    )
    sample?.let {
        BackHandler { sample = null }
        SampleScreen(it) { sample = null }
    }
}

/** How long the guide takes to follow a new plan. */
const val SETTLE_MS = 900L

/** The zoom that puts the photographer at a flattering distance for each shot. */
private fun suggestedZoom(shot: Shot) = when (shot) {
    Shot.CLOSE_UP -> 3f
    Shot.SCENIC, Shot.FULL_BODY, Shot.HALF_BODY -> 2f
    Shot.AUTO, Shot.VIEW, Shot.UPPER_BODY, Shot.GROUP -> 1f
}

/** A display listener, because turning a phone upside down changes nothing else. */
@Composable
private fun FollowDisplayRotation(onRotation: (Int) -> Unit) {
    val view = LocalView.current
    val context = LocalContext.current
    DisposableEffect(view) {
        val manager = context.getSystemService(DisplayManager::class.java)
        val update = { view.display?.let { onRotation(it.rotation) } }
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) = Unit
            override fun onDisplayRemoved(id: Int) = Unit
            override fun onDisplayChanged(id: Int) {
                update()
            }
        }
        manager.registerDisplayListener(listener, null)
        update()
        onDispose { manager.unregisterDisplayListener(listener) }
    }
}

private fun openPhoto(context: Context, uri: Uri) {
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "image/jpeg")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // No gallery installed; the photo is still saved.
    }
}
