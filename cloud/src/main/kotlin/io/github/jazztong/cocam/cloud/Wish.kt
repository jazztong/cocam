package io.github.jazztong.cocam.cloud

import io.github.jazztong.cocam.coach.Advice
import io.github.jazztong.cocam.coach.Shot

/** What the picture of the best shot should show, in words for ChatGPT. */
fun wishFor(plan: Advice): String {
    val advice = plan.withPerson ?: plan
    val framing = when (advice.shot) {
        Shot.VIEW -> "The place itself, level, with the horizon on a third of the picture and a clear main sight."
        Shot.SCENIC -> "One whole person, small in the picture, with the view around them."
        Shot.FULL_BODY -> "One person from head to feet, with a little room above and below."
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
        advice.candid -> "They stay busy with what they are doing and do not look at the camera."
        else -> advice.posture?.let { "Their pose: ${it.name.lowercase().replace('_', ' ')}, relaxed and natural." }
    }
    return listOfNotNull(
        "This is what my phone camera sees now. Make the photo that a professional would take here with the same phone.",
        "Keep the same place, weather and time of day, and the same format, upright or sideways.",
        "Framing: $framing", people, place, pose, advice.tip?.let { "Also: $it" },
        "It must look like a real photo that I can take from about here. " +
            "Leave out all lines, buttons, words and frames that an app has drawn over the picture.",
    ).joinToString("\n")
}
