package io.github.jazztong.cocam

import android.app.Activity
import android.app.AppOpsManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** Asks for what the smart guide needs, one thing after the other, then opens the phone's camera under it. */
@Composable
fun rememberGuideStarter(): () -> Unit {
    val context = LocalContext.current

    val screen = rememberLauncherForActivityResult(StartActivityForResult()) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            GuideService.start(context, result.resultCode, data)
            openPhoneCamera(context)
        }
    }
    fun askForScreen() {
        val manager = context.getSystemService(MediaProjectionManager::class.java)
        screen.launch(
            // The whole screen, so the picture is found where it really is on the display.
            if (Build.VERSION.SDK_INT >= 34) {
                manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            } else {
                manager.createScreenCaptureIntent()
            },
        )
    }
    // This settings page never returns a result code; what counts is the permission itself.
    val back = remember { OverlayWatch(context.applicationContext) }
    DisposableEffect(back) { onDispose(back::stop) }
    val overlay = rememberLauncherForActivityResult(StartActivityForResult()) {
        back.stop()
        if (Settings.canDrawOverlays(context)) askForScreen()
    }
    return {
        if (GuideService.running) {
            openPhoneCamera(context)
        } else if (Settings.canDrawOverlays(context)) {
            askForScreen()
        } else {
            back.start()
            Toast.makeText(context, R.string.guide_overlay_step, Toast.LENGTH_LONG).show()
            overlay.launch(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", context.packageName, null)),
            )
        }
    }
}

/** Comes back from the settings by itself, as soon as the user allowed to show over other apps. */
private class OverlayWatch(private val context: Context) : AppOpsManager.OnOpChangedListener {
    private val manager = context.getSystemService(AppOpsManager::class.java)
    private val main = Handler(Looper.getMainLooper())

    fun start() = manager.startWatchingMode(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, context.packageName, this)

    fun stop() {
        manager.stopWatchingMode(this)
        main.removeCallbacksAndMessages(null)
    }

    override fun onOpChanged(op: String?, packageName: String?) {
        // A moment later, so that the switch is seen to turn.
        main.postDelayed({
            if (Settings.canDrawOverlays(context)) {
                context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }, 500)
    }
}

private fun openPhoneCamera(context: Context) {
    try {
        context.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.guide_no_camera, Toast.LENGTH_LONG).show()
        GuideService.stop(context)
    }
}
