package ru.local.scud.repo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import androidx.exifinterface.media.ExifInterface
import ru.local.scud.embed.FaceEmbedder
import ru.local.scud.face.Aligner
import ru.local.scud.face.Detector
import java.io.File
import java.io.FileOutputStream

/** One reference image file belonging to a person. */
data class PersonFile(val name: String, val file: File) {
    val path: String get() = file.absolutePath
}

/** Progress hook for indexing/import loops. */
fun interface IndexProgress {
    fun onStep(done: Int, total: Int, label: String)
}

/**
 * Reference face database on disk:
 * externalFilesDir/faces/[PersonName]/ jpg and png files,
 * plus incremental indexing into [EmbeddingCache].
 */
class FaceRepository(
    context: Context,
    private val detector: Detector,
    private val aligner: Aligner,
    private val embedder: FaceEmbedder,
) {

    private val appContext = context.applicationContext
    val rootDir: File = File(appContext.getExternalFilesDir(null), "faces").apply { mkdirs() }

    /** Scan the folder tree: each top-level subfolder is one person. */
    fun scanFiles(): List<PersonFile> {
        val dirs = rootDir.listFiles { f -> f.isDirectory } ?: return emptyList()
        return dirs.flatMap { dir ->
            (dir.listFiles { f -> f.isFile && isImage(f.name) } ?: emptyArray())
                .map { PersonFile(dir.name, it) }
        }
    }

    /**
     * Rebuild the embedding cache incrementally: only new or changed
     * (mtime/size) images are detected + embedded.
     * Returns number of re-embedded images.
     */
    fun reindex(progress: IndexProgress? = null): Int {
        val files = scanFiles()
        val cache = EmbeddingCache(appContext)
        cache.pruneMissing(files.mapTo(mutableSetOf()) { it.path })

        val cached = cache.all().associateBy { it.path }
        var done = 0
        var reembedded = 0
        for (pf in files) {
            val mtime = pf.file.lastModified()
            val size = pf.file.length()
            val existing = cached[pf.path]
            if (existing != null && existing.mtime == mtime && existing.size == size) {
                done++
                progress?.onStep(done, files.size, pf.name)
                continue
            }
            val embedding = embedImage(pf.file)
            if (embedding != null) {
                cache.upsert(pf.path, pf.name, mtime, size, embedding)
                reembedded++
            } else {
                Log.w(TAG, "No usable face in ${pf.file}")
                cache.upsert(pf.path, pf.name, mtime, size, FloatArray(0))
            }
            done++
            progress?.onStep(done, files.size, pf.name)
        }
        cache.close()
        return reembedded
    }

    /** Detect + align + embed one reference photo; null if it has no usable face. */
    private fun embedImage(file: File): FloatArray? {
        val bitmap = decodeDownsampled(file, MAX_REF_DIM) ?: return null
        val face = detector.detectBest(bitmap) ?: return null
        val landmarks = Detector.landmarksOf(face) ?: return null
        val aligned = aligner.align(bitmap, landmarks, 0, bitmap.width, bitmap.height) ?: return null
        return embedder.embed(aligned)
    }

    /**
     * Import a SAF tree (ACTION_OPEN_DOCUMENT_TREE) into the database folder.
     * Top-level subfolders become person folders; images are copied recursively.
     * Returns number of copied images.
     */
    fun importTree(treeUri: Uri, progress: IndexProgress? = null): Int {
        val tree = DocumentFile.fromTreeUri(appContext, treeUri) ?: return 0
        val personDirs = tree.listFiles().filter { it.isDirectory }
        var copied = 0
        var total = 0
        val plans = personDirs.map { dir ->
            val imgs = collectImages(dir)
            total += imgs.size
            dir to imgs
        }
        var step = 0
        for ((dir, imgs) in plans) {
            val name = sanitizeName(dir.name ?: continue)
            for ((relPath, doc) in imgs) {
                val dest = File(rootDir, "$name/$relPath")
                dest.parentFile?.mkdirs()
                if (copyDoc(doc.uri, dest)) copied++
                step++
                progress?.onStep(step, total, name)
            }
        }
        return copied
    }

    private fun collectImages(dir: DocumentFile, prefix: String = ""): List<Pair<String, DocumentFile>> {
        val out = ArrayList<Pair<String, DocumentFile>>()
        for (child in dir.listFiles()) {
            val name = child.name ?: continue
            when {
                child.isDirectory -> out.addAll(collectImages(child, "$prefix$name/"))
                isImage(name) -> out.add(prefix + name to child)
            }
        }
        return out
    }

    private fun copyDoc(uri: Uri, dest: File): Boolean = try {
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dest).use { output -> input.copyTo(output) }
        } != null
    } catch (t: Throwable) {
        Log.w(TAG, "Copy failed for $uri", t)
        false
    }

    private fun decodeDownsampled(file: File, maxDim: Int): android.graphics.Bitmap? {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2
        val opts = android.graphics.BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        val decoded = android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        return applyExifRotation(decoded, file)
    }

    /** Camera JPEGs keep pixels unrotated and rely on the EXIF tag; make pixels upright. */
    private fun applyExifRotation(bitmap: Bitmap, file: File): Bitmap {
        val orientation = try {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
            )
        } catch (t: Throwable) {
            0
        }
        val deg = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (deg == 0f) return bitmap
        val rotated = Bitmap.createBitmap(
            bitmap, 0, 0, bitmap.width, bitmap.height,
            Matrix().apply { postRotate(deg) }, true,
        )
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    private fun sanitizeName(raw: String): String =
        raw.replace('/', '_').replace('\\', '_').trim().ifEmpty { "unnamed" }.take(64)

    private fun isImage(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in IMAGE_EXTS

    fun stats(): Pair<Int, Int> { // persons, images
        val files = scanFiles()
        return files.map { it.name }.distinct().size to files.size
    }

    companion object {
        private const val TAG = "FaceRepository"
        private const val MAX_REF_DIM = 1280
        private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "bmp")
    }
}
