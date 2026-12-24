package com.kalprix.perfectshot.settings

enum class ColourProfile(val label: String) {
    STANDARD("Standard"),
    VIVID("Vivid"),
    SOFT("Soft"),
    WARM("Warm film"),
    COOL("Cool"),
    FLAT("Flat"),
    MONO("Mono"),
    MONO_STRONG("Strong mono"),
}

/** How a photo should look. Sliders run from -100 to 100, sharpness from 0 to 100. */
data class Look(
    val profile: ColourProfile = ColourProfile.STANDARD,
    val contrast: Int = 0,
    val saturation: Int = 0,
    val sharpness: Int = 0,
    val highlights: Int = 0,
    val shadows: Int = 0,
) {
    /** True when the picture is left exactly as the camera made it. */
    val untouched get() = this == Look()
}

enum class Peaking(val label: String) { OFF("Off"), LOW("Less"), HIGH("More") }
