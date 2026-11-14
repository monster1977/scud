package ru.local.scud

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Size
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
