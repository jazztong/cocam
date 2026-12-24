package io.github.jazztong.cocam

import android.content.res.Resources
import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Check
import io.github.jazztong.cocam.coach.LightTip
import io.github.jazztong.cocam.coach.Move
import io.github.jazztong.cocam.coach.Shot
import kotlin.math.roundToInt

fun Resources.instruction(advice: Advice): String {
    val amount = advice.instruction.amount
    val count = amount.roundToInt()
    return when (advice.instruction.move) {
        Move.FIND_PERSON -> getString(R.string.find_person)
        Move.ZOOM_IN -> getString(R.string.zoom_in, zoomLabel(amount))
        Move.STEP_BACK -> getQuantityString(R.plurals.step_back, count, count)
        Move.STEP_CLOSER -> getQuantityString(R.plurals.step_closer, count, count)
        Move.RAISE_PHONE -> getString(R.string.raise_phone, count)
        Move.LOWER_PHONE -> getString(R.string.lower_phone, count)
        Move.ROTATE_CLOCKWISE -> getString(R.string.rotate_clockwise)
        Move.ROTATE_COUNTERCLOCKWISE -> getString(R.string.rotate_counterclockwise)
        Move.AIM_LEFT -> getString(R.string.aim_left)
        Move.AIM_RIGHT -> getString(R.string.aim_right)
        Move.AIM_UP -> getString(R.string.aim_up)
        Move.AIM_DOWN -> getString(R.string.aim_down)
        Move.WAIT_FOR_EYES -> getString(R.string.wait_for_eyes)
        Move.SHOOT -> getString(R.string.shoot)
    }
}

/** A second, quieter line: bad light first, then the reason for the move or a pose to suggest. */
fun Resources.detail(advice: Advice): String? {
    when (advice.lightTip) {
        LightTip.BACKLIT -> return getString(R.string.tip_backlit)
        LightTip.TOO_DARK -> return getString(R.string.tip_dark)
        null -> Unit
    }
    val id = when (advice.instruction.move) {
        Move.ZOOM_IN -> R.string.why_zoom
        Move.RAISE_PHONE, Move.LOWER_PHONE -> when (advice.shot) {
            Shot.FULL_BODY -> R.string.why_height_full
            Shot.HALF_BODY -> R.string.why_height_half
            Shot.CLOSE_UP -> R.string.why_height_close
            Shot.GROUP -> R.string.why_height_group
            Shot.AUTO -> return null
        }
        Move.SHOOT -> when (advice.shot) {
            Shot.FULL_BODY -> R.string.pose_full
            Shot.HALF_BODY -> R.string.pose_half
            Shot.CLOSE_UP -> R.string.pose_close
            Shot.GROUP -> R.string.pose_group
            Shot.AUTO -> return null
        }
        else -> return null
    }
    return getString(id)
}

val Check.label
    get() = when (this) {
        Check.DISTANCE -> R.string.check_distance
        Check.HEIGHT -> R.string.check_height
        Check.LEVEL -> R.string.check_level
        Check.AIM -> R.string.check_aim
        Check.LIGHT -> R.string.check_light
    }

val Shot.label
    get() = when (this) {
        Shot.AUTO -> R.string.shot_auto
        Shot.FULL_BODY -> R.string.shot_full
        Shot.HALF_BODY -> R.string.shot_half
        Shot.CLOSE_UP -> R.string.shot_close
        Shot.GROUP -> R.string.shot_group
    }

/** 0.6, 1, 2.5: one decimal, and none when it would be zero. */
fun zoomLabel(ratio: Float): String {
    val tenths = (ratio * 10).roundToInt()
    return if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
}
