package com.kalprix.perfectshot.scene

import android.graphics.Rect
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import com.google.mlkit.vision.objects.defaults.PredefinedCategory
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Runs ML Kit's detectors, whose models are packed inside the app, so nothing is downloaded or
 * uploaded. Call [detect] on [thread]: it waits for the answers.
 */
class SubjectDetector private constructor() {
    private val faces = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setMinFaceSize(0.08f)
            .enableTracking()
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .build(),
    )
    private val objects = ObjectDetection.getClient(
        ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.SINGLE_IMAGE_MODE)
            .enableMultipleObjects()
            .enableClassification()
            .build(),
    )
    private val labeler = ImageLabeling.getClient(
        ImageLabelerOptions.Builder().setConfidenceThreshold(0.6f).build(),
    )

    private var labels: Map<String, Float> = emptyMap()
    private var labelledAt: Long? = null
    private var reportedFailure = false

    /** Call when looking at something new, so the last scene isn't carried over. */
    fun startFresh() {
        labels = emptyMap()
        labelledAt = null
    }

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

        // Wait for every detector, even if one fails: they all read the same picture, which must
        // not be released while in use. The first look is slow because the models are loading.
        Tasks.await(Tasks.whenAllComplete(listOfNotNull(facesTask, objectsTask, labelsTask)))
        val foundFaces = facesTask.answer().orEmpty()
        val foundObjects = objectsTask.answer().orEmpty()
        labelsTask?.answer()?.let { answer ->
            labels = answer.associate { it.text to it.confidence }
            labelledAt = now
        }

        return Detections(
            faces = foundFaces
                .map { face ->
                    val open = listOfNotNull(face.leftEyeOpenProbability, face.rightEyeOpenProbability)
                    Found(
                        face.trackingId,
                        place(face.boundingBox),
                        isFace = true,
                        eye = nearestEye(
                            listOfNotNull(
                                face.getLandmark(FaceLandmark.LEFT_EYE)?.position,
                                face.getLandmark(FaceLandmark.RIGHT_EYE)?.position,
                            ).map { it.x / width to it.y / height },
                            face.headEulerAngleY,
                        )?.let { (x, y) -> toScreen(Box(x, y, x, y)).let { it.left to it.top } },
                        eyesOpen = open.minOrNull(),
                        smile = face.smilingProbability,
                    )
                }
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

    private fun <T> Task<T>.answer(): T? {
        if (isSuccessful) return result
        if (!reportedFailure) Log.w("PerfectShot", "A detector failed", exception)
        reportedFailure = true
        return null
    }

    /** The camera sees a little more than the screen shows; ignore what the user can't see. */
    private fun Found.isVisible() = box.centerX in 0f..1f && box.centerY in 0f..1f

    companion object {
        /**
         * Everything runs on this one thread with one detector, kept for as long as the app is
         * running. ML Kit can crash if a detector closes while another one starts, which would
         * otherwise happen each time the camera restarts.
         */
        val thread: ExecutorService = Executors.newSingleThreadExecutor { Thread(it, "scene-analysis") }
        val shared: SubjectDetector by lazy { SubjectDetector() }
    }
}
