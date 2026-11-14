package ru.local.scud

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Size
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import ru.local.scud.databinding.ActivityCaptureBinding
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Snapshot session for one new person: [MAX_CAPTURES] front-camera shots max,
 * saved to capture_tmp and moved to faces/<name>/ when the user presses Готово.
 */
class CaptureActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCaptureBinding
    private lateinit var personName: String

    private val captured = mutableListOf<File>()
    private var imageCapture: ImageCapture? = null
    private val busy = AtomicBoolean(false)
    private var saved = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startCamera() else finish()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCaptureBinding.inflate(layoutInflater)
        setContentView(binding.root)

        personName = intent.getStringExtra(EXTRA_NAME)?.trim().orEmpty()
        if (personName.isEmpty()) {
            finish()
            return
        }
        binding.nameLabel.text = getString(R.string.capture_name_fmt, personName)
        updateCounter()

        binding.captureButton.setOnClickListener { takeShot() }
        binding.doneButton.setOnClickListener { finishAndSave() }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val provider = cameraProviderFuture.get() ?: return@addListener

            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(binding.previewView.surfaceProvider)
            }

            val capture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                .setResolutionSelector(
                    ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(1280, 960),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER,
                            ),
                        )
                        .build(),
                )
                .build()
            imageCapture = capture

            provider.bindToLifecycle(
                this, CameraSelector.DEFAULT_FRONT_CAMERA, preview, capture,
            )
        }, ContextCompat.getMainExecutor(this))
    }

    private fun takeShot() {
        val capture = imageCapture ?: return
        if (!busy.compareAndSet(false, true)) return
        if (captured.size >= MAX_CAPTURES) {
            busy.set(false)
            Toast.makeText(this, getString(R.string.capture_max_fmt, MAX_CAPTURES), Toast.LENGTH_SHORT).show()
            return
        }

        val tmpDir = tmpDir()
        val file = File(tmpDir, "shot_%03d.jpg".format(captured.size + 1))
        val options = ImageCapture.OutputFileOptions.Builder(file).build()

        capture.takePicture(
            options,
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    busy.set(false)
                    captured += file
                    addThumbnail(file)
                    updateCounter()
                }

                override fun onError(exception: ImageCaptureException) {
                    busy.set(false)
                    file.delete()
                    Toast.makeText(this@CaptureActivity, "Снимок не удался: ${exception.message}", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }

    private fun addThumbnail(file: File) {
        val thumb = decodeThumbnail(file, 72) ?: return
        val view = ImageView(this).apply {
            setImageBitmap(thumb)
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        val sizePx = (72 * resources.displayMetrics.density).toInt()
        val marginPx = (4 * resources.displayMetrics.density).toInt()
        view.layoutParams = android.widget.LinearLayout.LayoutParams(sizePx, sizePx).apply {
            marginStart = marginPx
            marginEnd = marginPx
        }
        binding.thumbnailRow.addView(view)
    }

    private fun decodeThumbnail(file: File, maxDim: Int): android.graphics.Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim * 4 || bounds.outHeight / sample > maxDim * 4) sample *= 2
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private fun updateCounter() {
        binding.captureCounter.text = getString(R.string.capture_count_fmt, captured.size, MAX_CAPTURES)
        binding.doneButton.isEnabled = captured.size >= MIN_CAPTURES
        binding.captureButton.isEnabled = captured.size < MAX_CAPTURES
    }

    private fun finishAndSave() {
        if (captured.size < MIN_CAPTURES) return
        val dir = File(File(getExternalFilesDir(null), "faces"), sanitizeName(personName)).apply { mkdirs() }
        var moved = 0
        val stamp = System.currentTimeMillis()
        captured.forEachIndexed { i, src ->
            val dest = File(dir, "cap_%d_%02d.jpg".format(stamp, i + 1))
            val ok = try {
                src.copyTo(dest, overwrite = true)
                true
            } catch (t: Throwable) {
                false
            }
            if (ok) moved++
            src.delete()
        }
        saved = captured.isNotEmpty()
        if (moved == 0) {
            Toast.makeText(this, "Не удалось сохранить снимки", Toast.LENGTH_SHORT).show()
            return
        }
        val data = intent.apply {
            putExtra(RESULT_NAME, sanitizeName(personName))
            putExtra(RESULT_COUNT, moved)
        }
        setResult(RESULT_OK, data)
        finish()
    }

    private fun tmpDir(): File =
        File(getExternalFilesDir(null), "capture_tmp").apply { mkdirs() }

    private fun sanitizeName(raw: String): String =
        raw.replace('/', '_').replace('\\', '_').trim().ifEmpty { "unnamed" }.take(64)

    override fun onDestroy() {
        super.onDestroy()
        if (!saved) tmpDir().deleteRecursively()
    }

    companion object {
        const val EXTRA_NAME = "ru.local.scud.extra.NAME"
        const val RESULT_NAME = "ru.local.scud.result.NAME"
        const val RESULT_COUNT = "ru.local.scud.result.COUNT"
        private const val MIN_CAPTURES = 1
        private const val MAX_CAPTURES = 12
    }
}
