package io.github.jazztong.cocam

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** Explains the smart guide, asks for what it needs, then opens the phone's camera under it. */
@Composable
fun rememberGuideStarter(): () -> Unit {
    val context = LocalContext.current
    var explaining by remember { mutableStateOf(false) }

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
    val overlay = rememberLauncherForActivityResult(StartActivityForResult()) {
        if (Settings.canDrawOverlays(context)) askForScreen()
    }

    if (explaining) {
        val allowed = Settings.canDrawOverlays(context)
        AlertDialog(
            onDismissRequest = { explaining = false },
            title = { Text(stringResource(R.string.guide_title)) },
            text = {
                val next = if (allowed) "" else "\n\n" + stringResource(R.string.guide_overlay_step)
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    val kept = stringResource(if (DebugLog.on) R.string.guide_debug else R.string.guide_private)
                    Text(stringResource(R.string.guide_explain, kept) + next)
                    if (CameraControl.running == null && CameraControl.isOffered(context)) {
                        Text(stringResource(R.string.control_offer), Modifier.padding(top = 20.dp))
                        TextButton({ context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                            Text(stringResource(R.string.control_open))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton({
                    explaining = false
                    if (allowed) {
                        askForScreen()
                    } else {
                        overlay.launch(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.fromParts("package", context.packageName, null),
                            ),
                        )
                    }
                }) { Text(stringResource(R.string.guide_start)) }
            },
            dismissButton = {
                TextButton({ explaining = false }) { Text(stringResource(R.string.guide_cancel)) }
            },
        )
    }
    return { explaining = true }
}

private fun openPhoneCamera(context: Context) {
    try {
        context.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, R.string.guide_no_camera, Toast.LENGTH_LONG).show()
        GuideService.stop(context)
    }
}
