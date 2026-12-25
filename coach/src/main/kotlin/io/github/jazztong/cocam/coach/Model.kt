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
 * @param left the limbs on the left of the screen
 * @param faceHeight null when no face belongs to this body
 * @param knees between the knees, even when they are half hidden and not sure enough for [left] and [right]
 * @param feet between the ankles, in the same way
 * @param whole clearly a person from head to feet, even when the face is turned away
 */
data class Body(
    val eye: Pt,
    val shoulder: Pt,
    val shoulderWidth: Float,
    val hip: Pt? = null,
    val ankle: Pt? = null,
    val left: Side? = null,
    val right: Side? = null,
    val faceHeight: Float? = null,
    val knees: Pt? = null,
    val feet: Pt? = null,
    val whole: Boolean = false,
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
 * @param chosenZoom the zoom the photographer had, when the app changed it since
 * @param sightX where the main sight of the place is, when known; it may be outside the frame
 * @param sunset seen in this frame, if there is one
 * @param zoomKnown false when the zoom is only assumed, because the camera app does not tell
 * @param brightness how much light there is, below 50 at night
 */
data class Frame(
    val timeMs: Long,
    val aspect: Float,
    val focal: Float,
    val rollDeg: Float,
    val pitchDeg: Float,
    val body: Body? = null,
    val faces: List<Face> = emptyList(),
    val everyone: List<Someone> = emptyList(),
    val light: Light? = null,
    val zoom: Float = 1f,
    val maxZoom: Float = 1f,
    val chosenZoom: Float = zoom,
    val sightX: Float? = null,
    val sunset: Sunset? = null,
    val zoomKnown: Boolean = true,
    val brightness: Float? = null,
)

/**
 * SCENIC is a full body, small enough to show the place as well. UPPER_BODY is for someone who sits, or whose legs are
 * out of sight, with the place around them. SEATED is all of someone who sits, down to the feet. VIEW is the place alone.
 */
enum class Shot { AUTO, VIEW, SCENIC, FULL_BODY, SEATED, UPPER_BODY, HALF_BODY, CLOSE_UP, GROUP }

enum class Placement { CENTER, THIRDS }

enum class Check { DISTANCE, HEIGHT, LEVEL, AIM, POSE, LIGHT }

enum class Move {
    FIND_PERSON,
    STAND_HERE,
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
    RAISE_ARM,
    LOWER_ARM,
    BEND_ELBOW,
    MOVE_LEG,
    WAIT_FOR_EYES,
    /** Ask them for the posture, or a group for closer heads. Nobody checks it, so it gives way to SHOOT. */
    POSE,
    SHOOT,
}

/** The modes that phone cameras offer under these names. */
enum class CameraMode { PHOTO, PORTRAIT, NIGHT }

enum class LightTip { BACKLIT, TOO_DARK }

/**
 * @param amount steps for STEP_*, centimetres for RAISE/LOWER, zoom ratio for ZOOM_IN, otherwise 0
 * @param limb which limb of the person a pose instruction is about
 */
data class Instruction(val move: Move, val amount: Float = 0f, val limb: Limb? = null)

data class Advice(
    val instruction: Instruction,
    val shot: Shot,
    val scene: Scene = Scene.PLAIN,
    val passed: Set<Check> = emptySet(),
    val lightTip: LightTip? = null,
    val subject: Box? = null,
    val target: Box? = null,
    val pose: PoseMatch? = null,
    val posture: Posture? = null,
    val tip: String? = null,
    /** The zoom to shoot at, null when it does not matter. */
    val zoom: Float? = null,
    /** The best framing of a place without people. */
    val view: Box? = null,
    /** How a person would fit in, when the plan asks for one and nobody is there. */
    val withPerson: Advice? = null,
    /** The person is busy with something else than the camera, which is best left as it is. */
    val candid: Boolean = false,
    /** How they hold themselves, null when that is not clear. */
    val stance: Stance? = null,
    /** Someone who sits and looks away or down, such as at a phone, and would look better sitting up. */
    val slumped: Boolean = false,
    /** Some heads of a group are far above the others, as with a child beside an adult. */
    val headsApart: Boolean = false,
    /** How several people should come together, null when they are fine as they are. */
    val arrangement: Arrangement? = null,
    /** There are children among the grown-ups. */
    val family: Boolean = false,
    /** People who belong in the picture turn their faces away, so another place to stand would be better. */
    val facesHidden: Boolean = false,
    /** How good the picture would be now, from 1 to 10; null while there is nothing to judge. */
    val score: Int? = null,
    /** The sun is low, so the sky counts most. */
    val sunset: Boolean = false,
    /** What the picture is about when it is not the place. */
    val thing: Thing? = null,
    /** There is so little light that the phone needs its night mode. */
    val dark: Boolean = false,
    /** Whether the sky gets two thirds of the picture, or the land; null when the horizon is not in it. */
    val skyFirst: Boolean? = null,
) {
    /** Portrait mode blurs the background, which is only welcome when the picture is about the person. */
    val mode
        get() = when {
            dark -> CameraMode.NIGHT
            shot == Shot.UPPER_BODY || shot == Shot.HALF_BODY || shot == Shot.CLOSE_UP -> CameraMode.PORTRAIT
            else -> CameraMode.PHOTO
        }

    /** The figure of the pose can lie over the person. Someone who sits is shown the pose beside the picture instead. */
    val overlaid get() = pose != null && posture?.upright != false && stance?.seated != true

    val ready get() = instruction.move == Move.SHOOT

    /**
     * The best picture, as a part of the one on screen: once it fills the screen, the person is where they should be.
     * It reaches past the edges when the photographer is too close.
     */
    val framing: Box?
        get() {
            if (view != null) return view
            if (subject == null || target == null) return null
            val scale = subject.height / target.height
            val left = subject.centerX - target.centerX * scale
            val top = subject.top - target.top * scale
            return Box(left, top, left + scale, top + scale)
        }
}
