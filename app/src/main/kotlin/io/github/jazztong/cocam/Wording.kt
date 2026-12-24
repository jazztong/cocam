package io.github.jazztong.cocam

import android.content.res.Resources
import io.github.jazztong.cocam.coach.Advice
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
        Shot.UPPER_BODY -> R.string.plan_upper
        Shot.HALF_BODY -> R.string.plan_half
        Shot.CLOSE_UP -> R.string.plan_close
        Shot.GROUP -> R.string.plan_group
        Shot.AUTO -> null
    },
    advice.posture?.label ?: R.string.plan_candid.takeIf { advice.candid },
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
    }

/** As the phone's own camera writes it. */
fun Resources.modeName(mode: CameraMode) = getString(
    when (mode) {
        CameraMode.PHOTO -> R.string.mode_photo
        CameraMode.PORTRAIT -> R.string.mode_portrait
        CameraMode.NIGHT -> R.string.mode_night
    },
)

/** A second, quieter line: bad light first, then the reason for the move, a pose to suggest or ChatGPT's tip. */
fun Resources.detail(advice: Advice): String? {
    when (advice.lightTip) {
        LightTip.BACKLIT -> return getString(R.string.tip_backlit)
        LightTip.TOO_DARK -> return getString(R.string.tip_dark)
        null -> Unit
    }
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
    val id = when (advice.instruction.move) {
        Move.ZOOM_IN -> R.string.why_zoom
        Move.RAISE_PHONE, Move.LOWER_PHONE -> when (advice.shot) {
            Shot.SCENIC, Shot.FULL_BODY -> R.string.why_height_full
            Shot.UPPER_BODY, Shot.HALF_BODY -> R.string.why_height_half
            Shot.CLOSE_UP -> R.string.why_height_close
            Shot.GROUP -> R.string.why_height_group
            Shot.AUTO, Shot.VIEW -> return null
        }
        Move.SHOOT -> if (advice.candid) R.string.pose_candid else when (advice.shot) {
            Shot.CLOSE_UP -> R.string.pose_close
            Shot.GROUP -> R.string.pose_group
            else -> return advice.tip
        }
        else -> return advice.tip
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
        Check.POSE -> R.string.check_pose
    }

/** Two are left out: only the app itself chooses them, from the scene and how the person sits. */
val SHOT_CHOICES = Shot.entries - Shot.SCENIC - Shot.UPPER_BODY

val Shot.label
    get() = when (this) {
        Shot.AUTO -> R.string.shot_auto
        Shot.VIEW -> R.string.shot_view
        Shot.FULL_BODY, Shot.SCENIC -> R.string.shot_full
        Shot.HALF_BODY, Shot.UPPER_BODY -> R.string.shot_half
        Shot.CLOSE_UP -> R.string.shot_close
        Shot.GROUP -> R.string.shot_group
    }

/** 0.6, 1, 2.5: one decimal, and none when it would be zero. */
fun zoomLabel(ratio: Float): String {
    val tenths = (ratio * 10).roundToInt()
    return if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
}
