package ru.local.scud

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import ru.local.scud.databinding.ActivitySettingsBinding
import ru.local.scud.repo.FaceRepository
import ru.local.scud.repo.IndexProgress
import java.util.concurrent.Executors

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private val prefs by lazy { Prefs(this) }
    private val workExecutor = Executors.newSingleThreadExecutor()

    private val treeLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            if (uri != null) importAndReindex(uri)
        }

    private val captureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) return@registerForActivityResult
            val name = result.data?.getStringExtra(CaptureActivity.RESULT_NAME) ?: return@registerForActivityResult
            val count = result.data?.getIntExtra(CaptureActivity.RESULT_COUNT, 0) ?: 0
            runWork { repo ->
                repo.reindex(progress { done, total, label ->
                    runOnUiThread { binding.progressText.text = "Индексация $done/$total · $label" }
                })
                runOnUiThread {
                    binding.progressText.text = getString(R.string.capture_saved_fmt, name, count)
                    Toast.makeText(this, getString(R.string.capture_saved_fmt, name, count), Toast.LENGTH_SHORT).show()
                }
            }
        }

    private val repository: FaceRepository by lazy {
        val app = application as ScudApp
        FaceRepository(this, ru.local.scud.face.Detector(), ru.local.scud.face.Aligner(), app.faceEmbedder)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        prefs.thresholdPct // touch to materialize lazy prefs
        prefs.calCoef

        binding.versionText.text = getString(R.string.app_version_fmt, Version.NAME, Version.CODE)

        binding.thresholdSeekBar.max = 60 // 30..90 percent
        binding.thresholdSeekBar.progress = prefs.thresholdPct - 30
        updateThresholdLabel()
        binding.thresholdSeekBar.setOnSeekBarChangeListener(seekListener {
            prefs.thresholdPct = 30 + it
            updateThresholdLabel()
        })

        binding.calSeekBar.max = 15 // 0.5..1.5 coefficient
        binding.calSeekBar.progress = ((prefs.calCoef - 0.5f) * 10).toInt()
        updateCalLabel()
        binding.calSeekBar.setOnSeekBarChangeListener(seekListener {
            prefs.calCoef = 0.5f + it / 10f
            updateCalLabel()
        })

        binding.addPersonButton.setOnClickListener { showAddPersonDialog() }
        binding.editDbButton.setOnClickListener {
            startActivity(Intent(this, PersonListActivity::class.java))
        }
        binding.importButton.setOnClickListener {
            treeLauncher.launch(null)
        }
        binding.reindexButton.setOnClickListener {
            runWork { repo ->
                repo.reindex(progress { done, total, label ->
                    runOnUiThread { binding.progressText.text = "Индексация $done/$total · $label" }
                })
                runOnUiThread { binding.progressText.text = "Индексация завершена" }
            }
        }

        updateDbInfo()
    }

    private fun showAddPersonDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.add_person_hint)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.add_person_title))
            .setView(input)
            .setPositiveButton(android.R.string.ok) { dialog, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(this, getString(R.string.name_empty), Toast.LENGTH_SHORT).show()
                } else {
                    dialog.dismiss()
                    captureLauncher.launch(
                        Intent(this, CaptureActivity::class.java)
                            .putExtra(CaptureActivity.EXTRA_NAME, name),
                    )
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun importAndReindex(uri: Uri) {
        runWork { repo ->
            val copied = repo.importTree(uri) { done, total, label ->
                runOnUiThread { binding.progressText.text = "Импорт $done/$total · $label" }
            }
            repo.reindex { done, total, label ->
                runOnUiThread { binding.progressText.text = "Индексация $done/$total · $label" }
            }
            runOnUiThread {
                binding.progressText.text = "Импортировано изображений: $copied"
                Toast.makeText(this, "Импортировано: $copied", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun runWork(block: (FaceRepository) -> Unit) {
        binding.progressText.text = "Работа…"
        val repo = repository
        workExecutor.execute {
            try {
                block(repo)
            } catch (t: Throwable) {
                android.util.Log.w("SettingsActivity", "work failed", t)
                runOnUiThread { binding.progressText.text = "Ошибка: ${t.message}" }
            } finally {
                runOnUiThread { updateDbInfo() }
            }
        }
    }

    private fun updateDbInfo() {
        val (persons, images) = repository.stats()
        binding.dbInfo.text =
            getString(R.string.db_path, repository.rootDir.absolutePath) +
                "\nЛюдей: $persons · Фотографий: $images"
    }

    private fun updateThresholdLabel() {
        binding.thresholdLabel.text =
            "${getString(R.string.threshold_label)}: ${prefs.thresholdPct}%"
    }

    private fun updateCalLabel() {
        binding.calLabel.text =
            "${getString(R.string.cal_label)}: %.1f".format(prefs.calCoef)
    }

    private fun seekListener(onChange: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) =
            onChange(progress)

        override fun onStartTrackingTouch(seekBar: SeekBar?) {}
        override fun onStopTrackingTouch(seekBar: SeekBar?) {}
    }

    private fun progress(fn: (Int, Int, String) -> Unit) =
        IndexProgress { done, total, label -> fn(done, total, label) }

    override fun onDestroy() {
        super.onDestroy()
        workExecutor.shutdown()
    }
}
