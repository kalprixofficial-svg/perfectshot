package com.kalprix.perfectshot.scene

import kotlin.math.abs
import kotlin.math.hypot

enum class Scene(val label: String) {
    PERSON("Person"),
    GROUP("Group"),
    PET("Pet"),
    FOOD("Food"),
    DOCUMENT("Document"),
    LANDSCAPE("Landscape"),
    ARCHITECTURE("Architecture"),
    PRODUCT("Product"),
    OTHER("Auto"),
}

/** Scenes that are about the whole view, with no single subject. */
val Scene.isView get() = this == Scene.LANDSCAPE || this == Scene.ARCHITECTURE

/** One thing a detector found, already in screen terms. */
data class Found(
    val id: Int?,
    val box: Box,
    val isFace: Boolean = false,
    val isFood: Boolean = false,
    /** The eye nearest the camera, for a face that shows one. */
    val eye: Pair<Float, Float>? = null,
    /** How sure the detector is, from 0 to 1, that the eyes are open and the face smiles. */
    val eyesOpen: Float? = null,
    val smile: Float? = null,
)

data class Detections(
    val faces: List<Found> = emptyList(),
    val objects: List<Found> = emptyList(),
    val labels: Map<String, Float> = emptyMap(),
)

data class Tracked(
    val scene: Scene,
    val box: Box?,
    val chosenByUser: Boolean,
    val isPoint: Boolean,
    val eye: Pair<Float, Float>? = null,
    /** How fast the subject crosses the picture, in picture widths a second. */
    val speed: Float = 0f,
    /** True while the subject moves fast enough to blur. */
    val moving: Boolean = false,
    /** Everyone in the picture, for judging the best moment. */
    val faces: List<Found> = emptyList(),
)

/**
 * Decides what the scene is and which thing in it matters, without flickering between answers.
 * A tap locks onto what was tapped until it leaves the picture.
 */
class SubjectTracker {
    private class Lock(var id: Int?, var isFace: Boolean, var box: Box, val isPoint: Boolean, var seenAt: Long) {
        private var vx = 0f
        private var vy = 0f

        fun moved(to: Box, now: Long) {
            val ms = now - seenAt
            if (ms <= 0 || ms > 800) return
            vx = vx * .5f + (to.centerX - box.centerX) / ms * .5f
            vy = vy * .5f + (to.centerY - box.centerY) / ms * .5f
        }

        /** Where it should be by now, so something passing behind a post is found again. */
        fun expected(now: Long): Box {
            val ms = (now - seenAt).coerceIn(0, 600)
            return Box(box.left + vx * ms, box.top + vy * ms, box.right + vx * ms, box.bottom + vy * ms)
        }
    }

    private var lock: Lock? = null
    private var latest = Detections()
    private var scene = Scene.OTHER
    private var candidate = Scene.OTHER
    private var candidateSince = 0L
    private var subject: Found? = null
    private var subjectSeenAt = 0L
    private var faces = emptyList<Found>()
    private val pace = PaceSense()
    private var facesSeenAt = -FACE_BLINK_MS - 1

    fun reset() {
        lock = null
        latest = Detections()
        scene = Scene.OTHER
        candidate = Scene.OTHER
        subject = null
        faces = emptyList()
        facesSeenAt = -FACE_BLINK_MS - 1
        pace.reset()
    }

    /** True while following something the user tapped. */
    val following: Boolean get() = lock?.isPoint == false

    /** Returns true if something was there to follow. */
    fun tap(x: Float, y: Float, now: Long): Boolean {
        val hit = (latest.faces + latest.objects)
            .filter { it.box.contains(x, y) }
            .minWithOrNull(compareBy({ !it.isFace }, { it.box.area }))
        lock = if (hit != null) {
            Lock(hit.id, hit.isFace, hit.box, isPoint = false, seenAt = now)
        } else {
            Lock(null, false, Box.around(x, y, 0.2f), isPoint = true, seenAt = now)
        }
        return hit != null
    }

    /** [fresh] is false when the detectors rested and [seen] is their last answer. */
    fun update(seen: Detections, now: Long, fresh: Boolean = true): Tracked {
        val tracked = follow(seen, now)
        val speed = pace.update(tracked.box.takeUnless { tracked.isPoint }, now, fresh)
        return tracked.copy(
            eye = tracked.box?.takeIf { tracked.scene == Scene.PERSON }?.let { box -> latest.faces.firstOrNull { it.box == box }?.eye },
            speed = speed,
            moving = pace.moving,
            faces = latest.faces,
        )
    }

    private fun follow(seen: Detections, now: Long): Tracked {
        // Face detection can blink off for a frame or two, so faces are kept briefly.
        val found = if (seen.faces.isEmpty() && now - facesSeenAt <= FACE_BLINK_MS) {
            seen.copy(faces = faces)
        } else {
            seen
        }
        if (seen.faces.isNotEmpty()) {
            faces = seen.faces
            facesSeenAt = now
        }
        latest = found
        val raw = classify(found)
        if (raw != candidate) {
            candidate = raw
            candidateSince = now
        }
        if (candidate != scene && now - candidateSince >= SCENE_SETTLE_MS) scene = candidate

        followLock(found, now)?.let { held ->
            // Tapping one face in a group makes it a portrait of that person.
            val shown = when {
                held.isFace -> Scene.PERSON
                scene == Scene.PERSON || scene == Scene.GROUP || scene.isView ->
                    if (held.isPoint) scene else Scene.PRODUCT
                else -> scene
            }
            return Tracked(shown, held.box, chosenByUser = true, isPoint = held.isPoint)
        }

        val fresh = pick(found, scene)
        if (fresh != null) {
            subject = fresh
            subjectSeenAt = now
        } else if (now - subjectSeenAt > SUBJECT_HOLD_MS || scene.isView) {
            subject = null
        }
        return Tracked(scene, subject?.box, chosenByUser = false, isPoint = false)
    }

    private fun followLock(found: Detections, now: Long): Lock? {
        val held = lock ?: return null
        if (held.isPoint) {
            if (now - held.seenAt > POINT_LOCK_MS) lock = null
            return lock
        }
        val options = if (held.isFace) found.faces else found.objects
        val match = options.firstOrNull { it.id != null && it.id == held.id }
            ?: options.maxByOrNull { it.box.overlap(held.expected(now)) }
                ?.takeIf { it.box.overlap(held.expected(now)) > 0.25f }
        if (match != null) {
            held.id = match.id
            held.moved(match.box, now)
            held.box = match.box
            held.seenAt = now
        } else if (now - held.seenAt > LOCK_LOST_MS) {
            lock = null
        }
        return lock
    }

    private fun pick(found: Detections, scene: Scene): Found? = when (scene) {
        Scene.PERSON -> {
            val biggest = found.faces.maxByOrNull { it.box.area }
            // Stay with the same person unless someone is clearly more prominent.
            found.faces.firstOrNull { it.id != null && it.id == subject?.id }
                ?.takeIf { biggest != null && it.box.area > biggest.box.area * 0.6f }
                ?: biggest
        }
        Scene.GROUP -> significantFaces(found).takeIf { it.isNotEmpty() }
            ?.let { faces -> Found(null, faces.map { it.box }.reduce(Box::union), isFace = true) }
        Scene.FOOD -> prominent(found.objects.filter { it.isFood }) ?: prominent(found.objects)
        Scene.LANDSCAPE, Scene.ARCHITECTURE, Scene.OTHER -> null
        else -> prominent(found.objects)
    }

    companion object {
        private const val SCENE_SETTLE_MS = 450L
        private const val FACE_BLINK_MS = 400L
        private const val SUBJECT_HOLD_MS = 700L
        private const val LOCK_LOST_MS = 1500L
        private const val POINT_LOCK_MS = 8000L

        private val PETS = setOf(
            "Cat", "Dog", "Pet", "Bird", "Horse", "Gerbil", "Ragdoll", "Sphynx", "Pixie-bob",
            "Dalmatian", "Basset hound", "Cairn terrier", "Cavalier", "Shetland sheepdog", "Turtle",
        )
        private val FOODS = setOf(
            "Food", "Meal", "Lunch", "Supper", "Cuisine", "Fast food", "Pizza", "Cheeseburger",
            "Hot dog", "Bento", "Sushi", "Pho", "Couscous", "Pasteles", "Bread", "Cake", "Pie",
            "Cookie", "Icing", "Gelato", "Fruit", "Vegetable", "Coffee", "Cappuccino", "Juice", "Cola",
        )
        private val DOCUMENTS = setOf(
            "Paper", "Newspaper", "News", "Receipt", "Menu", "Passport", "Whiteboard", "Web page",
        )
        private val LANDSCAPES = setOf(
            "Sky", "Skyline", "Beach", "Sunset", "Mountain", "Cliff", "Lake", "River", "Forest",
            "Jungle", "Field", "Dune", "Desert", "Prairie", "Canyon", "Waterfall", "Glacier",
            "Volcano",
        )
        private val BUILDINGS = setOf(
            "Skyscraper", "Tower", "Bridge", "Castle", "Building", "Cathedral", "Church",
            "Mosque", "Temple", "Monument", "Palace", "Lighthouse", "Ruins",
        )

        private fun best(labels: Map<String, Float>, names: Set<String>): Float =
            names.maxOf { labels[it] ?: 0f }

        private fun significantFaces(found: Detections): List<Found> {
            val biggest = found.faces.maxOfOrNull { it.box.height } ?: return emptyList()
            return found.faces.filter { it.box.height > biggest * 0.45f }
        }

        /** Prefers things that are large and near the middle. */
        private fun prominent(objects: List<Found>): Found? = objects
            .filter { it.box.area >= 0.03f }
            .maxByOrNull {
                val offCentre = abs(it.box.centerX - .5f) + abs(it.box.centerY - .5f)
                it.box.area.coerceAtMost(0.5f) * (1.2f - offCentre)
            }

        internal fun classify(found: Detections): Scene {
            if (found.faces.isNotEmpty()) {
                return if (significantFaces(found).size >= 2) Scene.GROUP else Scene.PERSON
            }
            val labels = found.labels
            val view = best(labels, LANDSCAPES)
            val building = best(labels, BUILDINGS)
            return when {
                best(labels, PETS) >= 0.65f -> Scene.PET
                best(labels, FOODS) >= 0.65f || found.objects.any { it.isFood && it.box.area > 0.05f } ->
                    Scene.FOOD
                best(labels, DOCUMENTS) >= 0.65f -> Scene.DOCUMENT
                building >= 0.7f && building >= view -> Scene.ARCHITECTURE
                view >= 0.7f -> Scene.LANDSCAPE
                prominent(found.objects)?.box?.let {
                    it.area >= 0.05f && abs(it.centerX - .5f) < .3f && abs(it.centerY - .5f) < .3f
                } == true -> Scene.PRODUCT
                else -> Scene.OTHER
            }
        }
    }
}

/** Measures how fast the subject moves. One jump can be a detector's mistake, so it averages. */
class PaceSense {
    private var last: Box? = null
    private var lastAt = 0L
    private var speed = 0f
    var moving = false
        private set

    fun reset() {
        last = null
        speed = 0f
        moving = false
    }

    fun update(box: Box?, now: Long, fresh: Boolean): Float {
        if (!fresh) return speed
        val before = last
        val ms = now - lastAt
        if (box == null || before == null || ms > 1500) {
            speed = 0f
        } else if (ms < 60) {
            return speed
        } else {
            val step = hypot(box.centerX - before.centerX, box.centerY - before.centerY)
            // A jump across the picture is a different subject, not a fast one.
            val latest = if (step > 0.45f && box.overlap(before) == 0f) 0f else step * 1000 / ms
            speed += (latest - speed) * 0.35f
        }
        last = box
        lastAt = now
        moving = speed > if (moving) 0.18f else 0.3f
        return speed
    }
}
