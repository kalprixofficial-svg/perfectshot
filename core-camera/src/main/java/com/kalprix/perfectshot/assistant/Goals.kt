package com.kalprix.perfectshot.assistant

import com.kalprix.perfectshot.camera.FocusWay
import com.kalprix.perfectshot.camera.ManualShot
import com.kalprix.perfectshot.camera.Metering
import com.kalprix.perfectshot.scene.Scene
import com.kalprix.perfectshot.settings.CameraMode
import com.kalprix.perfectshot.settings.ColourProfile
import com.kalprix.perfectshot.settings.FlashChoice
import com.kalprix.perfectshot.settings.GridStyle
import com.kalprix.perfectshot.settings.Look
import com.kalprix.perfectshot.settings.PhotoShape
import com.kalprix.perfectshot.settings.Steady
import com.kalprix.perfectshot.settings.VideoKind
import com.kalprix.perfectshot.settings.VideoSettings
import com.kalprix.perfectshot.settings.VideoSize
import com.kalprix.perfectshot.settings.WhiteBalance
import kotlin.math.roundToInt

private fun perSecond(n: Int) = 1_000_000_000L / n

/** What the user wants to achieve, and the words people use for it. */
enum class Goal(val label: String, internal val words: List<String>) {
    FREEZE("Freeze motion", listOf("freeze", "sport", "action", "fast", "jump", "running", "sharp motion", "no blur", "moving", "kids playing")),
    BLUR_BACKGROUND("Blurry background", listOf("blurry background", "blur background", "blur the background", "background blur", "bokeh", "depth", "out of focus")),
    MOODY_NIGHT("Moody night street", listOf("moody", "night", "neon", "street", "dark", "city lights")),
    LIGHT_TRAILS("Light trails, silky water", listOf("trail", "silky", "waterfall", "smooth water", "long exposure", "car lights", "motion blur", "show motion", "flowing")),
    EVERYTHING_SHARP("Everything sharp", listOf("everything sharp", "all sharp", "deep focus", "landscape", "detailed")),
    CLOSE_UP("Tiny details", listOf("close up", "close-up", "closeup", "macro", "tiny", "small thing", "detail", "flower", "insect")),
    BRIGHT("Bright and airy", listOf("bright", "airy", "light and", "cheerful", "fresh")),
    SILHOUETTE("Silhouette", listOf("silhouette", "shadow figure", "outline against", "dark figure")),
    CLEAN("Least grain", listOf("grain", "noise", "clean", "best quality")),
}

/** Finds the goal behind typed words, by plain matching on the phone. Longer matches count for more. */
fun goalFrom(words: String): Goal? {
    val said = words.lowercase().replace(Regex("[^a-z -]"), " ").replace(Regex("\\s+"), " ").trim()
    if (said.isEmpty()) return null
    return Goal.entries
        .map { goal -> goal to goal.words.filter { Regex("\\b" + Regex.escape(it)).containsMatchIn(said) }.sumOf { it.length } }
        .filter { it.second > 0 }.maxByOrNull { it.second }?.first
}

/** A clean start in Professional Mode, where every setting can be seen and edited afterwards. */
private fun fresh(now: Setup) = Setup(
    now.settings.copy(pro = true, look = Look(), whiteBalance = WhiteBalance.AUTO, flash = FlashChoice.OFF),
    ManualShot(metering = Metering.SUBJECT),
    ev = null,
    zoom = 1f,
)

fun plan(goal: Goal, now: Setup, s: Sight, gear: Gear): Outcome = Builder(fresh(now), s, gear).apply {
    val steady = steadyShutter(gear, 1f, s.tripod)
    val photo = { settings("Photo mode, flash off") { it.copy(mode = CameraMode.PHOTO) } }
    when (goal) {
        Goal.FREEZE -> {
            photo()
            shutter(perSecond(1000), perSecond(250), 3200, "freezes movement")
            focus(FocusWay.CONTINUOUS, "follows the action")
        }
        Goal.BLUR_BACKGROUND -> {
            photo()
            shutter(perSecond(125), perSecond(50), 1600, "keeps a person sharp")
            focus(FocusWay.CONTINUOUS, "stays on your subject")
            say("Now go close, within about half a metre, and keep the background far away: that is what blurs it")
            skip("Computed background blur: it comes with Portrait mode in a later version")
        }
        Goal.MOODY_NIGHT -> {
            photo()
            shutter(steady, steady, 3200, if (s.tripod) "your phone is resting, so it can gather light" else "as slow as a hand can hold")
            brightness(-0.7f, "keeps the night dark")
            colour(3800, WhiteBalance.TUNGSTEN, "cool shadows beside warm lamps")
            look(Look(contrast = 20, highlights = -35, shadows = -5), "Stronger contrast, with the lamps held back")
        }
        Goal.LIGHT_TRAILS -> {
            photo()
            val longest = gear.shutterNs?.last ?: 0
            val exposure = planExposure(s.ev, gear, minOf(2_000_000_000L, longest), minOf(4_000_000_000L, longest), 100)
            both(exposure, "stays open while things move")
            if ((exposure?.second ?: 0) < 250_000_000L) skip("It is too bright here for a slow shutter. Try at dusk or in shade")
            if (!s.tripod) say("Rest the phone on something firm, or the whole picture will blur")
        }
        Goal.EVERYTHING_SHARP -> {
            photo()
            shutter(minOf(steady, perSecond(100)), steady, 800, "steady in the hand")
            metering(Metering.MATRIX)
            settings("Thirds grid, to place the horizon") { it.copy(grid = GridStyle.THIRDS) }
            say("Tap something about a third of the way into the scene")
            skip("Aperture: it is fixed on this phone")
        }
        Goal.CLOSE_UP -> {
            photo()
            shutter(perSecond(160), perSecond(60), 1600, "small movements show more up close")
            if (gear.closestFocus > 0) {
                focus(FocusWay.SINGLE, "tap the detail you want sharp")
                zoom(2f, "lets you stay back where the lens can focus")
                say("Stay at least ${(100 / gear.closestFocus).roundToInt()} cm away, the closest this lens can focus")
            } else {
                skip("Close focus: this lens has a fixed focus")
            }
        }
        Goal.BRIGHT -> {
            photo()
            brightness(0.7f, "a light, open feel")
            look(Look(contrast = -10, saturation = 5, shadows = 25, highlights = -10), "Soft contrast with lifted shadows")
        }
        Goal.SILHOUETTE -> {
            photo()
            brightness(-1.3f, "turns the subject into a dark shape")
            metering(Metering.MATRIX)
            look(Look(contrast = 25, shadows = -25), "Deeper shadows")
            say("Put your subject right in front of the brightest part of the sky")
        }
        Goal.CLEAN -> {
            photo()
            shutter(steady, steady, 100, if (s.tripod) "your phone is resting, so it can be slow" else "as slow as a hand can hold")
            if (!s.tripod) say("Rest the phone on something firm for an even cleaner photo")
        }
    }
}.done()

enum class Preset(val label: String, val video: Boolean = false) {
    CINEMATIC_PORTRAIT("Cinematic Portrait"),
    HEADSHOT("Professional Headshot"),
    GOLDEN_HOUR("Golden Hour"),
    NIGHT_STREET("Night Street"),
    LANDSCAPE("Landscape"),
    PRODUCT("Product"),
    FOOD("Food"),
    SPORTS("Sports"),
    DOCUMENTARY("Documentary Filmmaking", true),
    CINEMATIC_VIDEO("Cinematic Video", true),
    REELS("Social Media Reels", true),
    LOW_LIGHT_VIDEO("Low-Light Video", true),
}

fun plan(preset: Preset, now: Setup, s: Sight, gear: Gear): Outcome = Builder(fresh(now), s, gear).apply {
    val steady = steadyShutter(gear, 1f, s.tripod)
    val blur = "Background blur: it comes with Portrait mode in a later version"
    fun photo(shape: PhotoShape) =
        settings("Photo, ${shape.label}, flash off") { it.copy(mode = CameraMode.PHOTO, shape = shape) }

    fun video(size: VideoSize, fps: Int, kind: VideoKind = VideoKind.STANDARD) {
        settings("${kind.label.replace("Standard", "Video")}, ${size.label} at $fps FPS, steadied") {
            it.copy(mode = CameraMode.VIDEO, video = VideoSettings(size, fps, it.video.codec, it.video.quality, Steady.HYBRID, kind))
        }
    }
    when (preset) {
        Preset.CINEMATIC_PORTRAIT -> {
            photo(PhotoShape.SIXTEEN_NINE)
            zoom(2f, "gentler face shapes; step back a little")
            shutter(perSecond(125), perSecond(50), 1600, "people always move a little")
            focus(FocusWay.CONTINUOUS, "stays on the nearest eye")
            brightness(-0.3f, "richer tones")
            look(Look(ColourProfile.SOFT, contrast = 12, highlights = -25), "Soft film colours with gentle highlights")
            skip(blur)
        }
        Preset.HEADSHOT -> {
            photo(PhotoShape.FOUR_THREE)
            zoom(2f, "natural face shapes; step back a little")
            shutter(perSecond(125), perSecond(60), 1250, "a sharp face")
            focus(FocusWay.CONTINUOUS, "stays on the nearest eye")
            brightness(0.3f, "flattering on skin")
            look(Look(sharpness = 15, highlights = -10, shadows = 10), "True colours, lightly sharpened")
            skip(blur)
        }
        Preset.GOLDEN_HOUR -> {
            photo(PhotoShape.FOUR_THREE)
            shutter(perSecond(160), steady, 800, "steady in the hand")
            colour(6000, WhiteBalance.CLOUDY, "keeps the golden glow")
            brightness(-0.3f, "protects the sky")
            look(Look(ColourProfile.WARM, highlights = -25, shadows = 15), "Warm colours, sky held back, shadows lifted")
        }
        Preset.NIGHT_STREET -> {
            photo(PhotoShape.FOUR_THREE)
            shutter(steady, steady, 3200, if (s.tripod) "your phone is resting, so it can gather light" else "as slow as a hand can hold")
            brightness(-0.7f, "keeps the night dark")
            colour(3800, WhiteBalance.TUNGSTEN, "cool shadows beside warm lamps")
            look(Look(contrast = 20, highlights = -35), "Stronger contrast, with the lamps held back")
            if (!s.dark && s.ev != null && s.ev > 7) skip("It is bright here, so this will look its best after dark")
        }
        Preset.LANDSCAPE -> {
            photo(PhotoShape.FOUR_THREE)
            metering(Metering.MATRIX)
            shutter(minOf(steady, perSecond(100)), steady, 400, "steady in the hand")
            settings("Thirds grid and horizon level") { it.copy(grid = GridStyle.THIRDS, level = true) }
            look(Look(ColourProfile.VIVID, sharpness = 15, highlights = -15, shadows = 10), "Fuller colours and balanced light")
            if (gear.zoom.lenses.none { it < 0.95f }) skip("Ultra-wide view: your phone doesn't offer that lens to apps")
        }
        Preset.PRODUCT -> {
            photo(PhotoShape.FOUR_THREE)
            zoom(2f, "straight, natural shapes; step back a little")
            shutter(perSecond(100), steady, 400, "crisp details")
            focus(FocusWay.SINGLE, "tap the product once and it stays put")
            settings("Centre marker") { it.copy(centreMark = true) }
            look(Look(contrast = 5, sharpness = 25), "True colours, sharper details")
        }
        Preset.FOOD -> {
            photo(PhotoShape.FOUR_THREE)
            zoom(1.5f, "avoids your own shadow on the plate")
            shutter(perSecond(100), perSecond(50), 1000, "steady in the hand")
            brightness(0.3f, "fresh and appetising")
            look(Look(saturation = 18, contrast = 6, sharpness = 10, shadows = 10), "Richer colours")
            if (s.kelvin != null && s.kelvin < 3800) colour(s.kelvin / 100 * 100, WhiteBalance.TUNGSTEN, "takes out the orange of the lamps")
        }
        Preset.SPORTS -> {
            photo(PhotoShape.FOUR_THREE)
            shutter(perSecond(1000), perSecond(250), 3200, "freezes movement")
            focus(FocusWay.CONTINUOUS, "follows the action")
        }
        Preset.DOCUMENTARY -> {
            val size = if (gear.fastestVideo >= 2160) VideoSize.UHD else VideoSize.FHD
            video(size, 25)
            if (size != VideoSize.UHD) skip("4K: this lens doesn't offer it")
            shutter(perSecond(50), perSecond(50), 3200, "natural movement, and no flicker under 50 Hz mains lights")
            settings("Gentle wind reduction on the sound") { it.copy(sound = it.sound.copy(wind = com.kalprix.perfectshot.settings.Strength.LOW)) }
            look(Look(contrast = -8, highlights = -15), "Gentle, honest colours")
        }
        Preset.CINEMATIC_VIDEO -> {
            if (gear.noCinematic == null) {
                video(VideoSize.FHD, 24, VideoKind.CINEMATIC)
                say("Film shutter 1/48 s: natural blur in movement")
            } else {
                video(VideoSize.FHD, 24)
                skip("Cinematic mode: ${gear.noCinematic}")
            }
            look(Look(ColourProfile.SOFT, contrast = 10, highlights = -25), "Soft film colours")
            skip("Background blur in video: it comes in a later version")
        }
        Preset.REELS -> {
            video(VideoSize.FHD, 30)
            say("Vertical 9:16")
            look(Look(ColourProfile.VIVID, sharpness = 10), "Lively colours")
            if (!gear.upright) skip("You are holding the phone sideways. Hold it upright for vertical video")
        }
        Preset.LOW_LIGHT_VIDEO -> {
            video(VideoSize.FHD, 24)
            shutter(perSecond(25), perSecond(25), 6400, "gathers as much light as 24 FPS allows, without lamp flicker")
            look(Look(contrast = 5, shadows = 10), "Shadows lifted a little")
            say("Hold still or rest the phone: slow shutters show movement")
            if (!s.dark && s.ev != null && s.ev > 7) skip("It is bright here, so ordinary video will look just as good")
        }
    }
}.done()

/** The preset that fits what the camera sees, to offer first. */
fun fitting(s: Sight, isVideo: Boolean): Preset? = when {
    isVideo -> if (s.dark) Preset.LOW_LIGHT_VIDEO else Preset.CINEMATIC_VIDEO
    s.seen.moving -> Preset.SPORTS
    s.lighting == com.kalprix.perfectshot.scene.Lighting.GOLDEN -> Preset.GOLDEN_HOUR
    s.seen.scene == Scene.PERSON -> Preset.CINEMATIC_PORTRAIT
    s.seen.scene == Scene.FOOD -> Preset.FOOD
    s.seen.scene == Scene.PRODUCT -> Preset.PRODUCT
    s.dark -> Preset.NIGHT_STREET
    s.seen.scene == Scene.LANDSCAPE || s.seen.scene == Scene.ARCHITECTURE -> Preset.LANDSCAPE
    else -> null
}
