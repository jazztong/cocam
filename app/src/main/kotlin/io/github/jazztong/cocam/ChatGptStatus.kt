package io.github.jazztong.cocam

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

enum class ChatGptStatus(val label: Int, val color: Color, val working: Boolean = false) {
    OFF(R.string.status_off, Color.Gray),
    ADVICE_ONLY(R.string.status_advice_only, Color.White),
    READY(R.string.status_ready, Color.White),
    LOOKING(R.string.status_looking, Adjust, working = true),
    DRAWING(R.string.status_drawing, Adjust, working = true),
    ADVISED(R.string.status_advised, Good),
    DREW(R.string.status_drew, Good),
    FAILED(R.string.status_failed, Color(0xFFFF8A80)),
}

/** Whether there is something to tell now. What is done is only told for a while, so that it does not stay in the way. */
@Composable
fun isNews(status: ChatGptStatus): Boolean {
    val lasts = when (status) {
        ChatGptStatus.OFF, ChatGptStatus.ADVICE_ONLY, ChatGptStatus.READY -> return false
        ChatGptStatus.LOOKING, ChatGptStatus.DRAWING -> return true
        ChatGptStatus.ADVISED, ChatGptStatus.DREW -> 8_000L
        ChatGptStatus.FAILED -> 30_000L
    }
    val fresh by produceState(true, status) {
        value = true
        delay(lasts)
        value = false
    }
    return fresh
}

/** Tells at a glance whether ChatGPT is on, busy, done or failed. */
@Composable
fun ChatGptLine(status: ChatGptStatus, modifier: Modifier = Modifier, onWhy: () -> Unit) {
    val text = if (status.working) {
        val seconds by produceState(0, status) {
            while (true) {
                delay(1000)
                value++
            }
        }
        stringResource(status.label, seconds)
    } else {
        stringResource(status.label)
    }
    Text(
        text,
        // Not a button to screen readers, for the same reason as the line with the settings.
        if (status == ChatGptStatus.FAILED) modifier.pointerInput(Unit) { detectTapGestures { onWhy() } } else modifier,
        color = status.color, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium,
        maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}
