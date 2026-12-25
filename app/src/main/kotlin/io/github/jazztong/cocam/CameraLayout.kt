package io.github.jazztong.cocam

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Check
import io.github.jazztong.cocam.coach.Move
import io.github.jazztong.cocam.coach.Shot

val Good = Color(0xFF5BE38B)
val Adjust = Color(0xFFFFC44D)
val Panel = Color(0xFF1B2026)
val Quiet = Color(0xFFB8C0C8)

data class CameraState(
    val advice: Advice?,
    val rollDeg: Float,
    val aspect: Float,
    val zoom: Float,
    val zoomRange: ClosedFloatingPointRange<Float>,
    val shot: Shot,
    val voice: Boolean = false,
    val autoShutter: Boolean = false,
    val failed: Boolean = false,
    val thumbnail: Bitmap? = null,
    val saving: Boolean = false,
    val notice: String? = null,
    val chatGpt: ChatGpt? = null,
    val sample: Sample? = null,
    val sampleShown: Boolean = true,
)

class CameraActions(
    val onShot: (Shot) -> Unit = {},
    val onZoom: (Float) -> Unit = {},
    val onNextPose: () -> Unit = {},
    val onVoice: (Boolean) -> Unit = {},
    val onAutoShutter: (Boolean) -> Unit = {},
    val onShutter: () -> Unit = {},
    val onSmartGuide: () -> Unit = {},
    val onAskChatGpt: () -> Unit = {},
    val onSample: (Boolean) -> Unit = {},
    val onOpenSample: () -> Unit = {},
    val onOpenPhoto: () -> Unit = {},
)

/** The picture takes the full width of a narrow screen. On a wide or unfolded one the controls sit beside it. */
@Composable
fun CameraLayout(state: CameraState, actions: CameraActions, preview: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        if (maxWidth > 600.dp || maxWidth > maxHeight) {
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight(), Alignment.Center) { Picture(state, actions, preview = preview) }
                Column(Modifier.width(280.dp).fillMaxHeight().padding(12.dp)) {
                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()),
                        Arrangement.spacedBy(12.dp),
                    ) {
                        InstructionCard(state)
                        Checks(state.advice)
                        Shots(state, actions)
                        Options(state, actions)
                        SetUp(state)
                    }
                    Zooms(state, actions)
                    Shutter(state, actions)
                }
            }
        } else {
            var more by rememberSaveable { mutableStateOf(false) }
            Column(Modifier.fillMaxSize()) {
                InstructionCard(state, Modifier.padding(horizontal = 8.dp), compact = true)
                Box(Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp), Alignment.Center) {
                    Picture(
                        state, actions,
                        { Zooms(state, actions, compact = true) },
                        preview,
                    )
                    if (more) {
                        Column(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                                .background(Panel, RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
                                .padding(vertical = 12.dp),
                            Arrangement.spacedBy(6.dp),
                        ) {
                            Shots(state, actions)
                            Options(state, actions, everything = false)
                            SetUp(state)
                        }
                    }
                }
                Chips {
                    NextPose(actions)
                    state.chatGpt?.let { if (it.useful) AskChatGpt(it, actions.onAskChatGpt) }
                    FilterChip(more, { more = !more }, { Text(stringResource(R.string.more)) })
                }
                Shutter(state, actions)
            }
        }
    }
}

@Composable
private fun Picture(
    state: CameraState, actions: CameraActions, controls: @Composable BoxScope.() -> Unit = {}, preview: @Composable () -> Unit,
) {
    val zoom by rememberUpdatedState(state.zoom)
    val onZoom by rememberUpdatedState(actions.onZoom)
    Box(
        Modifier.aspectRatio(state.aspect).clip(RoundedCornerShape(12.dp)).pointerInput(Unit) {
            detectTransformGestures { _, _, change, _ -> if (change != 1f) onZoom(zoom * change) }
        },
    ) {
        preview()
        GuideOverlay(state.advice, state.rollDeg, Modifier.fillMaxSize(), figure = true)
        Column(
            Modifier.align(Alignment.TopCenter).padding(8.dp)
                .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            state.advice?.let {
                Text(LocalResources.current.planText(it), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            state.chatGpt?.let { if (isNews(it.status)) ChatGptLine(it.status, onWhy = it::sayWhy) }
        }
        state.sample?.let {
            // Away from where the person should be, and below the name of the plan.
            val onRight = (it.advice.target?.centerX ?: 0f) <= 0.55f
            val tall = it.picture.height > it.picture.width
            SampleThumb(
                it,
                Modifier.align(if (onRight) Alignment.TopEnd else Alignment.TopStart).padding(top = 56.dp, start = 8.dp, end = 8.dp)
                    .fillMaxWidth(if (tall) 0.28f else 0.36f).aspectRatio(it.picture.width.toFloat() / it.picture.height),
                actions.onOpenSample,
            )
        }
        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)) { controls() }
        // The picture blinks, as a sign that the shutter was pressed.
        val blink by animateFloatAsState(if (state.saving) 0.6f else 0f, tween(120), label = "blink")
        if (blink > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = blink)))
        state.notice?.let {
            Text(
                it,
                Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = 60.dp)
                    .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                fontSize = 15.sp, textAlign = TextAlign.Center,
            )
        }
        if (state.failed) {
            Text(
                stringResource(R.string.camera_failed),
                Modifier.align(Alignment.Center).padding(24.dp),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun InstructionCard(state: CameraState, modifier: Modifier = Modifier, compact: Boolean = false) {
    val resources = LocalResources.current
    val advice = state.advice
    val color = if (advice?.ready == true) Good else Adjust
    Row(
        // The same height with one line or two, so the picture does not jump.
        modifier.fillMaxWidth().heightIn(min = if (compact) 64.dp else 84.dp)
            .background(Panel, RoundedCornerShape(16.dp)).padding(if (compact) 8.dp else 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            val pose = advice?.pose?.takeIf { advice.instruction.move == Move.POSE }
            val together = advice?.arrangement?.takeIf { advice.instruction.move == Move.POSE && !advice.facesHidden }
            if (together != null) ArrangementFigure(together, if (compact) Modifier.size(56.dp, 46.dp) else Modifier.size(72.dp, 60.dp))
            else if (pose != null) PoseFigure(pose, if (compact) Modifier.size(30.dp, 46.dp) else Modifier.size(38.dp, 60.dp))
            else MoveIcon(advice?.instruction?.move, color, Modifier.size(if (compact) 32.dp else 48.dp), advice?.shot)
            ShotScore(advice)
        }
        Column(Modifier.weight(1f)) {
            Text(
                advice?.let(resources::instruction) ?: stringResource(R.string.looking),
                color = color, fontSize = if (compact) 18.sp else 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold,
            )
            advice?.let(resources::detail)?.let { Text(it, color = Quiet, fontSize = 14.sp, lineHeight = 18.sp) }
        }
    }
}

@Composable
private fun Checks(advice: Advice?, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        for (check in Check.entries) {
            val passed = advice != null && check in advice.passed
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(10.dp)
                        .then(
                            if (passed) Modifier.background(Good, CircleShape)
                            else Modifier.border(2.dp, if (advice?.subject == null) Quiet else Adjust, CircleShape),
                        ),
                )
                Text(stringResource(check.label), color = if (passed) Good else Quiet, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun Shots(state: CameraState, actions: CameraActions) = Chips(R.string.menu_shot) {
    for (shot in SHOT_CHOICES) {
        FilterChip(state.shot == shot, { actions.onShot(shot) }, { Text(stringResource(shot.label)) })
    }
}

@Composable
private fun NextPose(actions: CameraActions) =
    AssistChip(actions.onNextPose, { Text(stringResource(R.string.next_pose)) })

/** @param everything false when the ones used most are shown elsewhere */
@Composable
private fun Options(state: CameraState, actions: CameraActions, everything: Boolean = true) = Chips(R.string.menu_help) {
    if (everything) NextPose(actions)
    FilterChip(state.sampleShown, { actions.onSample(!state.sampleShown) }, { Text(stringResource(R.string.sample)) })
    FilterChip(state.voice, { actions.onVoice(!state.voice) }, { Text(stringResource(R.string.option_voice)) })
    FilterChip(
        state.autoShutter,
        { actions.onAutoShutter(!state.autoShutter) },
        { Text(stringResource(R.string.option_auto_shutter)) },
    )
    state.chatGpt?.let { if (everything && it.useful) AskChatGpt(it, actions.onAskChatGpt) }
}

@Composable
private fun SetUp(state: CameraState) = Chips(R.string.menu_set_up) {
    state.chatGpt?.let { ChatGptAccount(it) }
    DebugMode()
}

@Composable
private fun Chips(title: Int? = null, content: @Composable () -> Unit) = Column {
    if (title != null) Text(stringResource(title), Modifier.padding(horizontal = 14.dp), color = Quiet, fontSize = 12.sp)
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        Arrangement.spacedBy(8.dp, if (title == null) Alignment.CenterHorizontally else Alignment.Start),
    ) { content() }
}

@Composable
private fun Zooms(state: CameraState, actions: CameraActions, compact: Boolean = false) {
    val range = state.zoomRange
    val steps = buildList {
        if (range.start < 0.95f) add(range.start)
        addAll(listOf(1f, 2f, 3f).filter { it in range })
    }
    val current = steps.lastOrNull { it <= state.zoom * 1.01f }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        for (step in steps) {
            val selected = step == current
            Box(
                Modifier.size(if (compact) 40.dp else 48.dp).clip(CircleShape)
                    .background(if (compact) Color.Black.copy(alpha = 0.5f) else Panel)
                    .clickable(role = Role.Button) { actions.onZoom(step) },
                Alignment.Center,
            ) {
                Text(
                    zoomLabel(if (selected) state.zoom else step) + "×",
                    color = if (selected) Good else Color.White, fontSize = 14.sp,
                )
            }
        }
    }
}

@Composable
private fun Shutter(state: CameraState, actions: CameraActions) {
    val takePhoto = stringResource(R.string.take_photo)
    val openPhoto = stringResource(R.string.open_photo)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        Arrangement.SpaceEvenly,
        Alignment.CenterVertically,
    ) {
        val thumbnail = state.thumbnail
        if (thumbnail != null) {
            Image(
                thumbnail.asImageBitmap(),
                openPhoto,
                Modifier.padding(horizontal = 12.dp).size(48.dp).clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = actions.onOpenPhoto),
                contentScale = ContentScale.Crop,
            )
        } else {
            Spacer(Modifier.width(72.dp))
        }
        Box(
            Modifier.size(76.dp).border(4.dp, if (state.advice?.ready == true) Good else Color.White, CircleShape)
                .padding(8.dp).clip(CircleShape)
                .background(if (state.advice?.ready == true) Good else Color.White)
                .clickable(role = Role.Button, onClick = actions.onShutter)
                .semantics { contentDescription = takePhoto },
        )
        Text(
            stringResource(R.string.smart_guide),
            Modifier.width(72.dp).clip(RoundedCornerShape(12.dp)).background(Panel)
                .clickable(role = Role.Button, onClick = actions.onSmartGuide).padding(vertical = 6.dp),
            color = Good, fontSize = 13.sp, lineHeight = 17.sp, textAlign = TextAlign.Center,
        )
    }
}
