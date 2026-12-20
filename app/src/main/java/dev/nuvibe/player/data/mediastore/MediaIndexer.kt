package dev.nuvibe.player.data.mediastore

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume

/**
 * Asks the system media scanner to index audio files it hasn't picked up yet.
 *
 * Reading [MediaStore] only shows files the system has already indexed. Songs
 * saved by some download apps, copied over USB, or written just now may not be
 * in it yet, so a rescan that only re-reads MediaStore would never find them.
 */
internal class MediaIndexer(private val context: Context) {

    /**
     * Indexes the usual music folders and every folder the library already
     * plays from ([knownFolders]). Returns once the scanner has finished or
     * [TIMEOUT_MS] has passed, whichever comes first.
     */
    suspend fun indexNewFiles(knownFolders: Collection<String>) = withContext(Dispatchers.IO) {
        val roots = scanRoots(knownFolders)
        if (roots.isEmpty()) return@withContext
        val paths = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // The scanner from Android 10 on walks a directory tree by itself.
            roots.map { it.path }
        } else {
            // The older scanner only takes single files: find the ones it lacks.
            val indexed = indexedPaths()
            roots.asSequence()
                .flatMap { it.walkTopDown().onEnter { dir -> !dir.isHidden } }
                .filter { it.isFile && it.extension.lowercase() in AUDIO_EXTENSIONS && it.path !in indexed }
                .map { it.path }
                .toList()
        }
        if (paths.isEmpty()) return@withContext
        withTimeoutOrNull(TIMEOUT_MS) { scan(paths) }
    }

    /** Existing roots to scan, without any that sit inside another root. */
    private fun scanRoots(knownFolders: Collection<String>): List<File> {
        @Suppress("DEPRECATION")
        val standard = listOf(
            Environment.DIRECTORY_MUSIC,
            Environment.DIRECTORY_DOWNLOADS,
            Environment.DIRECTORY_DOCUMENTS,
        ).map { Environment.getExternalStoragePublicDirectory(it) }
        val candidates = (standard + knownFolders.filter { it.isNotBlank() }.map(::File))
            .filter { it.isDirectory }
            .map { it.absoluteFile }
            .distinct()
            .sortedBy { it.path.length }
        val roots = ArrayList<File>()
        for (dir in candidates) {
            if (roots.none { dir.path.startsWith(it.path + File.separator) }) roots += dir
        }
        return roots
    }

    private fun indexedPaths(): Set<String> {
        val out = HashSet<String>()
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Audio.Media.DATA),
            null, null, null,
        )?.use { c ->
            val col = c.getColumnIndexOrThrow(MediaStore.Audio.Media.DATA)
            while (c.moveToNext()) c.getString(col)?.let(out::add)
        }
        return out
    }

    /** Hands [paths] to the scanner and resumes once it has reported on each. */
    private suspend fun scan(paths: List<String>) = suspendCancellableCoroutine<Unit> { cont ->
        val remaining = AtomicInteger(paths.size)
        MediaScannerConnection.scanFile(context, paths.toTypedArray(), null) { _, _ ->
            if (remaining.decrementAndGet() == 0 && cont.isActive) cont.resume(Unit)
        }
    }

    private companion object {
        const val TIMEOUT_MS = 60_000L
        val AUDIO_EXTENSIONS = setOf(
            "mp3", "m4a", "aac", "flac", "ogg", "oga", "opus", "wav", "wma", "mka", "amr", "3gp",
        )
    }
}
