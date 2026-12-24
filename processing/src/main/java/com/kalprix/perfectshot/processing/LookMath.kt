package com.kalprix.perfectshot.processing

import com.kalprix.perfectshot.settings.ColourProfile
import com.kalprix.perfectshot.settings.Look
import kotlin.math.max

/** The numbers behind a [Look], ready for the graphics chip. */
data class LookNumbers(
    val red: Float,
    val green: Float,
    val blue: Float,
    /** Lifts black towards grey. */
    val fade: Float,
    val contrast: Float,
    val saturation: Float,
    val highlights: Float,
    val shadows: Float,
    val sharpness: Float,
)

/** A profile sets the starting point, and the sliders move from there. */
fun Look.numbers(): LookNumbers {
    val base = when (profile) {
        ColourProfile.STANDARD -> LookNumbers(1f, 1f, 1f, 0f, 0f, 0f, 0f, 0f, 0f)
        ColourProfile.VIVID -> LookNumbers(1f, 1f, 1f, 0f, .25f, .4f, 0f, 0f, 0f)
        ColourProfile.SOFT -> LookNumbers(1.01f, 1f, .99f, .02f, -.25f, -.12f, -.2f, .25f, 0f)
        ColourProfile.WARM -> LookNumbers(1.06f, 1f, .88f, .03f, .1f, -.08f, -.15f, .1f, 0f)
        ColourProfile.COOL -> LookNumbers(.92f, 1f, 1.08f, 0f, .1f, -.05f, 0f, 0f, 0f)
        ColourProfile.FLAT -> LookNumbers(1f, 1f, 1f, .05f, -.6f, -.35f, -.45f, .45f, 0f)
        ColourProfile.MONO -> LookNumbers(1f, 1f, 1f, 0f, .1f, -1f, 0f, 0f, 0f)
        ColourProfile.MONO_STRONG -> LookNumbers(1f, 1f, 1f, 0f, .7f, -1f, 0f, -.2f, 0f)
    }
    fun add(start: Float, slider: Int) = (start + slider / 100f).coerceIn(-1f, 1f)
    val mono = base.saturation <= -1f
    return base.copy(
        contrast = add(base.contrast, contrast),
        saturation = if (mono) -1f else add(base.saturation, saturation),
        highlights = add(base.highlights, highlights),
        shadows = add(base.shadows, shadows),
        sharpness = (sharpness / 100f).coerceIn(0f, 1f),
    )
}

/**
 * The brightness curve. Each part leaves pure black and pure white where they are and never
 * reverses the order of tones, so smooth areas stay smooth.
 */
fun LookNumbers.tone(y: Float): Float {
    var v = y
    v += shadows * .9f * v * (1 - v) * (1 - v) * (1 - v)
    v += highlights * .9f * (1 - v) * v * v * v
    v += contrast * .8f * v * (1 - v) * (2 * v - 1)
    return v.coerceIn(0f, 1f)
}

/** The same sums as [LOOK_SHADER], without sharpening. Used to check the graphics chip's answers. */
fun LookNumbers.apply(r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
    var x = (r * red).coerceIn(0f, 1f)
    var y = (g * green).coerceIn(0f, 1f)
    var z = (b * blue).coerceIn(0f, 1f)
    val before = .299f * x + .587f * y + .114f * z
    val lift = tone(before) / max(before, .0001f)
    x *= lift; y *= lift; z *= lift
    val grey = .299f * x + .587f * y + .114f * z
    val colour = 1 + if (saturation > 0) saturation * .8f else saturation
    fun finish(v: Float) = ((grey + (v - grey) * colour).coerceIn(0f, 1f) * (1 - fade) + fade).coerceIn(0f, 1f)
    return Triple(finish(x), finish(y), finish(z))
}

/** The one colour program. The live view and saved photos both run exactly this. */
internal const val LOOK_SHADER = """
uniform vec3 uGain;
uniform vec4 uTone; // contrast, saturation, highlights, shadows
uniform vec2 uMore; // fade, sharpness
const vec3 WEIGHTS = vec3(0.299, 0.587, 0.114);

vec3 look(vec3 c, vec3 around) {
    c += (c - around) * uMore.y * 1.6;
    c = clamp(c * uGain, 0.0, 1.0);
    float before = dot(c, WEIGHTS);
    float v = before;
    v += uTone.w * 0.9 * v * (1.0 - v) * (1.0 - v) * (1.0 - v);
    v += uTone.z * 0.9 * (1.0 - v) * v * v * v;
    v += uTone.x * 0.8 * v * (1.0 - v) * (2.0 * v - 1.0);
    c *= clamp(v, 0.0, 1.0) / max(before, 0.0001);
    float grey = dot(c, WEIGHTS);
    float colour = 1.0 + (uTone.y > 0.0 ? uTone.y * 0.8 : uTone.y);
    c = clamp(vec3(grey) + (c - vec3(grey)) * colour, 0.0, 1.0);
    return clamp(c * (1.0 - uMore.x) + uMore.x, 0.0, 1.0);
}
"""
