package io.github.jazztong.cocam

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun AskChatGpt(chatGpt: ChatGpt, onAsk: () -> Unit) = AssistChip(
    onAsk,
    {
        val label = when {
            chatGpt.asking -> R.string.chatgpt_asking
            chatGpt.pictures.drawing -> R.string.pictures_busy
            else -> R.string.chatgpt_ask
        }
        Text(stringResource(label))
    },
    enabled = !chatGpt.busy,
)

@Composable
fun ChatGptAccount(chatGpt: ChatGpt) {
    var explaining by remember { mutableStateOf(false) }
    val label = if (chatGpt.useful) R.string.chatgpt else R.string.chatgpt_connect
    AssistChip({ explaining = true }, { Text(stringResource(label)) })
    if (explaining) ChatGptDialog(chatGpt) { explaining = false }
}

/** Connects ChatGPT, for plans and for pictures, and disconnects it. */
@Composable
fun ChatGptDialog(chatGpt: ChatGpt, close: () -> Unit) {
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.chatgpt)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Text(stringResource(if (chatGpt.connected) R.string.chatgpt_using else R.string.chatgpt_explain))
                // Until then it comes by itself after connecting.
                if (chatGpt.useful || chatGpt.pictures.signingIn) {
                    HorizontalDivider()
                    PictureSetUp(chatGpt.pictures)
                }
            }
        },
        confirmButton = {
            TextButton({
                close()
                if (chatGpt.connected) chatGpt.disconnect() else chatGpt.connect()
            }) { Text(stringResource(if (chatGpt.connected) R.string.chatgpt_disconnect else R.string.chatgpt_continue)) }
        },
        dismissButton = {
            TextButton(close) {
                Text(stringResource(if (chatGpt.connected) R.string.chatgpt_close else R.string.guide_cancel))
            }
        },
    )
}

@Composable
private fun PictureSetUp(pictures: Pictures) {
    Text(stringResource(R.string.pictures_title), fontWeight = FontWeight.Bold)
    Text(
        stringResource(
            when {
                pictures.signingIn -> R.string.pictures_waiting
                pictures.ready -> R.string.pictures_using
                else -> R.string.pictures_explain
            },
        ),
    )
    pictures.problem?.let {
        Text(stringResource(it), color = Adjust)
        // For a report, because this can fail in ways that only show on one kind of phone.
        if (pictures.detail.isNotBlank()) {
            SelectionContainer { Text(pictures.detail, fontSize = 11.sp, lineHeight = 14.sp) }
        }
    }
    when {
        pictures.signingIn -> OutlinedButton(pictures::cancel) { Text(stringResource(R.string.guide_cancel)) }
        pictures.ready -> OutlinedButton(pictures::remove) { Text(stringResource(R.string.pictures_remove)) }
        else -> OutlinedButton(pictures::setUp) { Text(stringResource(R.string.pictures_set_up)) }
    }
}
