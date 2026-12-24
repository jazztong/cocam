package io.github.jazztong.cocam

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jazztong.cocam.coach.Advice

/** @param advice what the picture is based on, for the words below it */
class Sample(val picture: Bitmap, advice: Advice, val turn: Int = 0) {
    val advice = advice.withPerson ?: advice
}

/** The sample photo over the whole screen, to hold up for everyone. A tap anywhere goes back. */
@Composable
fun SampleScreen(sample: Sample, onClose: () -> Unit) {
    val resources = LocalResources.current
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .clickable(onClickLabel = stringResource(R.string.sample_close), onClick = onClose),
    ) {
        Column(
            Modifier.safeDrawingPadding().turned(-sample.turn).fillMaxSize().padding(12.dp),
            Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
            Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.sample_title), color = Good, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Box(Modifier.weight(1f, fill = false), Alignment.Center) {
                Image(
                    sample.picture.asImageBitmap(), stringResource(R.string.sample_title),
                    Modifier.aspectRatio(sample.picture.width.toFloat() / sample.picture.height)
                        .border(3.dp, Color.White).padding(3.dp),
                )
            }
            Text(
                resources.planText(sample.advice), color = Color.White, fontSize = 16.sp, textAlign = TextAlign.Center,
            )
            sample.advice.tip?.let { Text(it, color = Color.LightGray, fontSize = 14.sp, textAlign = TextAlign.Center) }
            Text(stringResource(R.string.sample_close), color = Color.LightGray, fontSize = 13.sp)
        }
    }
}
