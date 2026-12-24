package io.github.jazztong.cocam

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource

/** Connects ChatGPT, then asks it. */
@Composable
fun ChatGptChips(chatGpt: ChatGpt, onAsk: () -> Unit) {
    var explaining by remember { mutableStateOf(false) }
    if (chatGpt.connected) {
        AssistChip(
            onAsk,
            { Text(stringResource(if (chatGpt.asking) R.string.chatgpt_asking else R.string.chatgpt_ask)) },
            enabled = !chatGpt.asking,
        )
        AssistChip({ explaining = true }, { Text(stringResource(R.string.chatgpt)) })
    } else {
        AssistChip({ explaining = true }, { Text(stringResource(R.string.chatgpt_connect)) })
    }
    if (!explaining) return
    AlertDialog(
        onDismissRequest = { explaining = false },
        title = { Text(stringResource(R.string.chatgpt)) },
        text = { Text(stringResource(if (chatGpt.connected) R.string.chatgpt_using else R.string.chatgpt_explain)) },
        confirmButton = {
            TextButton({
                explaining = false
                if (chatGpt.connected) chatGpt.disconnect() else chatGpt.connect()
            }) { Text(stringResource(if (chatGpt.connected) R.string.chatgpt_disconnect else R.string.chatgpt_continue)) }
        },
        dismissButton = {
            TextButton({ explaining = false }) {
                Text(stringResource(if (chatGpt.connected) R.string.chatgpt_close else R.string.guide_cancel))
            }
        },
    )
}
