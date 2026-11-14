package ru.local.scud.face

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.util.Log
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.sqrt

/** Five facial landmarks in the display-rotated image space (ML Kit reports). */
data class Landmarks(
    val leftEyeX: Float,
    val leftEyeY: Float,
    val rightEyeX: Float,
    val rightEyeY: Float,
    val noseX: Float,
    val noseY: Float,
    val mouthLeftX: Float,
    val mouthLeftY: Float,
    val mouthRightX: Float,
    val mouthRightY: Float,
) {
    val interEyeDistance: Float
        get() = hypot((rightEyeX - leftEyeX).toDouble(), (rightEyeY - leftEyeY).toDouble()).toFloat()
}

/**
 * Crops and normalizes a face to [ALIGNED_SIZE]x[ALIGNED_SIZE] using a
 * least-squares similarity transform from the 5 detected landmarks to the
 * insightface ArcFace reference template (112x112 canonical space).
 *
 * ML Kit names landmarks by their position IN THE IMAGE (RIGHT_EYE is the eye
 * on the right side of the image, verified on-device), while insightface lists
 * the eye appearing on the LEFT of the image first. So template slot 0 pairs
 * with ML Kit LEFT_EYE, slot 3 with MOUTH_LEFT etc.
 */
class Aligner {

    /** insightface ArcFace 112x112 landmark template (arcface_dst, appears-left first). */
    private val template = arrayOf(
        floatArrayOf(38.2946f, 51.6963f), // eye on image left  (subject right)
        floatArrayOf(73.5318f, 51.5014f), // eye on image right (subject left)
        floatArrayOf(56.0252f, 71.7366f), // nose
        floatArrayOf(41.5493f, 92.3655f), // mouth corner on image left
        floatArrayOf(70.7299f, 92.2041f), // mouth corner on image right
    )

    /** Warps [source] into an aligned 112x112 face bitmap; null on implausible fit. */
    fun align(
        source: Bitmap,
        landmarks: Landmarks,
        rotationDegrees: Int,
        rawWidth: Int,
        rawHeight: Int,
    ): Bitmap? {
        val matrix = rawToAlignedMatrix(landmarks, rotationDegrees, rawWidth, rawHeight) ?: return null
        val out = Bitmap.createBitmap(ALIGNED_SIZE, ALIGNED_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)
        canvas.concat(matrix)
        canvas.drawBitmap(source, 0f, 0f, Paint().apply { isFilterBitmap = true })
        return out
    }

    /** Combined raw -> display -> aligned affine matrix; null when the similarity
     *  fit scale diverges from the eye-distance-implied scale (garbled landmarks). */
    fun rawToAlignedMatrix(
        landmarks: Landmarks,
        rotationDegrees: Int,
        rawWidth: Int,
        rawHeight: Int,
    ): Matrix? {
        val toAligned = fitSimilarity(template, detectedPoints(landmarks)) // display -> aligned
        val fitScale = kotlin.math.hypot(toAligned[0].toDouble(), toAligned[3].toDouble())
        val expected = TEMPLATE_EYE_DIST / landmarks.interEyeDistance
        if (fitScale !in expected * 0.4..expected * 2.5) {
            Log.w(TAG, "implausible fit scale %.3f vs expected %.3f (eyeDist=%.1f)".format(
                Locale.US, fitScale, expected, landmarks.interEyeDistance))
            return null
        }
        val toDisplay = rotationMatrix(rotationDegrees, rawWidth, rawHeight) // raw -> display
        val combined = Matrix()
        combined.setValues(toAligned)
        combined.preConcat(Matrix().apply { setValues(toDisplay) }) // combined = aligned • display = apply display first
        return combined
    }

    private fun detectedPoints(l: Landmarks) = arrayOf(
        floatArrayOf(l.leftEyeX, l.leftEyeY),   // appears-left (ML Kit image-left)
        floatArrayOf(l.rightEyeX, l.rightEyeY),
        floatArrayOf(l.noseX, l.noseY),
        floatArrayOf(l.mouthLeftX, l.mouthLeftY),
        floatArrayOf(l.mouthRightX, l.mouthRightY),
    )

    private fun rotationMatrix(deg: Int, w: Int, h: Int): FloatArray =
        when (((deg % 360) + 360) % 360) {
            90 -> floatArrayOf(0f, -1f, h.toFloat(), 1f, 0f, 0f, 0f, 0f, 1f)
            180 -> floatArrayOf(-1f, 0f, w.toFloat(), 0f, -1f, h.toFloat(), 0f, 0f, 1f)
            270 -> floatArrayOf(0f, 1f, 0f, -1f, 0f, w.toFloat(), 0f, 0f, 1f)
            else -> floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        }

    /**
     * Closed-form least-squares similarity transform (uniform scale +
     * rotation + translation) mapping [src] onto [dst].
     * Returns a 9-element row-major affine matrix.
     */
    private fun fitSimilarity(dst: Array<FloatArray>, src: Array<FloatArray>): FloatArray {
        require(dst.size == src.size && dst.size >= 2)
        var csx = 0.0
        var csy = 0.0
        var cdx = 0.0
        var cdy = 0.0
        for (i in src.indices) {
            csx += src[i][0]; csy += src[i][1]
            cdx += dst[i][0]; cdy += dst[i][1]
        }
        val n = src.size
        csx /= n; csy /= n; cdx /= n; cdy /= n

        var dot = 0.0   // sum(a·b)
        var cross = 0.0 // sum(a x b)
        var norm = 0.0  // sum|a|^2
        for (i in src.indices) {
            val ax = src[i][0] - csx
            val ay = src[i][1] - csy
            val bx = dst[i][0] - cdx
            val by = dst[i][1] - cdy
            dot += ax * bx + ay * by
            cross += ax * by - ay * bx
            norm += ax * ax + ay * ay
        }
        if (norm == 0.0) return floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)

        val p = dot / norm
        val q = cross / norm
        // A = [[p, -q], [q, p]] maps centered src onto centered dst.
        val tx = cdx - (p * csx - q * csy)
        val ty = cdy - (q * csx + p * csy)
        return floatArrayOf(
            p.toFloat(), -q.toFloat(), tx.toFloat(),
            q.toFloat(), p.toFloat(), ty.toFloat(),
            0f, 0f, 1f,
        )
    }

    companion object {
        const val ALIGNED_SIZE = 112
        private const val TAG = "Aligner"
        private const val TEMPLATE_EYE_DIST = 35.2372
    }
}
