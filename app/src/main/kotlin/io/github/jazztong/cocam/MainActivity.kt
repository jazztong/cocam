package io.github.jazztong.cocam

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private var allowed by mutableStateOf(false)
    private var refused by mutableStateOf(false)

    private val request = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = it
        // After a second refusal Android stops showing its dialog; only the settings page helps then.
        refused = !it && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        DebugLog.open(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            CoCamTheme {
                if (allowed) {
                    CameraScreen()
                } else {
                    PermissionScreen(refused, onClick = {
                        if (refused) openSettings() else request.launch(Manifest.permission.CAMERA)
                    })
                }
            }
        }
        if (!hasCamera() && savedInstanceState == null) request.launch(Manifest.permission.CAMERA)
    }

    override fun onResume() {
        super.onResume()
        allowed = hasCamera()
    }

    private fun hasCamera() =
        checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun openSettings() = startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)),
    )
}

@Composable
fun CoCamTheme(content: @Composable () -> Unit) {
    MaterialTheme(darkColorScheme(primary = Good, onPrimary = Color.Black, surface = Color.Black)) {
        Surface(Modifier.fillMaxSize(), color = Color.Black, content = content)
    }
}

@Composable
private fun PermissionScreen(refused: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.permission_text), textAlign = TextAlign.Center)
        Button(onClick) {
            Text(stringResource(if (refused) R.string.permission_settings else R.string.permission_button))
        }
    }
}
