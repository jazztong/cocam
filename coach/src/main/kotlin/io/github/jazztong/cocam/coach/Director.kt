package io.github.jazztong.cocam.coach

/** What kind of place this is, with what suits it: how much to show, where to stand and how to pose. */
enum class Scene(
    val standShot: Shot,
    val placement: Placement,
    val postures: List<Posture>,
    internal val labels: Set<String>,
) {
    SCENERY(
        Shot.SCENIC, Placement.THIRDS, listOf(Posture.WALKING, Posture.WEIGHT_ON_ONE_LEG, Posture.HANDS_IN_POCKETS),
        setOf(
            "Sky", "Sunset", "Lake", "River", "Mountain", "Sand", "Beach", "Desert", "Dune", "Canyon", "Waterfall",
            "Cliff", "Rock", "Volcano", "Glacier", "Iceberg", "Rainbow", "Fog", "Monument", "Ruins", "Castle",
            "Lighthouse", "Skyline", "Prairie", "Field", "Jungle",
        ),
    ),
    CITY(
        Shot.FULL_BODY, Placement.THIRDS, listOf(Posture.HANDS_IN_POCKETS, Posture.ANKLES_CROSSED, Posture.WALKING),
        setOf(
            "Building", "Skyscraper", "Tower", "Road", "Bridge", "Infrastructure", "Church", "Mosque", "Cathedral",
            "Palace", "Temple", "Factory", "Stadium", "Car", "Bus", "Vehicle", "Bicycle", "Motorcycle", "Train",
        ),
    ),
    GARDEN(
        Shot.HALF_BODY, Placement.THIRDS, listOf(Posture.HAND_ON_HIP, Posture.WEIGHT_ON_ONE_LEG),
        setOf("Park", "Forest", "Garden", "Flower", "Flora", "Plant", "Branch", "Twig", "Petal", "Flowerpot", "Farm"),
    ),
    INDOOR(
        Shot.HALF_BODY, Placement.THIRDS, listOf(Posture.ARMS_CROSSED, Posture.HANDS_IN_POCKETS),
        setOf(
            "Room", "Bedroom", "Bathroom", "Kitchen", "Desk", "Chair", "Couch", "Loveseat", "Cabinetry", "Shelf",
            "Curtain", "Television", "Whiteboard", "Cushion", "Lampshade", "Countertop", "Tile", "School", "Museum",
            "Stairs",
        ),
    ),
    MEAL(
        Shot.HALF_BODY, Placement.CENTER, listOf(Posture.HAND_TO_CHIN),
        setOf(
            "Food", "Meal", "Lunch", "Supper", "Cuisine", "Tableware", "Cutlery", "Cup", "Coffee", "Menu", "Saucer",
            "Placemat", "Tablecloth", "Eating", "Cake", "Wine", "Juice", "Bar",
        ),
    ),
    PLAIN(Shot.FULL_BODY, Placement.CENTER, listOf(Posture.WEIGHT_ON_ONE_LEG, Posture.HAND_ON_HIP), emptySet()),
}

/** Something that is worth a picture of its own, and has no horizon to care about. */
enum class Thing(internal val labels: Set<String>) {
    FOOD(setOf("Food", "Cuisine", "Meal")),
    FLOWER(setOf("Petal", "Flower")),
    PET(setOf("Dog", "Cat", "Pet")),
}

/**
 * How to take this picture.
 *
 * @param shot null to follow the size of the person in the frame
 * @param sideX where to stand when off-centre
 * @param postures best first
 * @param natural when the person looks best as they are, without a pose
 * @param arrangements for several people, best first
 * @param tip a direction in words, when someone wiser than this file had one
 * @param skyFirst whether the sky or the land deserves two thirds of a picture of the place, null when unknown
 * @param thing what the picture is about while nobody is in it, null for the place itself
 * @param sightX where the main sight was in the picture that the plan is based on
 */
data class Plan(
    val scene: Scene = Scene.PLAIN,
    val shot: Shot? = null,
    val placement: Placement = scene.placement,
    val sideX: Float = 1f / 3,
    val postures: List<Posture> = scene.postures,
    val tip: String? = null,
    val sightX: Float? = null,
    val natural: Boolean = false,
    val arrangements: List<Arrangement> = emptyList(),
    val skyFirst: Boolean? = null,
    val thing: Thing? = null,
)

/** Decides on a [Plan] from what the place looks like. Remembers, so the plan does not jump around. */
class Director {
    private val scores = Scene.entries.associateWith { 0f }.toMutableMap()
    private var scene = Scene.PLAIN
    private val things = Thing.entries.associateWith { 0f }.toMutableMap()
    private var thing: Thing? = null
    private var leftDetail: Float? = null
    private var rightDetail = 0f
    private var sideX = 1f / 3

    /**
     * @param labels what an image labeller sees, with its confidence
     * @param drawn where a guide is drawn on the picture itself, so its lines are not taken for background
     */
    fun plan(labels: Map<String, Float>, picture: Brightness, personVisible: Boolean, drawn: Box? = null): Plan {
        for (candidate in Scene.entries) {
            // Rooms are seen as buildings too, so that alone says little.
            val now = labels.filterKeys(candidate.labels::contains).entries
                .sumOf { (label, sure) -> if (label == "Building") sure / 2.0 else sure.toDouble() }.toFloat()
            scores[candidate] = scores.getValue(candidate) * 0.75f + now * 0.25f
        }
        val best = scores.maxBy { it.value }
        if (best.value > 0.3f && best.value > scores.getValue(scene) * 1.3f) scene = best.key

        for (candidate in Thing.entries) {
            val now = candidate.labels.maxOf { labels[it] ?: 0f }
            things[candidate] = things.getValue(candidate) * 0.75f + now * 0.25f
        }
        val likely = things.maxBy { it.value }
        if (likely.value > 0.75f) thing = likely.key
        else if (thing?.let { things.getValue(it) < 0.55f } == true) thing = null

        // The person would count as detail, so the background is judged while nobody is in front of it.
        if (!personVisible) {
            val left = picture.detail(Box(0.12f, 0.1f, 0.5f, 0.75f), drawn)
            val right = picture.detail(Box(0.5f, 0.1f, 0.88f, 0.75f), drawn)
            val old = leftDetail
            leftDetail = if (old == null) left else old + (left - old) * 0.25f
            rightDetail = if (old == null) right else rightDetail + (right - rightDetail) * 0.25f
        }
        // A calm background flatters a person, and leaves the busy side, often the sight itself, in view.
        leftDetail?.let { left ->
            if (left > rightDetail * 1.25f) sideX = 2f / 3
            if (rightDetail > left * 1.25f) sideX = 1f / 3
        }
        return Plan(scene, sideX = sideX, natural = thing == Thing.PET, thing = thing)
    }
}
