package ru.local.scud

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Size
import android.view.Menu
import android.view.MenuItem
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import ru.local.scud.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private val viewModel: MatchViewModel by viewModels()
    private val prefs by lazy { Prefs(this) }
    private var voiceItem: MenuItem? = null

    /** TTS is bound lazily and only while voice output is used in this session. */
    private var voiceStarted = false
    private var voice: ru.local.scud.voice.VoiceAnnouncer? = null

    private fun ensureVoice(): ru.local.scud.voice.VoiceAnnouncer {
        voice?.let { return it }
        return ru.local.scud.voice.VoiceAnnouncer(
            this,
            prefs.voiceEnginePackage.ifEmpty { null },
            prefs.voiceName.ifEmpty { null },
        ) { problem ->
            runOnUiThread { Toast.makeText(this, problem, Toast.LENGTH_LONG).show() }
        }.also {
            voice = it
            voiceStarted = true
        }
    }

    /** Rebind when the engine or voice chosen in Settings differs from the bound one. */
    private fun syncVoiceEngine() {
        val current = voice ?: return
        val wantedEngine = prefs.voiceEnginePackage.ifEmpty { null }
        val wantedVoice = prefs.voiceName.ifEmpty { null }
        if (current.enginePackage != wantedEngine || current.requestedVoice != wantedVoice) {
            current.shutdown()
            voice = null
            if (prefs.voiceEnabled) ensureVoice()
        }
    }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startCamera()
            } else {
                showStatus(getString(R.string.camera_denied))
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // CameraX mirrors the front-camera preview itself; PreviewView 1.3.4 has no mirroring API.
        binding.settingsButton.setOnClickListener {
            startActivity(android.content.Intent(this, SettingsActivity::class.java))
        }

        if (prefs.voiceEnabled) ensureVoice()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            showStatus(getString(R.string.camera_denied))
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }

        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                viewModel.state.collect(::render)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.reloadIndex() // pick up DB changes made in Settings
        syncVoiceEngine() // pick up a TTS engine chosen in Settings
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main_menu, menu)
        voiceItem = menu.findItem(R.id.voiceToggle)
        applyVoiceIcon()
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId != R.id.voiceToggle) return super.onOptionsItemSelected(item)
        prefs.voiceEnabled = !prefs.voiceEnabled
        if (prefs.voiceEnabled) {
            ensureVoice().sayNow(getString(R.string.voice_on)) // bind the engine and confirm by voice
        } else if (voiceStarted) {
            voice?.stopSpeaking()
        }
        applyVoiceIcon()
        Toast.makeText(this, voiceToastMessage(), Toast.LENGTH_LONG).show()
        return true
    }

    private fun applyVoiceIcon() {
        val item = voiceItem ?: return
        item.setIcon(if (prefs.voiceEnabled) R.drawable.ic_voice_on else R.drawable.ic_voice_off)
        item.setTitle(
            if (prefs.voiceEnabled) {
                getString(R.string.voice_on)
            } else {
                getString(R.string.voice_off)
            },
        )
    }

    private fun voiceToastMessage(): String {
        if (!prefs.voiceEnabled) return getString(R.string.voice_off)
        val announcer = ensureVoice()
        val error = announcer.availabilityError()
        if (error != null) return getString(R.string.voice_unavailable_fmt, error)
        return getString(R.string.voice_on) + " · " +
            getString(R.string.voice_engine_fmt, announcer.engineLanguage())
    }

    override fun onDestroy() {
        super.onDestroy()
        voice?.shutdown()
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val provider = cameraProviderFuture.get() ?: return@addListener

            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(binding.previewView.surfaceProvider)
            }

            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(640, 480),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                            ),
                        )
                        .build(),
                )
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
                .also {
                    it.setAnalyzer(viewModel.analysisExecutor) { image ->
                        viewModel.analyze(image)
                    }
                }

            provider.bindToLifecycle(
                this, CameraSelector.DEFAULT_FRONT_CAMERA, preview, analysis,
            )
        }, ContextCompat.getMainExecutor(this))
    }

    private fun render(state: MatchState) {
        if (prefs.voiceEnabled) {
            if (state.status == RecognitionStatus.MATCHED) {
                ensureVoice().announce(state.name)
            } else if (voiceStarted) {
                voice?.personLost() // the next person in frame is announced right away
            }
        }
        binding.matchName.text = when (state.status) {
            RecognitionStatus.MATCHED -> state.name
            else -> ""
        }
        binding.matchConfidence.text = if (state.status == RecognitionStatus.MATCHED) {
            getString(R.string.confidence_fmt, state.percent)
        } else {
            ""
        }
        binding.statusText.text = when (state.status) {
            RecognitionStatus.NO_DB -> getString(R.string.empty_db)
            RecognitionStatus.NO_FACE -> getString(R.string.no_face)
            RecognitionStatus.NOT_MATCHED -> getString(R.string.unknown)
            RecognitionStatus.MATCHED -> ""
            RecognitionStatus.CAMERA_DENIED -> getString(R.string.camera_denied)
        }
        binding.simText.text = when (state.status) {
            RecognitionStatus.MATCHED ->
                getString(R.string.sim_fmt, state.sim, state.altName, state.altSim)
            RecognitionStatus.NOT_MATCHED ->
                getString(R.string.sim_best_fmt, state.sim, state.altName)
            else -> getString(R.string.db_fmt, state.dbPersons, state.dbImages)
        }
    }

    private fun showStatus(text: String) {
        binding.statusText.text = text
    }
}
