package dev.nuvibe.player.karaoke

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/**
 * The vocals model: Demucs v4 (htdemucs_6s, by Meta, MIT licence), exported
 * to ONNX by Lacquer and published on its site. Downloaded once (58 MB) into
 * the app's own storage; a newer export replaces it.
 */
class ModelStore(context: Context) {
    private val dir = File(context.filesDir, "karaoke-model").apply { mkdirs() }
    private val saved = File(dir, "model.json")

    /** A downloaded model and the shape it runs with. */
    data class Model(val file: File, val segment: Int, val sources: List<String>)

    /** The model on the device, if one was downloaded. */
    fun downloaded(): Model? = runCatching {
        val o = JSONObject(saved.readText())
        val file = File(dir, o.getString("file"))
        if (file.length() != o.getLong("bytes")) return null
        val sources = o.getJSONArray("sources").let { a -> List(a.length()) { a.getString(it) } }
        Model(file, o.getInt("segment"), sources)
    }.getOrNull()

    fun bytesOnDisk(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    fun delete() {
        dir.listFiles()?.forEach { it.delete() }
    }

    /** The model, downloading it first if it isn't here or a newer one is published. Reports bytes. */
    suspend fun ensure(onProgress: (Long, Long) -> Unit): Model = withContext(Dispatchers.IO) {
        val local = downloaded()
        val latest = try {
            latest()
        } catch (e: IOException) {
            // Offline: the model on the device still works.
            return@withContext local ?: throw IOException("Couldn't download the karaoke model. Check your connection.", e)
        }
        val file = latest.getString("file")
        if (local != null && local.file.name == file) return@withContext local
        download(file, latest.getLong("bytes"), onProgress)
        saved.writeText(latest.toString())
        dir.listFiles()?.filter { it.name != file && it != saved }?.forEach { it.delete() }
        downloaded() ?: throw IOException("The karaoke model didn't download completely.")
    }

    /** The published model for [MODE], as `{file, bytes, sources, segment}`. */
    private fun latest(): JSONObject {
        val conn = URL("$BASE/model.json").openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 15_000
        conn.useCaches = false
        try {
            if (conn.responseCode != 200) throw IOException("The model list answered ${conn.responseCode}")
            val manifest = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val model = manifest.getJSONObject("modes").getJSONObject(MODE).getJSONArray("models").getJSONObject(0)
            check(manifest.getInt("sampleRate") == SAMPLE_RATE) { "Unexpected model sample rate" }
            return JSONObject()
                .put("file", model.getString("file"))
                .put("bytes", model.getLong("bytes"))
                .put("sources", model.getJSONArray("sources"))
                .put("segment", manifest.getInt("segment"))
        } finally {
            conn.disconnect()
        }
    }

    private suspend fun download(file: String, bytes: Long, onProgress: (Long, Long) -> Unit) {
        val part = File(dir, "$file.part")
        val conn = URL("$BASE/$file").openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        try {
            if (conn.responseCode != 200) throw IOException("The model download answered ${conn.responseCode}")
            var done = 0L
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        onProgress(done, bytes)
                    }
                }
            }
            if (done != bytes) throw IOException("The model download stopped at $done of $bytes bytes.")
            if (!part.renameTo(File(dir, file))) throw IOException("Couldn't save the model.")
        } finally {
            conn.disconnect()
            part.delete()
        }
    }

    companion object {
        /** Lacquer's site, where `scripts/stems/export.py`'s models are published. */
        const val BASE = "https://vardirhq.github.io/lacquer/stems"
        /** htdemucs_6s: 58 MB, and on MUSDB18 test clips as clean as the 88 MB htdemucs. */
        const val MODE = "six"
        const val SAMPLE_RATE = 44_100
        const val APPROX_MB = 58
    }
}
