package ru.local.scud

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.widget.EditText
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import ru.local.scud.databinding.ActivityPersonListBinding
import ru.local.scud.databinding.RowPersonItemBinding
import ru.local.scud.repo.FaceRepository
import java.io.File
import java.util.concurrent.Executors

/** Settings sub-screen: list of persons in the face DB with add/rename/delete. */
class PersonListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityPersonListBinding
    private val workExecutor = Executors.newSingleThreadExecutor()

    private val repository: FaceRepository by lazy {
        val app = application as ScudApp
        FaceRepository(
            this,
            ru.local.scud.face.Detector(),
            ru.local.scud.face.Aligner(),
            app.faceEmbedder,
        )
    }

    private val captureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) return@registerForActivityResult
            val name = result.data?.getStringExtra(CaptureActivity.RESULT_NAME) ?: return@registerForActivityResult
            val count = result.data?.getIntExtra(CaptureActivity.RESULT_COUNT, 0) ?: 0
            runWork { repo ->
                repo.reindex(null)
                runOnUiThread {
                    binding.progressText.text = getString(R.string.capture_saved_fmt, name, count)
                    Toast.makeText(this, getString(R.string.capture_saved_fmt, name, count), Toast.LENGTH_SHORT).show()
                }
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityPersonListBinding.inflate(layoutInflater)
        setContentView(binding.root)
        title = getString(R.string.edit_db_btn).removeSuffix("…")

        binding.addPersonButton.setOnClickListener { showAddPersonDialog() }
        renderList()
    }

    private fun personCounts(): List<Pair<String, Int>> =
        repository.scanFiles()
            .groupBy { it.name }
            .entries
            .sortedBy { it.key.lowercase() }
            .map { it.key to it.value.size }

    private fun renderList() {
        binding.personList.removeAllViews()
        val people = personCounts()
        if (people.isEmpty()) {
            binding.progressText.text = getString(R.string.db_empty)
            return
        }
        for ((name, count) in people) {
            val row = RowPersonItemBinding.inflate(LayoutInflater.from(this), binding.personList, false)
            row.personName.text = name
            row.personCount.text = getString(R.string.person_count_fmt, count)
            row.renameButton.setOnClickListener { showRenameDialog(name) }
            row.deleteButton.setOnClickListener { showDeleteDialog(name, count) }
            binding.personList.addView(row.root)
        }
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

    private fun showRenameDialog(oldName: String) {
        val input = EditText(this).apply {
            setText(oldName)
            setSelection(text.length)
            hint = getString(R.string.add_person_hint)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.rename_person_title))
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isEmpty()) {
                    Toast.makeText(this, getString(R.string.name_empty), Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (newName == oldName) return@setPositiveButton
                if (File(repository.rootDir, newName).exists()) {
                    Toast.makeText(this, getString(R.string.person_exists_fmt, newName), Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                runWork { repo ->
                    val oldDir = File(repo.rootDir, oldName)
                    if (!oldDir.renameTo(File(repo.rootDir, newName))) {
                        runOnUiThread { binding.progressText.text = "Переименование не удалось" }
                        return@runWork
                    }
                    repo.reindex(null) // drops old paths, re-embeds renamed folder
                    runOnUiThread {
                        binding.progressText.text = getString(R.string.person_renamed_fmt, oldName, newName)
                        Toast.makeText(this, getString(R.string.person_renamed_fmt, oldName, newName), Toast.LENGTH_SHORT).show()
                        renderList()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showDeleteDialog(name: String, count: Int) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.delete_person_title, name))
            .setMessage(getString(R.string.delete_person_msg, count))
            .setPositiveButton(R.string.delete_btn) { _, _ ->
                runWork { repo ->
                    File(repo.rootDir, name).deleteRecursively()
                    repo.reindex(null) // prunes deleted paths from the embedding cache
                    runOnUiThread {
                        binding.progressText.text = getString(R.string.person_deleted_fmt, name)
                        Toast.makeText(this, getString(R.string.person_deleted_fmt, name), Toast.LENGTH_SHORT).show()
                        renderList()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun runWork(block: (FaceRepository) -> Unit) {
        binding.progressText.text = "Обновление…"
        val repo = repository
        workExecutor.execute {
            try {
                block(repo)
            } catch (t: Throwable) {
                android.util.Log.w("PersonListActivity", "work failed", t)
                runOnUiThread { binding.progressText.text = "Ошибка: ${t.message}" }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        workExecutor.shutdown()
    }
}
