package com.kalprix.perfectshot.capability

import kotlin.math.roundToInt

/** Facts about the phone as a whole, next to the per-lens [CameraCapabilities]. */
data class DeviceCapabilities(
    val phone: String,
    val android: String,
    val sdk: Int,
    val lenses: List<CameraCapabilities>,
    /** Groups of camera ids that can run at the same time. */
    val together: List<Set<String>> = emptyList(),
    val vendorModesBack: List<String> = emptyList(),
    val vendorModesFront: List<String> = emptyList(),
    val videoEncoders: List<String> = emptyList(),
    val sensors: List<String> = emptyList(),
    val microphones: List<String> = emptyList(),
)

data class ReportRow(val name: String, val value: String, val ok: Boolean? = null)
data class ReportSection(val title: String, val rows: List<ReportRow>)

enum class Outcome { PASSED, FAILED, SKIPPED }

/** One setting that was really sent to the camera, and what the camera says it did. */
data class LiveResult(
    val lensId: String,
    val setting: String,
    val asked: String,
    val reported: String,
    val outcome: Outcome,
)

fun DeviceCapabilities.report(): List<ReportSection> = buildList {
    val usable = lenses.filter { it.listed && it.parentId == null }
    val inside = lenses.filter { it.parentId != null }
    val hidden = lenses.filter { !it.listed && it.parentId == null }
    fun names(list: List<CameraCapabilities>) =
        list.joinToString { "${lensName(it, lenses)} (id ${it.id})" }.ifEmpty { "None" }

    add(
        ReportSection(
            "Summary",
            listOf(
                ReportRow("Phone", phone),
                ReportRow("Android", "$android (API $sdk)"),
                ReportRow("Lenses this app can open", names(usable), usable.isNotEmpty()),
                ReportRow("Lenses reached by zooming", names(inside), inside.isNotEmpty()),
                ReportRow("Lenses found but not offered to apps", names(hidden)),
                ReportRow(
                    "Front and rear together",
                    if (canRunFrontAndRear()) "Yes" else "Not supported by this phone",
                    canRunFrontAndRear(),
                ),
                ReportRow("Maker's modes, rear", vendorModesBack.joinToString().ifEmpty { "None offered to apps" }, vendorModesBack.isNotEmpty()),
                ReportRow("Maker's modes, front", vendorModesFront.joinToString().ifEmpty { "None offered to apps" }, vendorModesFront.isNotEmpty()),
                ReportRow("Video encoders", videoEncoders.joinToString("; ").ifEmpty { "None found" }),
                ReportRow("Motion sensors", sensors.joinToString().ifEmpty { "None" }),
                ReportRow("Microphones", microphones.joinToString().ifEmpty { "None" }),
            ),
        ),
    )
    for (lens in lenses) {
        val note = when {
            lens.parentId != null -> " · inside camera ${lens.parentId}"
            !lens.listed -> " · not offered to apps"
            else -> ""
        }
        add(
            ReportSection(
                "${lensName(lens, lenses)} · id ${lens.id}$note",
                listOf(
                    ReportRow("Hardware level", lens.level),
                    ReportRow("Focal length", "${lens.focalMm ?: "?"} mm (like ${lens.equivalentMm?.roundToInt() ?: "?"} mm)"),
                    ReportRow("Zoom", "${lens.zoom.start}x to ${lens.zoom.endInclusive}x"),
                ) + verdicts(lens, sdk).map { ReportRow("${it.feature} ${it.name}", it.detail, it.supported) } + listOf(
                    ReportRow("Focus modes", lens.focusModes.joinToString().ifEmpty { "None" }),
                    ReportRow("Exposure priority modes", lens.exposurePriority.joinToString().ifEmpty { "None; the app must do this itself" }),
                    ReportRow("Photo sizes", photoText(lens)),
                    ReportRow("Video", videoText(lens)),
                    ReportRow("Frame rate ranges", lens.paces.joinToString { "${it.first}-${it.last}" }.ifEmpty { "None" }),
                    ReportRow(
                        "Processing",
                        "noise ${lens.noiseReduction} modes, sharpening ${lens.sharpening} modes, " +
                            "lens correction ${if (lens.lensCorrection) "yes" else "no"}, " +
                            "face detection ${if (lens.faceDetection) "yes" else "no"}",
                    ),
                ),
            ),
        )
    }
}

fun DeviceCapabilities.canRunFrontAndRear(): Boolean = together.any { group ->
    val sides = lenses.filter { it.id in group }.map { it.front }.toSet()
    sides.size == 2
}

private fun photoText(lens: CameraCapabilities): String = lens.photos
    .groupBy { it.format }
    .map { (format, sizes) ->
        format + " " + sizes.sortedByDescending { it.pixels }.take(5).joinToString { size ->
            "${size.width}x${size.height} (${size.megapixels} MP${if (size.fullSensorMode) ", full-sensor mode" else ""})"
        }
    }
    .joinToString("; ").ifEmpty { "None" }

private fun videoText(lens: CameraCapabilities): String = lens.videos
    .groupBy { it.name to it.highSpeed }
    .map { (key, modes) ->
        "${key.first} ${modes.map { it.fps }.distinct().sorted().joinToString("/")}${if (key.second) " (slow motion)" else ""}"
    }
    .joinToString("; ").ifEmpty { "None" }

fun liveSections(results: List<LiveResult>, lenses: List<CameraCapabilities>): List<ReportSection> =
    results.groupBy { it.lensId }.map { (id, rows) ->
        val name = lenses.firstOrNull { it.id == id }?.let { lensName(it, lenses) } ?: "Camera"
        ReportSection(
            "Live check · $name · id $id",
            rows.map {
                ReportRow(
                    it.setting,
                    if (it.asked.isEmpty()) it.reported else "asked ${it.asked}, camera did ${it.reported}",
                    when (it.outcome) {
                        Outcome.PASSED -> true
                        Outcome.FAILED -> false
                        Outcome.SKIPPED -> null
                    },
                )
            },
        )
    }

/** The same report as plain text, for the copy button. */
fun List<ReportSection>.asText(): String = joinToString("\n\n") { section ->
    "== ${section.title} ==\n" + section.rows.joinToString("\n") { row ->
        val mark = when (row.ok) {
            true -> "[yes] "
            false -> "[no] "
            null -> ""
        }
        "$mark${row.name}: ${row.value}"
    }
}
