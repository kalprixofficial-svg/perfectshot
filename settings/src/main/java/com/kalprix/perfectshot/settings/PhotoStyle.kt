package com.kalprix.perfectshot.settings

/** What kind of photo to take. Professional Mode is separate and ignores this. */
enum class PhotoStyle(val label: String, val about: String, val look: Look = Look()) {
    AUTO("Auto", "Recognises the scene and sets the camera. Hold the shutter button for a burst."),
    NIGHT("Night", "Takes several photos and merges them, for a brighter picture with less grain. Hold still for a few seconds."),
    HDR("HDR", "Takes several darker photos and merges them, so bright skies and deep shadows both keep their detail."),
    LONG("Long Exposure", "Gathers light for seconds. Rest the phone on something firm."),
    ACTION("Action", "A fast shutter that freezes movement, with focus on your subject. Hold the button for a burst."),
    FOOD(
        "Food", "Fresh, richer colours, shown live. Automatic zoom frames the plate.",
        Look(saturation = 18, contrast = 6, sharpness = 10, highlights = -5, shadows = 12),
    ),
    MACRO("Macro", "For tiny things: focuses close, at 2x so your phone doesn't block the light."),
}

/** How strongly the camera itself cleans or sharpens. AUTO leaves it to the phone's maker. */
enum class Strictness(val label: String) { AUTO("Auto"), OFF("Off"), LOW("Light"), HIGH("Strong") }
