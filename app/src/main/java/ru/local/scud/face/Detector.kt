package ru.local.scud.face

import android.graphics.Bitmap
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageProxy

/** ML Kit wrapper: detects the single best (largest) face with full landmarks. */
class Detector {

    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_NONE)
            .build()
    )

    /** Detects on a live camera frame; landmarks are in display-rotated space. */
    // ImageProxy.image is an experimental CameraX API; the marker silences the opt-in check.
    @androidx.annotation.OptIn(markerClass = [ExperimentalGetImage::class])
    fun detectBest(image: ImageProxy): Face? {
        val frame = image.image ?: return null
        val input = InputImage.fromMediaImage(frame, image.imageInfo.rotationDegrees)
        return bestFace(awaitDetect(input))
    }

    /** Detects on a static bitmap (reference photos), rotation 0. */
    fun detectBest(bitmap: Bitmap): Face? {
        val input = InputImage.fromBitmap(bitmap, 0)
        return bestFace(awaitDetect(input))
    }

    private fun awaitDetect(input: InputImage): List<Face> =
        Tasks.await(detector.process(input))

    private fun bestFace(faces: List<Face>): Face? =
        faces.filter { landmarksOf(it) != null }
            .maxByOrNull { it.boundingBox.width().toDouble() * it.boundingBox.height().toDouble() }

    companion object {
        /** Convert ML Kit landmarks; null when any required landmark is missing. */
        fun landmarksOf(face: Face): Landmarks? {
            val le = face.getLandmark(FaceLandmark.LEFT_EYE)?.position ?: return null
            val re = face.getLandmark(FaceLandmark.RIGHT_EYE)?.position ?: return null
            val nose = face.getLandmark(FaceLandmark.NOSE_BASE)?.position ?: return null
            val ml = face.getLandmark(FaceLandmark.MOUTH_LEFT)?.position ?: return null
            val mr = face.getLandmark(FaceLandmark.MOUTH_RIGHT)?.position ?: return null
            return Landmarks(
                leftEyeX = le.x, leftEyeY = le.y,
                rightEyeX = re.x, rightEyeY = re.y,
                noseX = nose.x, noseY = nose.y,
                mouthLeftX = ml.x, mouthLeftY = ml.y,
                mouthRightX = mr.x, mouthRightY = mr.y,
            )
        }
    }
}
