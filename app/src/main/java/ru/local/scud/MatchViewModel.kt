package ru.local.scud

import android.app.Application
import androidx.camera.core.ImageProxy
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.local.scud.embed.FaceEmbedder
import ru.local.scud.face.Aligner
import ru.local.scud.face.Detector
import ru.local.scud.match.Candidate
import ru.local.scud.match.Matcher
import ru.local.scud.repo.EmbeddingCache
import ru.local.scud.repo.FaceEntry
import ru.local.scud.repo.FaceRepository
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

enum class RecognitionStatus { NO_DB, NO_FACE, NOT_MATCHED, MATCHED, CAMERA_DENIED }

data class MatchState(
    val status: RecognitionStatus = RecognitionStatus.NO_DB,
    val name: String? = null,
    val sim: Float = 0f,
    val percent: Int = 0,
    val altName: String? = null,
    val altSim: Float = 0f,
    val dbPersons: Int = 0,
    val dbImages: Int = 0,
)

/**
 * Runs the frame pipeline: detect -> align -> embed -> match,
 * and publishes [MatchState] for the UI.
 */
class MatchViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = Prefs(app)
    private val detector = Detector()
    private val aligner = Aligner()
    private val embedder: FaceEmbedder = (app as ScudApp).faceEmbedder
    private val cache = EmbeddingCache(app)
    val repository = FaceRepository(app, detector, aligner, embedder)

    private val frameExecutor = Executors.newSingleThreadExecutor()

    /** CameraX ImageAnalysis should deliver frames on this executor. */
    val analysisExecutor: Executor = frameExecutor
    private val busy = AtomicBoolean(false)

    private val _state = MutableStateFlow(MatchState())
    val state: StateFlow<MatchState> = _state.asStateFlow()

    // Replaced wholesale by reloadIndex(); read from the frame thread only.
    private var entries: List<FaceEntry> = emptyList()
    private var stats: Pair<Int, Int> = 0 to 0

    init {
        reloadIndex()
    }

    /** Re-read the embedding cache (call after reindex or on resume). */
    fun reloadIndex() {
        frameExecutor.execute {
            val dim = embedder.embeddingDim
            entries = cache.all().filter { it.embedding.size == dim }
            stats = repository.stats()
            publishStats()
        }
    }

    /** Entry point from ImageAnalysis; takes ownership of [image] until processed. */
    fun analyze(image: ImageProxy) {
        if (!busy.compareAndSet(false, true)) {
            image.close()
            return
        }
        frameExecutor.execute {
            try {
                processFrame(image)
            } catch (t: Throwable) {
                android.util.Log.w(TAG, "frame failed", t)
                _state.value = _state.value.copy(status = RecognitionStatus.NO_FACE)
            } finally {
                image.close()
                busy.set(false)
            }
        }
    }

    private fun processFrame(image: ImageProxy) {
        val index = entries
        if (index.isEmpty()) {
            _state.value = MatchState(
                status = RecognitionStatus.NO_DB,
                dbPersons = stats.first, dbImages = stats.second,
            )
            return
        }

        val face = detector.detectBest(image)
        val landmarks = face?.let { Detector.landmarksOf(it) }
        if (landmarks == null || landmarks.interEyeDistance < MIN_EYE_DIST) {
            _state.value = MatchState(
                status = RecognitionStatus.NO_FACE,
                dbPersons = stats.first, dbImages = stats.second,
            )
            return
        }

        val bitmap = image.toBitmap()
        val aligned = aligner.align(
            bitmap, landmarks, image.imageInfo.rotationDegrees, image.width, image.height,
        )
        if (aligned == null) {
            _state.value = MatchState(
                status = RecognitionStatus.NO_FACE,
                dbPersons = stats.first, dbImages = stats.second,
            )
            return
        }
        val embedding = embedder.embed(aligned)

        val candidates = Matcher.bestPerName(
            index.map { Candidate(it.name, Matcher.cosine(embedding, it.embedding)) }
        )
        val shown = Matcher.decide(
            previous = _state.value.name,
            candidates = candidates,
            threshold = prefs.rawThreshold,
            hysteresisMargin = Prefs.HYSTERESIS_MARGIN,
        )

        val top = candidates.firstOrNull()
        val alt = candidates.dropWhile { shown != null && it.name == shown.name }.firstOrNull()

        _state.value = if (shown == null) {
            MatchState(
                status = RecognitionStatus.NOT_MATCHED,
                sim = top?.sim ?: 0f,
                altName = top?.name,
                altSim = top?.sim ?: 0f,
                dbPersons = stats.first, dbImages = stats.second,
            )
        } else {
            MatchState(
                status = RecognitionStatus.MATCHED,
                name = shown.name,
                sim = shown.sim,
                percent = Matcher.confidencePercent(shown.sim, prefs.calCoef),
                altName = alt?.name,
                altSim = alt?.sim ?: 0f,
                dbPersons = stats.first, dbImages = stats.second,
            )
        }
    }

    private fun publishStats() {
        val cur = _state.value
        _state.value = cur.copy(dbPersons = stats.first, dbImages = stats.second)
    }

    override fun onCleared() {
        frameExecutor.shutdown()
        cache.close()
    }

    companion object {
        private const val TAG = "MatchViewModel"
        private const val MIN_EYE_DIST = 25f
    }
}
