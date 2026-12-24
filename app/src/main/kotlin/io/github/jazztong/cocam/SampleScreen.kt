package io.github.jazztong.cocam

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.get
import androidx.core.graphics.scale
import io.github.jazztong.cocam.coach.Advice

/** @param advice what the picture is based on, for the words below it */
class Sample(val picture: Bitmap, advice: Advice, val turn: Int = 0, val byChatGpt: Boolean = false) {
    val advice = advice.withPerson ?: advice
}

/** The best shot as a small picture in the corner. A tap makes it large, to hold up for everyone. */
@Composable
fun SampleThumb(sample: Sample, modifier: Modifier = Modifier, onOpen: () -> Unit) {
    val name = stringResource(R.string.sample_thumb)
    Box(
        // The guide turns the picture along with the phone.
        modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.sample_show), onClick = onOpen)
            .background(Color.White, RoundedCornerShape(8.dp)).padding(2.dp).clip(RoundedCornerShape(6.dp))
            .turned(-sample.turn),
        Alignment.BottomCenter,
    ) {
        Image(sample.picture.asImageBitmap(), name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        if (sample.byChatGpt) {
            Text(
                stringResource(R.string.chatgpt),
                Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.6f)).padding(vertical = 1.dp),
                color = Good, fontSize = 10.sp, lineHeight = 13.sp, textAlign = TextAlign.Center, maxLines = 1,
            )
        }
    }
}

/** The brightness of a picture in a few patches, enough to tell one view from another. */
fun lookOf(picture: Bitmap): List<Float> {
    val side = 32
    val patch = 4
    val small = picture.scale(side, side)
    val sums = FloatArray((side / patch) * (side / patch))
    for (y in 0 until side) for (x in 0 until side) {
        sums[y / patch * (side / patch) + x / patch] += AndroidColor.green(small[x, y]).toFloat() / (patch * patch)
    }
    return sums.toList()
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
            if (sample.byChatGpt) Text(stringResource(R.string.status_drew), color = Good, fontSize = 14.sp)
            sample.advice.tip?.let { Text(it, color = Color.LightGray, fontSize = 14.sp, textAlign = TextAlign.Center) }
            Text(stringResource(R.string.sample_close), color = Color.LightGray, fontSize = 13.sp)
        }
    }
}
