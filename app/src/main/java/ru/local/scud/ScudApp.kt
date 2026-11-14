package ru.local.scud

import android.app.Application
import ru.local.scud.embed.FaceEmbedder

class ScudApp : Application() {

    /** Shared ONNX embedding session — loading is expensive, so it lives app-wide. */
    val faceEmbedder: FaceEmbedder by lazy { FaceEmbedder(assets) }
}
