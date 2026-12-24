package io.github.jazztong.cocam

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Shot

private val ZOOMS = listOf(1f, 2f, 3f, 0.6f)

/** NOT_ALLOWED until the user turns it on in the phone's settings, LOST when the camera's controls were not found. */
enum class ControlState { NOT_OFFERED, NOT_ALLOWED, BY_HAND, AUTOMATIC, LOST }

/** @param onTap what a tap on the settings does, null for nothing */
class CameraSettings(val control: ControlState = ControlState.NOT_OFFERED, val onTap: (() -> Unit)? = null)

/** The outline, laid exactly over the picture of the camera app below. */
@Composable
fun ScreenGuide(seen: ScreenAdvice?) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (seen != null) {
            val area = seen.area
            GuideOverlay(
                seen.advice, seen.rollDeg,
                Modifier.offset(maxWidth * area.left, maxHeight * area.top)
                    .size(maxWidth * area.width, maxHeight * area.height).clipToBounds().turned(-seen.turn),
            )
        }
    }
}

/**
 * What to do next, in a bar that can be dragged out of the way.
 *
 * @param settings who sets the camera
 * @param turn how far the camera's picture has to be turned to be upright; the text turns along with the phone
 */
@Composable
fun GuideCard(
    advice: Advice?,
    turn: Int,
    shot: Shot,
    zoom: Float,
    onShot: (Shot) -> Unit,
    onZoom: (Float) -> Unit,
    onNextPose: () -> Unit,
    settings: CameraSettings,
    chatGpt: ChatGpt,
    onAsk: () -> Unit,
    sampleShown: Boolean,
    onSample: () -> Unit,
    onDrag: (Float) -> Unit,
    onClose: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val drag by rememberUpdatedState(onDrag)
    val ready = advice?.ready == true
    LaunchedEffect(ready) { if (ready) haptics.performHapticFeedback(HapticFeedbackType.LongPress) }

    val icon = @Composable {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            MoveIcon(advice?.instruction?.move, if (ready) Good else Adjust, Modifier.size(28.dp), advice?.shot)
            ShotScore(advice)
        }
    }
    val plan = @Composable {
        // ChatGPT chooses the shot itself, and there is no room for both.
        if (chatGpt.useful) {
            CardButton(if (chatGpt.busy) "…" else "AI", stringResource(R.string.chatgpt_ask), onAsk)
        } else {
            val shotName = stringResource(shot.label)
            CardButton(shotName, stringResource(R.string.guide_shot, shotName)) {
                onShot(SHOT_CHOICES[(SHOT_CHOICES.indexOf(shot) + 1) % SHOT_CHOICES.size])
            }
        }
    }
    val zoomed = @Composable {
        CardButton("${zoomLabel(zoom)}×", stringResource(R.string.guide_zoom, zoomLabel(zoom))) {
            onZoom(ZOOMS[(ZOOMS.indexOf(zoom) + 1) % ZOOMS.size])
        }
    }
    val sample = @Composable { CardButton("🖼", stringResource(if (sampleShown) R.string.sample_hide else R.string.sample_on), onSample) }
    val close = @Composable { CardButton("✕", stringResource(R.string.guide_stop), onClose) }

    Box(Modifier.fillMaxWidth(), Alignment.TopCenter) {
        // Plain black, so the bar is not mistaken for part of the camera's picture.
        val card = Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 8.dp)
            .background(Color.Black, RoundedCornerShape(16.dp))
            .pointerInput(Unit) { detectVerticalDragGestures { _, dy -> drag(dy) } }
        if (turn % 180 == 0) {
            Row(
                card.turned(-turn).padding(horizontal = 10.dp, vertical = 5.dp).heightIn(max = 72.dp),
                Arrangement.spacedBy(8.dp),
                Alignment.CenterVertically,
            ) {
                icon()
                CardText(advice, settings, chatGpt, Modifier.weight(1f), lines = 4)
                PoseButton(advice, onNextPose)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    plan()
                    zoomed()
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    close()
                    sample()
                }
            }
        } else {
            Column(
                card.height(104.dp).turned(-turn).fillMaxSize().padding(horizontal = 6.dp, vertical = 10.dp),
                Arrangement.spacedBy(8.dp),
                Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
                    icon()
                    PoseButton(advice, onNextPose)
                }
                CardText(advice, settings, chatGpt, Modifier.weight(1f).fillMaxWidth(), lines = 9)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    plan()
                    zoomed()
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    sample()
                    close()
                }
            }
        }
    }
}

/** @param lines how many fit in all */
@Composable
private fun CardText(advice: Advice?, settings: CameraSettings, chatGpt: ChatGpt, modifier: Modifier, lines: Int) {
    val resources = LocalResources.current
    val text = advice?.let(resources::instruction) ?: stringResource(R.string.guide_searching)
    val onTap by rememberUpdatedState(settings.onTap)
    var used by remember(text) { mutableIntStateOf(1) }
    Column(modifier, Arrangement.Center) {
        Text(
            text, color = if (advice?.ready == true) Good else Adjust,
            fontSize = 16.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold,
            maxLines = lines - 2, overflow = TextOverflow.Ellipsis, onTextLayout = { used = it.lineCount },
        )
        ChatGptLine(chatGpt.status, onWhy = chatGpt::sayWhy)
        if (advice == null) return@Column
        Text(
            resources.settings(advice, settings.control),
            // Not a button to screen readers: its minimum size would cover the instruction above it.
            Modifier.pointerInput(Unit) { detectTapGestures { onTap?.invoke() } },
            color = Color.White, fontSize = 12.sp, lineHeight = 15.sp,
            fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        // A long instruction leaves no room for more.
        val left = lines - used - 2
        if (left < 1) return@Column
        val box = if (advice.framing != null && !advice.ready) stringResource(R.string.fill_with_box) else null
        (resources.detail(advice) ?: box ?: resources.planText(advice)).let {
            Text(
                it, color = Color.LightGray, fontSize = 12.sp, lineHeight = 15.sp,
                maxLines = left, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** How good the photo would be now, so that everyone sees each correction pay off. */
@Composable
fun ShotScore(advice: Advice?) {
    val score = advice?.score ?: return
    val description = stringResource(R.string.score, score)
    Text(
        "$score/10", Modifier.semantics { contentDescription = description },
        color = if (score >= 9) Good else Adjust, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1,
    )
}

/** The pose to copy. It is kept off the picture, where it could be taken for a real person. */
@Composable
private fun PoseButton(advice: Advice?, onNextPose: () -> Unit) {
    val nextPose = stringResource(R.string.next_pose)
    val pose = advice?.pose
    Box(
        Modifier.size(36.dp, 62.dp).border(1.dp, Color.DarkGray, RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onNextPose)
            .semantics { contentDescription = nextPose }.padding(4.dp),
        Alignment.Center,
    ) {
        if (pose != null) PoseFigure(pose, Modifier.fillMaxSize())
        else Text(stringResource(R.string.pose_natural), color = Color.White, fontSize = 12.sp)
    }
}

@Composable
private fun CardButton(text: String, description: String, onClick: () -> Unit) {
    Box(
        Modifier.widthIn(min = 40.dp).height(33.dp).border(1.dp, Color.DarkGray, RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .padding(horizontal = 8.dp),
        Alignment.Center,
    ) { Text(text, color = Color.White, fontSize = 13.sp, maxLines = 1) }
}
