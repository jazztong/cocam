package io.github.jazztong.cocam.cloud

import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Arrangement
import io.github.jazztong.cocam.coach.Shot
import io.github.jazztong.cocam.coach.Stance

/** What the picture of the best shot should show, in words for ChatGPT. */
fun wishFor(plan: Advice): String {
    val advice = plan.withPerson ?: plan
    val framing = when (advice.shot) {
        Shot.VIEW -> "The place itself, level, with a clear main sight." + when (advice.skyFirst) {
            true -> " The horizon is on the lower third, so the sky gets two thirds."
            false -> " The horizon is on the upper third, so the land gets two thirds."
            null -> ""
        } + if (advice.sunset) " Zoomed in to 2x, with the sun on the left or right third and its light on the water." else ""
        Shot.SCENIC -> "One whole person, small in the picture, with the view around them."
        Shot.FULL_BODY -> "One person from head to feet, with a little room above and below."
        Shot.SEATED -> "One person who sits, whole from head to feet, taken from the height of their chest."
        Shot.UPPER_BODY -> "One person from head to waist, with the place around them."
        Shot.HALF_BODY -> "One person from head to hips."
        Shot.CLOSE_UP -> "One person, head and shoulders, with a soft background."
        Shot.GROUP -> "Everyone in the group, close together, with a little room on every side."
        Shot.AUTO -> "The framing that suits this place best."
    }
    val people = when {
        advice.shot == Shot.VIEW -> "Show no people as the subject."
        advice.subject != null || advice.shot == Shot.GROUP ->
            "Keep the same people, with the same faces, hair and clothes, and add nobody."
        else -> "Nobody stands there yet, so add one invented adult in everyday clothes who fits the place."
    }
    val place = advice.target?.centerX?.takeIf { advice.shot != Shot.VIEW && advice.shot != Shot.GROUP }?.let {
        val side = if (it < 0.45f) "on the left third" else if (it > 0.55f) "on the right third" else "in the middle"
        "They are $side of the picture."
    }
    val pose = when {
        advice.slumped -> "They sit up straight and look towards the light, not at the camera."
        advice.facesHidden -> "They stay busy with what they are doing, seen from a side where their faces show."
        advice.candid -> "They stay busy with what they are doing and do not look at the camera."
        else -> advice.posture?.let { "Their pose: ${it.name.lowercase().replace('_', ' ')}, relaxed and natural." }
    }
    val stance = when (advice.stance) {
        Stance.SITTING -> "They stay seated where they are, on the same seat."
        Stance.LOW -> "They stay low, crouching or sitting on the ground as they are."
        Stance.LEANING -> "They stay leaning on what they lean on now."
        Stance.STANDING, null -> null
    }
    val together = when (advice.arrangement) {
        Arrangement.TURNED_TO_EACH_OTHER -> "They stand close, turned to each other."
        Arrangement.CLOSE_THE_GAPS -> "They stand close together, arms around each other."
        Arrangement.TWO_ROWS -> "Two rows: the front row kneels, the others stand close behind."
        Arrangement.DOWN_TO_THE_CHILD -> "The grown-ups kneel beside the child, so that all heads are close."
        Arrangement.HAND_IN_HAND -> "They walk hand in hand towards the camera, the child in the middle."
        Arrangement.CHEEK_TO_CHEEK -> "The child is held up at the face of the one who carries it, cheeks close."
        Arrangement.AROUND_THE_CHILD -> "Everyone stands close around the little one, who is held in the middle."
        Arrangement.STAND_BEHIND -> "Those who sit stay seated, and the others stand right behind them, hands on their shoulders."
        Arrangement.ALL_SIT -> "Everyone sits, close together."
        Arrangement.CHILD_ON_THE_LAP -> "The child sits on the lap of a grown-up."
        Arrangement.LEAN_IN -> "They lean in, heads close together."
        Arrangement.CLOSE_ON_THE_GROUND -> "They sit close together on the ground, knees to the middle."
        null -> null
    }
    val heads = if (advice.headsApart && together == null) "The taller ones crouch or bend down, so that all heads are close together." else null
    return listOfNotNull(
        "This is what my phone camera sees now. Make the photo that a professional would take here with the same phone.",
        "Keep the same place, weather and time of day, and the same format, upright or sideways.",
        "Framing: $framing", people, place, stance, pose, together, heads, advice.tip?.let { "Also: $it" },
        "It must look like a real photo that I can take from about here. " +
            "Leave out all lines, buttons, words and frames that an app has drawn over the picture.",
    ).joinToString("\n")
}
