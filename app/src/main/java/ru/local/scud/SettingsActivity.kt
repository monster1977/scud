package ru.local.scud

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import ru.local.scud.databinding.ActivitySettingsBinding
import ru.local.scud.repo.FaceRepository
import ru.local.scud.repo.IndexProgress
import ru.local.scud.voice.availableTtsEngines
import ru.local.scud.voice.probeEngineVoices
import java.util.concurrent.Executors

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private val prefs by lazy { Prefs(this) }
    private val workExecutor = Executors.newSingleThreadExecutor()

    /** Voices the currently selected engine offers ("" = let the engine choose). */
    private var voiceNames: List<String> = listOf("")
    private lateinit var voiceAdapter: ArrayAdapter<String>

    /** Set by a real tap on a spinner; layout-only selection changes must not save anything. */
    private var engineTouched = false
    private var voiceTouched = false

    /** Short-lived announcer used to let the user hear a voice chosen in Settings. */
    private var testVoice: ru.local.scud.voice.VoiceAnnouncer? = null

    /** Short-lived pusher used by the «Отправить проверку» button. */
    private var testPush: ru.local.scud.notify.HtmlPush? = null

    /** Last known DB size, reused by the push test message (read on the main thread). */
    private var dbStats: Pair<Int, Int> = 0 to 0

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
        setupVoiceEngineSpinner()
        setupPush()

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

    private fun setupVoiceEngineSpinner() {
        val engines = availableTtsEngines(this)
        val labels = mutableListOf(getString(R.string.voice_engine_default))
        val packages = mutableListOf("")
        for (engine in engines) {
            labels += "${engine.label} (${engine.packageName})"
            packages += engine.packageName
        }

        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.voiceEngineSpinner.adapter = adapter

        var savedIndex = packages.indexOf(prefs.voiceEnginePackage).coerceAtLeast(0)
        binding.voiceEngineSpinner.setSelection(savedIndex, false)

        // A spinner reports onItemSelected during layout passes too, which used to overwrite the
        // saved engine with whatever item happened to be laid out. Only a real tap may change it.
        binding.voiceEngineSpinner.setOnTouchListener { _: View, event: MotionEvent ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) engineTouched = true
            false
        }

        binding.voiceEngineSpinner.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    val pkg = packages[position]
                    if (!engineTouched) {
                        if (position != savedIndex) binding.voiceEngineSpinner.setSelection(savedIndex, false)
                        return
                    }
                    engineTouched = false
                    if (pkg == prefs.voiceEnginePackage) {
                        savedIndex = position
                        return
                    }
                    savedIndex = position
                    prefs.voiceEnginePackage = pkg
                    Toast.makeText(
                        this@SettingsActivity,
                        getString(R.string.voice_engine_saved_fmt, labels[position]),
                        Toast.LENGTH_SHORT,
                    ).show()
                    loadVoicesFor(pkg)
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }

        if (engines.isEmpty()) binding.voiceEngineLabel.text = getString(R.string.voice_engine_none)
        setupVoiceNameSpinner()
        loadVoicesFor(prefs.voiceEnginePackage)
    }

    private fun setupVoiceNameSpinner() {
        binding.voiceHint.text = getString(R.string.voice_hint)
        voiceAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, mutableListOf<String>())
        voiceAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.voiceNameSpinner.adapter = voiceAdapter

        binding.voiceNameSpinner.setOnTouchListener { _: View, event: MotionEvent ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) voiceTouched = true
            false
        }

        binding.voiceNameSpinner.onItemSelectedListener =
            object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    if (position >= voiceNames.size) return
                    val name = voiceNames[position]
                    if (!voiceTouched) {
                        restoreVoiceSelection()
                        return
                    }
                    voiceTouched = false
                    if (name == prefs.voiceName) return
                    prefs.voiceName = name
                    speakTestWithChosenVoice()
                }

                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
    }

    /** Puts the spinner back on the saved voice after a callback that was not caused by the user. */
    private fun restoreVoiceSelection() {
        val saved = voiceNames.indexOf(prefs.voiceName).let { if (it >= 0) it else 0 }
        if (binding.voiceNameSpinner.selectedItemPosition != saved) binding.voiceNameSpinner.setSelection(saved, false)
    }

    private fun renderVoiceSpinner(labels: List<String>, names: List<String>) {
        voiceNames = names
        voiceAdapter.setNotifyOnChange(false)
        voiceAdapter.clear()
        voiceAdapter.addAll(labels)
        voiceAdapter.notifyDataSetChanged()
        val saved = names.indexOf(prefs.voiceName).let { if (it >= 0) it else 0 }
        binding.voiceNameSpinner.setSelection(saved, false)
    }

    /** Fills the voice spinner with what this engine really offers (async engine binding). */
    private fun loadVoicesFor(enginePackage: String) {
        renderVoiceSpinner(listOf(getString(R.string.voice_name_loading)), listOf(""))
        binding.voiceNameLabel.text = getString(R.string.voice_name_label)
        binding.voiceHint.text = getString(R.string.voice_hint)

        probeEngineVoices(
            this,
            enginePackage.ifEmpty { null },
            onVoices = { voices ->
                runOnUiThread {
                    val labels = mutableListOf(getString(R.string.voice_name_best))
                    for (voice in voices) {
                        labels += if (voice.offline) {
                            getString(R.string.voice_name_fmt, voice.name)
                        } else {
                            getString(R.string.voice_name_network_fmt, voice.name)
                        }
                    }
                    renderVoiceSpinner(labels, listOf("") + voices.map { it.name })
                    val chosen = labels[binding.voiceNameSpinner.selectedItemPosition]
                    binding.voiceHint.text = if (voices.isEmpty()) {
                        getString(R.string.voice_name_none_fmt, enginePackage.ifEmpty { "системный движок" })
                    } else {
                        getString(R.string.voice_available_fmt, voices.size, chosen)
                    }
                }
            },
            onError = { message ->
                runOnUiThread {
                    renderVoiceSpinner(listOf(getString(R.string.voice_name_best)), listOf(""))
                    binding.voiceNameLabel.text = getString(R.string.voice_name_none_fmt, message)
                }
            },
        )
    }

    /** Binds a temporary announcer and reads the test phrase with the chosen engine+voice. */
    private fun speakTestWithChosenVoice() {
        testVoice?.shutdownDelayed(0)
        binding.voiceHint.text = getString(R.string.voice_hint)

        // Holder breaks the "engine refers to itself" cycle: the callbacks resolve it at call time.
        var bound: ru.local.scud.voice.VoiceAnnouncer? = null
        val announcer = ru.local.scud.voice.VoiceAnnouncer(
            this,
            prefs.voiceEnginePackage.ifEmpty { null },
            prefs.voiceName.ifEmpty { null },
            onProblem = { problem ->
                val current = bound ?: return@VoiceAnnouncer
                runOnUiThread {
                    if (testVoice === current) {
                        binding.voiceHint.text = problem
                        current.shutdownDelayed(0)
                    }
                }
            },
            onVoiceApplied = { applied ->
                val current = bound ?: return@VoiceAnnouncer
                runOnUiThread {
                    if (testVoice === current) {
                        binding.voiceHint.text = getString(R.string.voice_active_fmt, applied)
                        current.shutdownDelayed(SAMPLE_ENGINE_MS)
                    }
                }
            },
        )
        bound = announcer
        testVoice = announcer
        announcer.sayNow(getString(R.string.voice_test_phrase))
    }

    private fun setupPush() {
        binding.pushEnabledCheck.isChecked = prefs.pushEnabled
        binding.pushUrlInput.setText(prefs.pushUrl)
        binding.pushHint.text = pushStatusText()

        binding.pushEnabledCheck.setOnCheckedChangeListener { _, checked ->
            prefs.pushEnabled = checked
            binding.pushHint.text = pushStatusText()
        }

        // Leaving the field stores what was typed, so a typed address is not lost on Back.
        binding.pushUrlInput.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) savePushUrl(announce = false)
        }
        binding.pushSaveButton.setOnClickListener { savePushUrl(announce = true) }
        binding.pushTestButton.setOnClickListener {
            if (savePushUrl(announce = false)) sendPushTest()
        }
    }

    /** @return true when the typed address is usable and stored. */
    private fun savePushUrl(announce: Boolean): Boolean {
        val raw = binding.pushUrlInput.text.toString()
        ru.local.scud.notify.Webhook.problem(raw)?.let { problem ->
            if (announce || raw.isNotBlank()) {
                binding.pushHint.text = getString(R.string.push_url_invalid_fmt, problem)
            }
            return false
        }
        val url = ru.local.scud.notify.Webhook.normalize(raw)
        if (url == prefs.pushUrl) {
            if (announce) binding.pushHint.text = getString(R.string.push_on_fmt, url)
            return true
        }
        prefs.pushUrl = url
        if (binding.pushUrlInput.text.toString() != url) binding.pushUrlInput.setText(url)
        if (announce) binding.pushHint.text = getString(R.string.push_saved_fmt, url)
        return true
    }

    private fun pushStatusText(): String {
        val url = ru.local.scud.notify.Webhook.normalize(prefs.pushUrl)
        return when {
            url.isEmpty() && !prefs.pushEnabled ->
                getString(R.string.push_off_fmt, getString(R.string.push_not_set))
            url.isEmpty() -> getString(R.string.push_not_set)
            !prefs.pushEnabled -> getString(R.string.push_off_fmt, url)
            else -> getString(R.string.push_on_fmt, url) + " · " + getString(
                R.string.push_counters_fmt,
                testPush?.sentCount ?: 0,
                testPush?.errorCount ?: 0,
            )
        }
    }

    /** Posts one test message so the user can see the webhook works before a real visit. */
    private fun sendPushTest() {
        val url = ru.local.scud.notify.Webhook.normalize(prefs.pushUrl)
        ru.local.scud.notify.Webhook.problem(url)?.let { problem ->
            binding.pushHint.text = getString(R.string.push_url_invalid_fmt, problem)
            return
        }

        testPush?.shutdown()

        // Holder breaks the "pusher refers to itself" cycle: callbacks resolve it at call time.
        var created: ru.local.scud.notify.HtmlPush? = null
        val pusher = ru.local.scud.notify.HtmlPush(
            url,
            getString(R.string.app_name),
            Version.NAME,
            onProblem = { problem ->
                val self = created
                runOnUiThread {
                    if (self != null && testPush === self) {
                        binding.pushHint.text = getString(R.string.push_problem_fmt, problem)
                    }
                }
            },
            onSent = { _, code ->
                val self = created
                runOnUiThread {
                    if (self != null && testPush === self) {
                        binding.pushHint.text = getString(R.string.push_sent_fmt, code, url) +
                            " · " + getString(
                                R.string.push_counters_fmt, self.sentCount, self.errorCount,
                            )
                    }
                }
            },
        )
        created = pusher
        testPush = pusher
        binding.pushHint.text = "отправляю проверку на $url…"
        pusher.sendTest(testVisitInfo())
    }

    private fun testVisitInfo() = ru.local.scud.notify.VisitInfo(
        name = getString(R.string.push_test_name),
        percent = 100,
        similarity = 1f,
        dbPersons = dbStats.first,
        dbImages = dbStats.second,
    )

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
        dbStats = persons to images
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
        testVoice?.shutdownDelayed(0)
        testPush?.shutdown()
        workExecutor.shutdown()
    }

    private companion object {
        /** How long the test-voice engine stays bound so the phrase can finish. */
        const val SAMPLE_ENGINE_MS = 12_000L
    }
}
