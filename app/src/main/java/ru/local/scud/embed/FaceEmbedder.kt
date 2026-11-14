package ru.local.scud.embed

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.graphics.Bitmap
import java.nio.FloatBuffer

/**
 * Runs the MobileFaceNet embedding model (assets/face/face_embed.onnx):
 * input 1x3x112x112, RGB in [-1,1] (mean 127.5, std 127.5),
 * output 1x512 embedding, L2-normalized here.
 */
class FaceEmbedder(assets: android.content.res.AssetManager) {

    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val session: OrtSession
    private val inputName: String
    private val outputName: String

    init {
        val bytes = assets.open(MODEL_PATH).use { it.readBytes() }
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(2)
        }
        session = env.createSession(bytes, options)
        inputName = session.inputNames.first()
        outputName = session.outputNames.first()
    }

    val embeddingDim: Int by lazy {
        val info = session.outputInfo[outputName]?.info as? TensorInfo
        val dims = info?.shape
        if (dims != null && dims.size >= 2) dims[1].toInt() else DEFAULT_DIM
    }

    /** Embed an aligned 112x112 face bitmap into an L2-normalized vector. */
    fun embed(aligned: Bitmap): FloatArray {
        require(aligned.width == SIZE && aligned.height == SIZE) {
            "bitmap must be ${SIZE}x$SIZE, got ${aligned.width}x${aligned.height}"
        }
        val pixels = IntArray(SIZE * SIZE)
        aligned.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)

        val plane = SIZE * SIZE
        val data = FloatArray(3 * plane)
        for (i in pixels.indices) {
            val c = pixels[i]
            data[i] = (((c shr 16) and 0xFF) - 127.5f) / 127.5f          // R
            data[plane + i] = (((c shr 8) and 0xFF) - 127.5f) / 127.5f   // G
            data[2 * plane + i] = ((c and 0xFF) - 127.5f) / 127.5f       // B
        }

        OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, 3, SIZE.toLong(), SIZE.toLong())).use { input ->
            session.run(mapOf(inputName to input)).use { result ->
                @Suppress("UNCHECKED_CAST") // float output carrier is float[][] for a [1, N] tensor
                val out = ((result.get(outputName).get() as OnnxTensor).getValue() as Array<FloatArray>)[0]
                return l2Normalize(out)
            }
        }
    }

    private fun l2Normalize(v: FloatArray): FloatArray {
        var norm = 0.0
        for (x in v) norm += x.toDouble() * x
        if (norm == 0.0) return v
        val inv = (1.0 / kotlin.math.sqrt(norm)).toFloat()
        for (i in v.indices) v[i] *= inv
        return v
    }

    fun close() {
        session.close()
    }

    companion object {
        const val MODEL_PATH = "face/face_embed.onnx"
        const val SIZE = 112
        private const val DEFAULT_DIM = 512
    }
}
