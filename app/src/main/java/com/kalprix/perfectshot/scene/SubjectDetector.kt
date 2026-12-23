package com.kalprix.perfectshot.scene

import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.objects.defaults.PredefinedCategory
import java.io.Closeable
import java.util.concurrent.TimeUnit

/**
 * Runs ML Kit's detectors, whose models are packed inside the app, so nothing is downloaded or
 * uploaded. Call [detect] from a background thread: it waits for the answers.
 */
class SubjectDetector : Closeable {
    private val faces = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setMinFaceSize(0.08f)
            .enableTracking()
            .build(),
    )
    private val objects = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build(),
    )
    private val labeler = ImageLabeling.getClient(
        ImageLabelerOptions.Builder().setConfidenceThreshold(0.6f).build(),
    )

    private var labels: Map<String, Float> = emptyMap()
    private var labelledAt: Long? = null

    /** [toScreen] converts a box given as fractions of the upright picture into screen terms. */
    fun detect(image: InputImage, now: Long, toScreen: (Box) -> Box): Detections {
        val sideways = image.rotationDegrees % 180 != 0
        val width = (if (sideways) image.height else image.width).toFloat()
        val height = (if (sideways) image.width else image.height).toFloat()
        fun place(r: Rect) =
            toScreen(Box(r.left / width, r.top / height, r.right / width, r.bottom / height))

        val facesTask = faces.process(image)
        val objectsTask = objects.process(image)
        // The overall scene changes slowly, so it is only checked about once a second.
        val last = labelledAt
        val labelsTask = if (last == null || now - last > 800) labeler.process(image) else null

        val foundFaces = Tasks.await(facesTask, 3, TimeUnit.SECONDS)
        val foundObjects = Tasks.await(objectsTask, 3, TimeUnit.SECONDS)
        if (labelsTask != null) {
            labels = Tasks.await(labelsTask, 3, TimeUnit.SECONDS).associate { it.text to it.confidence }
            labelledAt = now
        }

        return Detections(
            faces = foundFaces
                .map { Found(it.trackingId, place(it.boundingBox), isFace = true) }
                .filter { it.isVisible() },
            objects = foundObjects
                .map { item ->
                    Found(
                        item.trackingId,
                        place(item.boundingBox),
                        isFood = item.labels.any {
                            it.index == PredefinedCategory.FOOD_INDEX && it.confidence > 0.6f
                        },
                    )
                }
                .filter { it.isVisible() },
            labels = labels,
        )
    }

    /** The camera sees a little more than the screen shows; ignore what the user can't see. */
    private fun Found.isVisible() = box.centerX in 0f..1f && box.centerY in 0f..1f

    override fun close() {
        faces.close()
        objects.close()
        labeler.close()
    }
}
