package io.github.jazztong.cocam

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect

private enum class Asking { CONTROL, CHATGPT, DEBUG }

/** One button to start, and below it what is set up and what could be. */
@Composable
fun HomeScreen(onOwnCamera: () -> Unit) {
    val context = LocalContext.current
    val start = rememberGuideStarter()
    val chatGpt = remember { ChatGpt.get(context) }
    var overlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var asking by remember { mutableStateOf<Asking?>(null) }
    LifecycleResumeEffect(Unit) {
        overlay = Settings.canDrawOverlays(context)
        onPauseOrDispose {}
    }

    Box(Modifier.fillMaxSize().safeDrawingPadding(), Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 28.dp),
            Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.app_name), fontSize = 32.sp, fontWeight = FontWeight.Bold)
            Text(stringResource(R.string.home_intro), color = Quiet, fontSize = 17.sp, lineHeight = 24.sp)
            Button(start, Modifier.fillMaxWidth().padding(top = 8.dp).height(64.dp), shape = RoundedCornerShape(20.dp)) {
                val name = if (GuideService.running) R.string.home_back else R.string.home_start
                Text(stringResource(name), fontSize = 19.sp, fontWeight = FontWeight.Bold)
            }
            if (GuideService.running) {
                TextButton({ GuideService.stop(context) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.guide_stop)) }
            }
            val kept = stringResource(if (DebugLog.on) R.string.guide_debug else R.string.guide_private)
            Text(stringResource(R.string.home_reads, kept), color = Quiet, fontSize = 13.sp, lineHeight = 18.sp)

            Text(
                stringResource(R.string.menu_set_up), Modifier.padding(top = 16.dp), fontSize = 17.sp, fontWeight = FontWeight.Bold,
            )
            Step(R.string.home_overlay, R.string.home_overlay_why, overlay, R.string.debug_turn_on, start)
            if (CameraControl.isOffered(context)) {
                Step(R.string.home_control, R.string.home_control_why, CameraControl.running != null, R.string.debug_turn_on) {
                    if (CameraControl.running == null) asking = Asking.CONTROL else CameraControl.askFor(context)
                }
            }
            Step(
                R.string.home_chatgpt,
                if (chatGpt.connected && !chatGpt.pictures.ready) R.string.home_chatgpt_half else R.string.home_chatgpt_why,
                chatGpt.useful, R.string.home_connect,
            ) { asking = Asking.CHATGPT }

            Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.SpaceBetween) {
                TextButton(onOwnCamera) { Text(stringResource(R.string.home_own_camera)) }
                TextButton({ asking = Asking.DEBUG }) {
                    Text(stringResource(if (DebugLog.on) R.string.home_debug_on else R.string.debug))
                }
            }
        }
    }

    val close = { asking = null }
    when (asking) {
        Asking.CONTROL -> ControlDialog(context, close)
        Asking.CHATGPT -> ChatGptDialog(chatGpt, close)
        Asking.DEBUG -> DebugDialog(close)
        null -> Unit
    }
}

/** @param todo the word on the button while it is not done */
@Composable
private fun Step(title: Int, why: Int, done: Boolean, todo: Int, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Panel).then(
            // Starting the guide is not what a tap on something that is done should do.
            if (done && title == R.string.home_overlay) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick),
        ).padding(16.dp),
        Arrangement.spacedBy(12.dp),
        Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(stringResource(title), fontSize = 16.sp, fontWeight = FontWeight.Medium)
            Text(stringResource(why), color = Quiet, fontSize = 13.sp, lineHeight = 18.sp)
        }
        if (done) {
            Text(stringResource(R.string.home_done), color = Good, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        } else {
            Text(
                stringResource(todo),
                Modifier.background(Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 8.dp),
                fontSize = 14.sp, fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun ControlDialog(context: Context, close: () -> Unit) = AlertDialog(
    onDismissRequest = close,
    title = { Text(stringResource(R.string.home_control)) },
    text = { Text(stringResource(R.string.control_offer), Modifier.verticalScroll(rememberScrollState())) },
    confirmButton = {
        TextButton({
            close()
            CameraControl.askFor(context)
        }) { Text(stringResource(R.string.control_open)) }
    },
    dismissButton = { TextButton(close) { Text(stringResource(R.string.guide_cancel)) } },
)
