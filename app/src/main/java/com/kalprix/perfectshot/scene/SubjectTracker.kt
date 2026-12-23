package com.kalprix.perfectshot.scene

import kotlin.math.abs

enum class Scene(val label: String) {
    PERSON("Person"),
    GROUP("Group"),
    PET("Pet"),
    FOOD("Food"),
    DOCUMENT("Document"),
    LANDSCAPE("Landscape"),
    PRODUCT("Product"),
    OTHER("Auto"),
}

/** One thing a detector found, already in screen terms. */
data class Found(val id: Int?, val box: Box, val isFace: Boolean = false, val isFood: Boolean = false)

data class Detections(
    val faces: List<Found> = emptyList(),
    val objects: List<Found> = emptyList(),
    val labels: Map<String, Float> = emptyMap(),
)

data class Tracked(val scene: Scene, val box: Box?, val chosenByUser: Boolean, val isPoint: Boolean)

/**
 * Decides what the scene is and which thing in it matters, without flickering between answers.
 * A tap locks onto what was tapped until it leaves the picture.
 */
class SubjectTracker {
    private class Lock(var id: Int?, var isFace: Boolean, var box: Box, val isPoint: Boolean, var seenAt: Long)

    private var lock: Lock? = null
    private var latest = Detections()
    private var scene = Scene.OTHER
    private var candidate = Scene.OTHER
    private var candidateSince = 0L
    private var subject: Found? = null
    private var subjectSeenAt = 0L
    private var faces = emptyList<Found>()
    private var facesSeenAt = -FACE_BLINK_MS - 1

    fun reset() {
        lock = null
        latest = Detections()
        scene = Scene.OTHER
        candidate = Scene.OTHER
        subject = null
        faces = emptyList()
        facesSeenAt = -FACE_BLINK_MS - 1
    }

    fun tap(x: Float, y: Float, now: Long) {
        val hit = (latest.faces + latest.objects)
            .filter { it.box.contains(x, y) }
            .minWithOrNull(compareBy({ !it.isFace }, { it.box.area }))
        lock = if (hit != null) {
            Lock(hit.id, hit.isFace, hit.box, isPoint = false, seenAt = now)
        } else {
            Lock(null, false, Box.around(x, y, 0.2f), isPoint = true, seenAt = now)
        }
    }

    fun update(seen: Detections, now: Long): Tracked {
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
                scene == Scene.PERSON || scene == Scene.GROUP || scene == Scene.LANDSCAPE ->
                    if (held.isPoint) scene else Scene.PRODUCT
                else -> scene
            }
            return Tracked(shown, held.box, chosenByUser = true, isPoint = held.isPoint)
        }

        val fresh = pick(found, scene)
        if (fresh != null) {
            subject = fresh
            subjectSeenAt = now
        } else if (now - subjectSeenAt > SUBJECT_HOLD_MS || scene == Scene.LANDSCAPE) {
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
            ?: options.maxByOrNull { it.box.overlap(held.box) }
                ?.takeIf { it.box.overlap(held.box) > 0.3f }
        if (match != null) {
            held.id = match.id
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
        Scene.LANDSCAPE, Scene.OTHER -> null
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
            "Volcano", "Skyscraper", "Tower", "Bridge", "Castle", "Building",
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
            return when {
                best(labels, PETS) >= 0.65f -> Scene.PET
                best(labels, FOODS) >= 0.65f || found.objects.any { it.isFood && it.box.area > 0.05f } ->
                    Scene.FOOD
                best(labels, DOCUMENTS) >= 0.65f -> Scene.DOCUMENT
                view >= 0.7f -> Scene.LANDSCAPE
                prominent(found.objects)?.box?.let {
                    it.area >= 0.05f && abs(it.centerX - .5f) < .3f && abs(it.centerY - .5f) < .3f
                } == true -> Scene.PRODUCT
                else -> Scene.OTHER
            }
        }
    }
}
