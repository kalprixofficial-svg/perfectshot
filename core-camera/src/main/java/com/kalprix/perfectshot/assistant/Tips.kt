package com.kalprix.perfectshot.assistant

import com.kalprix.perfectshot.camera.zoomLabel
import com.kalprix.perfectshot.scene.Box
import com.kalprix.perfectshot.scene.Lighting
import com.kalprix.perfectshot.scene.Scene
import com.kalprix.perfectshot.scene.ZoomPolicy
import com.kalprix.perfectshot.scene.isView
import com.kalprix.perfectshot.settings.CameraMode
import com.kalprix.perfectshot.settings.GridStyle
import com.kalprix.perfectshot.settings.PhotoStyle
import com.kalprix.perfectshot.settings.VideoKind
import com.kalprix.perfectshot.settings.WhiteBalance
import kotlin.math.abs

/** What a tip would change. Anything the user has set by hand is left alone. */
enum class Area { EXPOSURE, COLOUR, FOCUS, ZOOM }

/** Which way to point or move the phone. */
enum class Move { LEFT, RIGHT, UP, DOWN, CLOSER, BACK }

/** One short suggestion. Without [apply] it is something only the user can do. */
class Tip(
    val key: String,
    val text: String,
    val area: Area? = null,
    val move: Move? = null,
    /** Hands the settings back to the app instead of changing one. */
    val backToAuto: Boolean = false,
    val apply: (() -> Outcome)? = null,
)

/** How to move so that the subject sits well, or null when it already does. */
fun framing(s: Sight): Tip? {
    val box = s.box ?: return null
    if (s.seen.isPoint) return null
    val people = s.seen.scene == Scene.PERSON || s.seen.scene == Scene.GROUP
    val thing = if (people) "face" else "subject"
    fun tip(move: Move, text: String) = Tip("frame-$move", text, move = move)
    val left = box.left < 0.01f
    val right = box.right > 0.99f
    val top = box.top < 0.01f
    val bottom = box.bottom > 0.99f
    return when {
        (left && right) || (top && bottom) -> tip(Move.BACK, "Step back: the $thing doesn't fit")
        left -> tip(Move.LEFT, "Aim a little left: the $thing is cut off")
        right -> tip(Move.RIGHT, "Aim a little right: the $thing is cut off")
        top -> tip(Move.UP, "Aim a little higher: the $thing is cut off")
        bottom && !people -> tip(Move.DOWN, "Aim a little lower: the subject is cut off")
        people && box.top < 0.07f -> tip(Move.UP, "Aim a little higher to leave room above the head")
        people && box.centerY > 0.64f -> tip(Move.DOWN, "Aim lower: there is a lot of empty space above")
        box.centerX < 0.24f -> tip(Move.LEFT, "Aim a little left to balance the picture")
        box.centerX > 0.76f -> tip(Move.RIGHT, "Aim a little right to balance the picture")
        people && box.height < 0.05f -> tip(Move.CLOSER, "Move closer: the $thing is very small")
        else -> null
    }
}

/** Everything worth saying now, the most important first. [byHand] is what the user has set. */
fun tips(s: Sight, gear: Gear, now: Setup, byHand: Set<Area>): List<Tip> = buildList {
    val settings = now.settings
    val isVideo = settings.mode == CameraMode.VIDEO
    val scene = s.seen.scene
    val build = { Builder(now, s, gear) }
    fun change(key: String, text: String, area: Area, make: Builder.() -> Unit) =
        add(Tip(key, text, area) { build().apply(make).done() })

    // A wrong exposure spoils the photo, so it comes first, even for settings made by hand.
    val highlights = s.highlights ?: 0f
    val tooBright = (highlights > 0.2f || (highlights > 0.1f && (s.mean ?: 0f) > 175)) && scene != Scene.DOCUMENT
    val tooDark = s.mean != null && s.mean < 42 && highlights < 0.02f
    val handExposure = Area.EXPOSURE in byHand
    val automatic = settings.pro && !handExposure
    when {
        tooBright && handExposure ->
            add(Tip("bright-hand", "Too bright: detail is being lost with your settings", backToAuto = true))
        tooDark && handExposure ->
            add(Tip("dark-hand", "Too dark with your settings", backToAuto = true))
        tooBright -> change("bright", "Bright areas are losing detail", Area.EXPOSURE) {
            brightness(if (automatic) -1f else -1.7f, "brings back detail in bright areas")
        }
        s.lighting == Lighting.BACKLIT && automatic && !isVideo -> change("backlit", "Your subject is darker than what's behind", Area.EXPOSURE) {
            brightness(1f, "lifts a subject lit from behind")
        }
    }

    if (!isVideo && s.seen.moving && gear.manualExposure && (s.shutterNs ?: 0) > 1_000_000_000L / 300 && (s.ev ?: 0f) > 5f) {
        add(Tip("moving", "Your subject is moving and may blur. A faster shutter keeps it sharp", Area.EXPOSURE) { plan(Goal.FREEZE, now, s, gear) })
    }
    if (isVideo && settings.video.kind == VideoKind.STANDARD && s.dark) {
        add(Tip("dark-video", "It's dark. Low-Light Video gathers more light", Area.EXPOSURE) { plan(Preset.LOW_LIGHT_VIDEO, now, s, gear) })
    }
    if (!isVideo && s.dark && s.tripod && gear.manualExposure) {
        add(Tip("tripod", "Your phone is resting, so a slow shutter can give a cleaner photo", Area.EXPOSURE) { plan(Goal.CLEAN, now, s, gear) })
    }
    if (!isVideo) {
        framing(s)?.let(::add)
        if (gear.closestFocus > 0 && !s.seen.moving && (s.focusDioptres ?: 0f) >= gear.closestFocus * 0.97f && scene != Scene.PERSON) {
            if (s.zoom < 1.8f && gear.zoom.allow(2f) > 1.8f) {
                change("near", "Too close to focus well. Zoom to 2x and move back", Area.ZOOM) { zoom(2f, "lets you stay where the lens can focus") }
            } else {
                add(Tip("near-back", "Too close to focus well. Move back a little", move = Move.BACK))
            }
        }
        if ((scene.isView || scene == Scene.DOCUMENT) && s.tilt != null && abs(s.tilt) in 2.5f..15f) {
            add(Tip("tilt", "The picture leans. Turn the phone a little ${if (s.tilt > 0) "clockwise" else "anticlockwise"}"))
        }
    }
    if (s.lighting == Lighting.GOLDEN && settings.whiteBalance == WhiteBalance.AUTO && WhiteBalance.CLOUDY in gear.colours) {
        change("golden", "Golden light. A warmer colour keeps the glow", Area.COLOUR) { colourChoice(WhiteBalance.CLOUDY, "keeps the golden glow") }
    }
    if (s.lighting == Lighting.MIXED) {
        add(Tip("mixed", "Two colours of light here. Switching one lamp off looks more natural"))
    }
    if (!isVideo && s.box != null && !s.seen.isPoint && !s.dark) {
        ZoomPolicy.frame(scene, s.box)?.let { gear.zoom.allow(s.zoom * it) }?.takeIf { it > s.zoom * 1.35f }?.let { best ->
            change("zoom", "${zoomLabel(best)} would fill the picture better", Area.ZOOM) { zoom(best, "fills the picture") }
        }
    }
    if (!isVideo && !settings.pro && settings.style == PhotoStyle.AUTO) {
        fun style(key: String, text: String, style: PhotoStyle) =
            add(Tip(key, text) { build().apply { settings("${style.label} mode") { it.copy(style = style) } }.done() })
        if (s.dark && !s.seen.moving && gear.manualExposure) {
            style("night", "It's dark. Night mode merges several photos for a clearer one", PhotoStyle.NIGHT)
        } else if (highlights > 0.06f && (s.shadows ?: 0f) > 0.2f && !s.seen.moving) {
            style("hdr", "Very bright and very dark areas. HDR keeps detail in both", PhotoStyle.HDR)
        }
    }
    if (!isVideo && s.dark && !s.tripod && scene != Scene.PERSON && scene != Scene.GROUP) {
        add(Tip("rest", "It's dark. Rest your phone on something firm for a sharper photo"))
    }
    if (!isVideo && scene.isView && settings.grid == GridStyle.NONE) {
        add(Tip("grid", "A grid helps: put the horizon on one of its lines") {
            build().apply { settings("Thirds grid") { it.copy(grid = GridStyle.THIRDS) } }.done()
        })
    }
    if (isVideo && settings.video.kind == VideoKind.STANDARD && !s.dark && gear.noCinematic == null) {
        add(Tip("cinema", "For a film look, try 24 FPS with a 1/48 s shutter") { plan(Preset.CINEMATIC_VIDEO, now, s, gear) })
    }
}.filter { it.area == null || it.area !in byHand }

/**
 * Decides which tip is on screen. A tip must hold for over a second before it shows, stays long
 * enough to read, and once dismissed or used keeps quiet for a while.
 */
class TipGate {
    private var waiting: String? = null
    private var waitingSince = 0L
    private var looks = 0
    private var shownAt = 0L
    private var goneSince: Long? = null
    private val quiet = mutableMapOf<String, Long>()
    var shown: Tip? = null
        private set

    fun update(wanted: List<Tip>, now: Long): Tip? {
        val allowed = wanted.filter { now >= (quiet[it.key] ?: 0) }
        val current = shown
        if (current != null) {
            val still = allowed.firstOrNull { it.key == current.key }
            if (still != null) {
                goneSince = null
                shown = still // The same advice, worked out for the light as it is now.
            } else {
                val since = goneSince ?: now.also { goneSince = it }
                if (now - since >= 900 && now - shownAt >= 2500) shown = null
            }
            val urgent = allowed.firstOrNull()?.takeIf { it.backToAuto && it.key != current.key }
            if (shown != null && urgent == null) return shown
        }
        val next = allowed.firstOrNull()
        if (next == null || next.key != waiting) {
            waiting = next?.key
            waitingSince = now
            looks = 1
            return shown
        }
        looks++
        if (looks >= 4 && now - waitingSince >= 1200) {
            shown = next
            shownAt = now
            goneSince = null
            waiting = null
        }
        return shown
    }

    /** After a tip is dismissed or used. */
    fun close(now: Long, forMs: Long = 120_000) {
        shown?.let { quiet[it.key] = now + forMs }
        clear()
    }

    /** Takes the tip away without judging it, as when the camera restarts. */
    fun clear() {
        shown = null
        waiting = null
        looks = 0
        goneSince = null
    }
}
