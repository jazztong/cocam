package io.github.jazztong.cocam

import android.content.res.Resources
import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Arrangement
import io.github.jazztong.cocam.coach.CameraMode
import io.github.jazztong.cocam.coach.Check
import io.github.jazztong.cocam.coach.LightTip
import io.github.jazztong.cocam.coach.Move
import io.github.jazztong.cocam.coach.Posture
import io.github.jazztong.cocam.coach.Scene
import io.github.jazztong.cocam.coach.Shot
import io.github.jazztong.cocam.coach.Thing
import kotlin.math.roundToInt

fun Resources.instruction(advice: Advice): String {
    val amount = advice.instruction.amount
    val count = amount.roundToInt()
    val side = getString(if (advice.instruction.limb?.onLeft == false) R.string.side_right else R.string.side_left)
    return when (advice.instruction.move) {
        Move.FIND_PERSON -> getString(R.string.find_person)
        Move.STAND_HERE -> getString(R.string.stand_here)
        Move.RAISE_ARM -> getString(R.string.raise_arm, side)
        Move.LOWER_ARM -> getString(R.string.lower_arm, side)
        Move.BEND_ELBOW -> getString(R.string.bend_elbow, side)
        Move.MOVE_LEG -> getString(R.string.move_leg, side)
        // Zoomed in from the same spot they would no longer fit.
        Move.ZOOM_IN -> getString(if (advice.shot == Shot.VIEW) R.string.zoom_in else R.string.zoom_in_back, zoomLabel(amount))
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
        Move.POSE -> getString(askFor(advice) ?: R.string.shoot)
        Move.SHOOT -> getString(R.string.shoot)
    }
}

/** What to say to them, null when they are fine as they are. */
private fun askFor(advice: Advice): Int? = when {
    advice.facesHidden -> R.string.ask_faces
    advice.arrangement != null -> advice.arrangement?.request
    advice.headsApart -> R.string.ask_heads
    advice.slumped -> R.string.ask_sit_up
    advice.stance?.seated != true && advice.posture?.upright != false -> null
    else -> when (advice.posture) {
        Posture.SIT_FORWARD -> R.string.ask_sit_forward
        Posture.ELBOWS_ON_KNEES -> R.string.ask_elbows
        Posture.LEGS_CROSSED -> R.string.ask_legs_crossed
        Posture.ONE_KNEE_UP -> R.string.ask_knee_up
        Posture.LEGS_TO_THE_SIDE -> R.string.ask_legs_side
        Posture.SHOULDER_ON_THE_WALL -> R.string.ask_shoulder
        Posture.ONE_FOOT_ON_THE_WALL -> R.string.ask_foot
        Posture.HAND_TO_CHIN -> R.string.ask_chin
        Posture.HANDS_TOGETHER -> R.string.ask_together
        else -> null
    }
}

private val Arrangement.request
    get() = when (this) {
        Arrangement.TURNED_TO_EACH_OTHER -> R.string.ask_turned
        Arrangement.CLOSE_THE_GAPS -> R.string.ask_gaps
        Arrangement.TWO_ROWS -> R.string.ask_rows
        Arrangement.DOWN_TO_THE_CHILD -> R.string.ask_down
        Arrangement.HAND_IN_HAND -> R.string.ask_hands
        Arrangement.CHEEK_TO_CHEEK -> R.string.ask_cheeks
        Arrangement.AROUND_THE_CHILD -> R.string.ask_around
        Arrangement.STAND_BEHIND -> R.string.ask_behind
        Arrangement.ALL_SIT -> R.string.ask_all_sit
        Arrangement.CHILD_ON_THE_LAP -> R.string.ask_lap
        Arrangement.LEAN_IN -> R.string.ask_lean_in
        Arrangement.CLOSE_ON_THE_GROUND -> R.string.ask_ground
    }

private val Arrangement.label
    get() = when (this) {
        Arrangement.TURNED_TO_EACH_OTHER -> R.string.arrange_turned
        Arrangement.CLOSE_THE_GAPS -> R.string.arrange_gaps
        Arrangement.TWO_ROWS -> R.string.arrange_rows
        Arrangement.DOWN_TO_THE_CHILD -> R.string.arrange_down
        Arrangement.HAND_IN_HAND -> R.string.arrange_hands
        Arrangement.CHEEK_TO_CHEEK -> R.string.arrange_cheeks
        Arrangement.AROUND_THE_CHILD -> R.string.arrange_around
        Arrangement.STAND_BEHIND -> R.string.arrange_behind
        Arrangement.ALL_SIT -> R.string.arrange_all_sit
        Arrangement.CHILD_ON_THE_LAP -> R.string.arrange_lap
        Arrangement.LEAN_IN -> R.string.arrange_lean_in
        Arrangement.CLOSE_ON_THE_GROUND -> R.string.arrange_ground
    }

/** What the app has decided on, such as "City, full body, hands in pockets". */
fun Resources.planText(advice: Advice): String = listOfNotNull(
    when (advice.scene) {
        Scene.SCENERY -> R.string.scene_scenery
        Scene.CITY -> R.string.scene_city
        Scene.GARDEN -> R.string.scene_garden
        Scene.INDOOR -> R.string.scene_indoor
        Scene.MEAL -> R.string.scene_meal
        Scene.PLAIN -> null
    },
    when (advice.shot) {
        Shot.VIEW -> when (advice.thing) {
            Thing.FOOD -> R.string.plan_food
            Thing.FLOWER -> R.string.plan_flower
            Thing.PET -> R.string.plan_pet
            null -> R.string.plan_view
        }
        Shot.SCENIC -> R.string.plan_scenic
        Shot.FULL_BODY -> R.string.plan_full
        Shot.SEATED -> R.string.plan_seated
        Shot.UPPER_BODY -> if (advice.stance?.seated == true) R.string.plan_seated_upper else R.string.plan_upper
        Shot.HALF_BODY -> R.string.plan_half
        Shot.CLOSE_UP -> R.string.plan_close
        Shot.GROUP -> if (advice.family) R.string.plan_family else R.string.plan_group
        Shot.AUTO -> null
    },
    advice.arrangement?.label ?: advice.posture?.label ?: R.string.plan_candid.takeIf { advice.candid },
).joinToString(" · ") { getString(it) }

val Posture.label
    get() = when (this) {
        Posture.WEIGHT_ON_ONE_LEG -> R.string.posture_one_leg
        Posture.HAND_ON_HIP -> R.string.posture_hip
        Posture.HANDS_IN_POCKETS -> R.string.posture_pockets
        Posture.ARMS_CROSSED -> R.string.posture_arms_crossed
        Posture.WALKING -> R.string.posture_walking
        Posture.ANKLES_CROSSED -> R.string.posture_ankles
        Posture.HAND_TO_CHIN -> R.string.posture_chin
        Posture.HANDS_TOGETHER -> R.string.posture_together
        Posture.SIT_FORWARD -> R.string.posture_sit_forward
        Posture.ELBOWS_ON_KNEES -> R.string.posture_elbows
        Posture.LEGS_CROSSED -> R.string.posture_legs_crossed
        Posture.ONE_KNEE_UP -> R.string.posture_knee_up
        Posture.LEGS_TO_THE_SIDE -> R.string.posture_legs_side
        Posture.SHOULDER_ON_THE_WALL -> R.string.posture_shoulder
        Posture.ONE_FOOT_ON_THE_WALL -> R.string.posture_foot
    }

/** As the phone's own camera writes it. */
fun Resources.modeName(mode: CameraMode) = getString(
    when (mode) {
        CameraMode.PHOTO -> R.string.mode_photo
        CameraMode.PORTRAIT -> R.string.mode_portrait
        CameraMode.NIGHT -> R.string.mode_night
    },
)

/** A second, quieter line: the reason for the move, or else bad light, a pose to suggest or ChatGPT's tip. */
fun Resources.detail(advice: Advice): String? {
    reasonFor(advice)?.let { return getString(it) }
    val light = when (advice.lightTip) {
        LightTip.BACKLIT -> if (advice.stance?.seated == true) R.string.tip_backlit_seated else R.string.tip_backlit
        LightTip.TOO_DARK -> R.string.tip_dark
        null -> null
    }
    // It is something else to do, not the reason for the line above it.
    if (light != null) return if (advice.ready) getString(light) else getString(R.string.also, getString(light))
    if (advice.shot == Shot.VIEW) {
        val id = when (advice.instruction.move) {
            Move.AIM_UP, Move.AIM_DOWN -> when {
                advice.skyFirst == null -> R.string.why_walls
                advice.instruction.move == Move.AIM_UP -> R.string.why_sky
                else -> R.string.why_land
            }
            Move.ZOOM_IN -> if (advice.sunset) R.string.why_sun_zoom else R.string.why_thing_zoom
            else -> when {
                advice.tip != null -> return advice.tip
                advice.sunset -> if (advice.ready) R.string.tip_sun else R.string.why_sun
                advice.dark -> R.string.tip_hold_still
                else -> when (advice.thing) {
                    Thing.FOOD -> R.string.tip_food
                    Thing.FLOWER -> R.string.tip_flower
                    Thing.PET -> R.string.tip_pet
                    null -> return null
                }
            }
        }
        return getString(id)
    }
    advice.tip?.let { return it }
    val id = when {
        advice.instruction.move == Move.POSE -> R.string.pose_show
        askFor(advice) != null -> askFor(advice)
        !advice.ready -> null
        advice.candid -> R.string.pose_candid
        advice.shot == Shot.CLOSE_UP -> R.string.pose_close
        advice.shot == Shot.GROUP -> R.string.pose_group
        else -> null
    }
    return id?.let(::getString)
}

/** Why the photographer should do this, for the moves that need one. */
private fun reasonFor(advice: Advice): Int? = if (advice.shot == Shot.VIEW) null else when (advice.instruction.move) {
    Move.ZOOM_IN -> R.string.why_zoom
    Move.RAISE_PHONE, Move.LOWER_PHONE -> when (advice.shot) {
        Shot.SCENIC, Shot.FULL_BODY -> R.string.why_height_full
        Shot.SEATED -> R.string.why_height_seated
        Shot.UPPER_BODY, Shot.HALF_BODY -> R.string.why_height_half
        Shot.CLOSE_UP -> R.string.why_height_close
        Shot.GROUP -> if (advice.headsApart) R.string.why_height_child else R.string.why_height_group
        Shot.AUTO, Shot.VIEW -> null
    }
    else -> null
}

val Check.label
    get() = when (this) {
        Check.DISTANCE -> R.string.check_distance
        Check.HEIGHT -> R.string.check_height
        Check.LEVEL -> R.string.check_level
        Check.AIM -> R.string.check_aim
        Check.LIGHT -> R.string.check_light
        Check.POSE -> R.string.check_pose
    }

/** Three are left out: only the app itself chooses them, from the scene and how the person sits. */
val SHOT_CHOICES = Shot.entries - Shot.SCENIC - Shot.SEATED - Shot.UPPER_BODY

val Shot.label
    get() = when (this) {
        Shot.AUTO -> R.string.shot_auto
        Shot.VIEW -> R.string.shot_view
        Shot.FULL_BODY, Shot.SEATED, Shot.SCENIC -> R.string.shot_full
        Shot.HALF_BODY, Shot.UPPER_BODY -> R.string.shot_half
        Shot.CLOSE_UP -> R.string.shot_close
        Shot.GROUP -> R.string.shot_group
    }

/** 0.6, 1, 2.5: one decimal, and none when it would be zero. */
fun zoomLabel(ratio: Float): String {
    val tenths = (ratio * 10).roundToInt()
    return if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
}
