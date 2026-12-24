package com.kalprix.perfectshot.settings

enum class MicChoice(val label: String) {
    AUTO("Auto"), BUILT_IN("Phone"), WIRED("Wired"), USB("USB"), BLUETOOTH("Bluetooth")
}

enum class SoundShape(val label: String) { STEREO("Stereo"), MONO("Mono"), MIC_1("Mic 1 only"), MIC_2("Mic 2 only") }

enum class Strength(val label: String) { OFF("Off"), LOW("Low"), HIGH("High") }

data class SoundSettings(
    val mic: MicChoice = MicChoice.AUTO,
    val shape: SoundShape = SoundShape.STEREO,
    val wind: Strength = Strength.OFF,
    val clean: Strength = Strength.OFF,
    val voice: Boolean = false,
    /** Sound follows the zoom. */
    val zoom: Boolean = false,
    /** In decibels. */
    val gain: Int = 0,
) {
    /** Whether anything has to be done to the sound at all. */
    val changesSound: Boolean
        get() = shape != SoundShape.STEREO || wind != Strength.OFF || clean != Strength.OFF || voice || zoom || gain != 0
}

val GAIN_RANGE = -12..24
