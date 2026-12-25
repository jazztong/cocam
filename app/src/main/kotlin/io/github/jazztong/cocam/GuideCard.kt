package io.github.jazztong.cocam

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.CameraMode
import io.github.jazztong.cocam.coach.Move
import io.github.jazztong.cocam.coach.Shot

private val ZOOMS = listOf(0.6f, 1f, 2f, 3f)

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

/** What the menu of the guide can do. */
class GuideActions(
    val onMenu: (Boolean) -> Unit = {},
    val onShot: (Shot) -> Unit = {},
    val onZoom: (Float) -> Unit = {},
    val onNextPose: () -> Unit = {},
    val onAsk: () -> Unit = {},
    val onSample: () -> Unit = {},
    val onOpenApp: () -> Unit = {},
    val onDrag: (Float) -> Unit = {},
    val onClose: () -> Unit = {},
)

/**
 * What to do next, in a bar that can be dragged out of the way. Everything else is in its menu.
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
    settings: CameraSettings,
    chatGpt: ChatGpt,
    sampleShown: Boolean,
    menu: Boolean,
    actions: GuideActions,
) {
    val haptics = LocalHapticFeedback.current
    val drag by rememberUpdatedState(actions.onDrag)
    val ready = advice?.ready == true
    LaunchedEffect(ready) { if (ready) haptics.performHapticFeedback(HapticFeedbackType.LongPress) }

    val icon = @Composable {
        Column(Modifier.widthIn(min = 38.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val pose = advice?.pose?.takeIf { advice.instruction.move in POSING }
            val together = advice?.arrangement?.takeIf { advice.instruction.move == Move.POSE && !advice.facesHidden }
            if (together != null) ArrangementFigure(together, Modifier.size(66.dp, 54.dp))
            else if (pose != null) PoseFigure(pose, Modifier.size(30.dp, 54.dp))
            else MoveIcon(advice?.instruction?.move, if (ready) Good else Adjust, Modifier.size(32.dp), advice?.shot)
            if (pose == null && together == null) ShotScore(advice)
        }
    }
    val buttons = @Composable {
        if (advice == null) {
            BarButton("✕", stringResource(R.string.guide_stop), onClick = actions.onClose)
        } else if (chatGpt.useful) {
            BarButton(if (chatGpt.busy) "…" else stringResource(R.string.guide_ask), stringResource(R.string.chatgpt_ask), actions.onAsk)
        }
        BarButton(if (menu) stringResource(R.string.chatgpt_close) else "•••", stringResource(R.string.guide_menu)) { actions.onMenu(!menu) }
    }
    val choices = @Composable { GuideMenu(shot, zoom, settings, sampleShown, actions) }

    Box(Modifier.fillMaxWidth(), Alignment.TopCenter) {
        // Plain black, so the bar is not mistaken for part of the camera's picture.
        val card = Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 8.dp)
            .background(Color.Black, RoundedCornerShape(16.dp))
            .border(2.dp, if (ready) Good else Color.Black, RoundedCornerShape(16.dp))
            .pointerInput(Unit) { detectVerticalDragGestures { _, dy -> drag(dy) } }
        if (turn % 180 == 0) {
            Column(card.turned(-turn).padding(horizontal = 8.dp, vertical = 6.dp)) {
                Row(
                    // The same height for one line or three, so that nothing jumps.
                    Modifier.height(62.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
                ) {
                    icon()
                    CardText(advice, settings, chatGpt, Modifier.weight(1f), lines = 3)
                    buttons()
                }
                if (menu) choices()
            }
        } else {
            Column(
                card.height(if (menu) 440.dp else 104.dp).turned(-turn).fillMaxSize().padding(horizontal = 6.dp, vertical = 10.dp),
                Arrangement.spacedBy(8.dp),
                Alignment.CenterHorizontally,
            ) {
                if (menu) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
                    choices()
                } else {
                    icon()
                    CardText(advice, settings, chatGpt, Modifier.weight(1f).fillMaxWidth(), lines = 8)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { buttons() }
                }
            }
        }
    }
}

/** Where the pose to copy says more than an arrow. */
private val POSING = setOf(Move.STAND_HERE, Move.RAISE_ARM, Move.LOWER_ARM, Move.BEND_ELBOW, Move.MOVE_LEG, Move.POSE)

/** Everything that is not needed for every photo, in words. */
@Composable
private fun GuideMenu(shot: Shot, zoom: Float, settings: CameraSettings, sampleShown: Boolean, actions: GuideActions) {
    // The guide pauses while the menu covers the picture, so every choice closes it.
    fun closing(action: () -> Unit) = {
        actions.onMenu(false)
        action()
    }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp), Arrangement.spacedBy(8.dp),
    ) {
        MenuRow(R.string.menu_shot) {
            for (choice in SHOT_CHOICES) {
                MenuButton(stringResource(choice.label), choice == shot, closing { actions.onShot(choice) })
            }
        }
        if (settings.control != ControlState.AUTOMATIC) {
            MenuRow(R.string.menu_zoom) {
                for (choice in ZOOMS) MenuButton("${zoomLabel(choice)}×", choice == zoom, closing { actions.onZoom(choice) })
            }
        }
        MenuRow(R.string.menu_help) {
            MenuButton(stringResource(R.string.next_pose), onClick = closing(actions.onNextPose))
            MenuButton(stringResource(R.string.sample), sampleShown, closing(actions.onSample))
            settings.onTap?.let {
                val label = when (settings.control) {
                    ControlState.NOT_ALLOWED -> R.string.menu_control_allow
                    ControlState.LOST -> R.string.menu_control_lost
                    else -> R.string.menu_control
                }
                MenuButton(stringResource(label), settings.control == ControlState.AUTOMATIC, closing(it))
            }
        }
        MenuRow(R.string.app_name) {
            MenuButton(stringResource(R.string.menu_open), onClick = closing(actions.onOpenApp))
            MenuButton(stringResource(R.string.guide_stop), onClick = actions.onClose)
        }
    }
}

@Composable
private fun MenuRow(title: Int, content: @Composable () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(stringResource(title), color = Color.LightGray, fontSize = 12.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

@Composable
private fun MenuButton(text: String, chosen: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.heightIn(min = 42.dp).widthIn(min = 48.dp).clip(shape).background(if (chosen) Good else Color(0xFF2A3038))
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
        Alignment.Center,
    ) { Text(text, color = if (chosen) Color.Black else Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
}

/** What to do, and why. A line in between only shows while there is news from ChatGPT or something to set by hand. */
@Composable
private fun CardText(advice: Advice?, settings: CameraSettings, chatGpt: ChatGpt, modifier: Modifier, lines: Int) {
    val resources = LocalResources.current
    val text = advice?.let(resources::instruction) ?: stringResource(R.string.guide_searching)
    var used by remember(text) { mutableIntStateOf(1) }
    val news = isNews(chatGpt.status)
    val mode = modeToSet(advice, settings.control)
    Column(modifier, Arrangement.Center) {
        Text(
            text, color = if (advice?.ready == true) Good else Adjust,
            fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold,
            maxLines = lines - 1, overflow = TextOverflow.Ellipsis, onTextLayout = { used = it.lineCount },
        )
        var left = lines - used
        if (news && left > 0) {
            ChatGptLine(chatGpt.status, onWhy = chatGpt::sayWhy)
            left--
        } else if (mode != null && left > 0) {
            Text(
                stringResource(R.string.camera_switch, mode), color = Color.White,
                fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium,
                maxLines = if (lines > 3) 2 else 1, overflow = TextOverflow.Ellipsis,
            )
            left -= if (lines > 3) 2 else 1
        }
        if (advice == null || left < 1) return@Column
        val box = if (advice.box != null && !advice.ready) stringResource(R.string.fill_with_box) else null
        Text(
            resources.detail(advice) ?: box ?: resources.planText(advice), color = Color.LightGray,
            fontSize = 13.sp, lineHeight = 16.sp, maxLines = left, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The mode to choose by hand, null when Co Cam does it or when the camera is most likely in it already. */
@Composable
private fun modeToSet(advice: Advice?, control: ControlState): String? {
    var changed by remember { mutableStateOf(false) }
    val mode = advice?.mode ?: return null
    LaunchedEffect(mode) { if (mode != CameraMode.PHOTO) changed = true }
    if (control == ControlState.AUTOMATIC || mode == CameraMode.PHOTO && !changed) return null
    return LocalResources.current.modeName(mode)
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

@Composable
private fun BarButton(text: String, description: String, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        Modifier.size(46.dp, 52.dp).clip(shape).background(Color(0xFF2A3038))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        Alignment.Center,
    ) {
        Text(
            text, color = Color.White, fontSize = 14.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center, maxLines = 2,
        )
    }
}
