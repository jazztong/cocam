package io.github.jazztong.cocam.coach

/** All positions are fractions of the upright frame: x of its width, y of its height, origin top left. */
data class Pt(val x: Float, val y: Float)

data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2
}

/**
 * One person, reduced to what the coach needs.
 *
 * @param shoulderWidth distance between the shoulder joints as a fraction of the frame *height*
 * @param hip null when the hips are not reliably visible
 * @param ankle the lower ankle, null when the feet are not reliably visible
 */
data class Body(
    val eye: Pt,
    val shoulder: Pt,
    val shoulderWidth: Float,
    val hip: Pt? = null,
    val ankle: Pt? = null,
)

/** @param yawDeg positive when the person looks towards the right side of the frame */
data class Face(val box: Box, val yawDeg: Float = 0f, val eyesOpen: Float? = null)

/** Mean brightness (0..255) of the subject's face and of the whole frame. */
data class Light(val face: Float, val scene: Float)

/**
 * Everything known about one camera frame.
 *
 * @param focal focal length divided by the frame height, at the current zoom
 * @param rollDeg positive when the phone is rotated counter-clockwise
 * @param pitchDeg positive when the camera points above the horizon
 */
data class Frame(
    val timeMs: Long,
    val aspect: Float,
    val focal: Float,
    val rollDeg: Float,
    val pitchDeg: Float,
    val body: Body? = null,
    val faces: List<Face> = emptyList(),
    val light: Light? = null,
    val zoom: Float = 1f,
    val maxZoom: Float = 1f,
)

enum class Shot { AUTO, FULL_BODY, HALF_BODY, CLOSE_UP, GROUP }

enum class Placement { CENTER, THIRDS }

enum class Check { DISTANCE, HEIGHT, LEVEL, AIM, LIGHT }

enum class Move {
    FIND_PERSON,
    ZOOM_IN,
    STEP_BACK,
    STEP_CLOSER,
    RAISE_PHONE,
    LOWER_PHONE,
    ROTATE_CLOCKWISE,
    ROTATE_COUNTERCLOCKWISE,
    AIM_LEFT,
    AIM_RIGHT,
    AIM_UP,
    AIM_DOWN,
    WAIT_FOR_EYES,
    SHOOT,
}

enum class LightTip { BACKLIT, TOO_DARK }

/** @param amount steps for STEP_*, centimetres for RAISE/LOWER, zoom ratio for ZOOM_IN, otherwise 0 */
data class Instruction(val move: Move, val amount: Float = 0f)

data class Advice(
    val instruction: Instruction,
    val shot: Shot,
    val passed: Set<Check> = emptySet(),
    val lightTip: LightTip? = null,
    val subject: Box? = null,
    val target: Box? = null,
) {
    val ready get() = instruction.move == Move.SHOOT
}
