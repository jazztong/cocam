package io.github.jazztong.cocam

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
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

@Composable
fun DebugMode() {
    var explaining by remember { mutableStateOf(false) }
    FilterChip(DebugLog.on, { explaining = true }, { Text(stringResource(R.string.debug)) })
    if (explaining) DebugDialog { explaining = false }
}

/** Turns the [DebugLog] on and off, and sends what it kept. */
@Composable
fun DebugDialog(close: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.debug)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Text(stringResource(if (DebugLog.on) R.string.debug_using else R.string.debug_explain))
                if (DebugLog.on) {
                    Button({
                        close()
                        DebugReport.send(context)
                    }) { Text(stringResource(R.string.debug_send)) }
                    OutlinedButton({
                        close()
                        DebugLog.turn(context, false)
                    }) { Text(stringResource(R.string.debug_turn_off)) }
                }
            }
        },
        confirmButton = {
            if (!DebugLog.on) {
                TextButton({
                    close()
                    DebugLog.turn(context, true)
                }) { Text(stringResource(R.string.debug_turn_on)) }
            }
        },
        dismissButton = { TextButton(close) { Text(stringResource(R.string.chatgpt_close)) } },
    )
}
