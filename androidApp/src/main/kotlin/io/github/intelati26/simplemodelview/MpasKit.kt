package io.github.intelati26.simplemodelview

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.GZIPInputStream
import simplemodelview.TarIndexStore

/** The tar indexes of NSSL's MPAS runs, one small text file a tar (about 10 KB), under the app's files. Old ones are dropped: only the newest few runs are kept. */
class FileTarIndexStore(private val dir: File) : TarIndexStore {
    private fun file(key: String) = File(dir, key.filter { it.isLetterOrDigit() || it == '.' || it == '_' }.take(80))

    @Synchronized override fun read(key: String): String? = try { file(key).takeIf { it.isFile && it.length() < 200_000 }?.readText() } catch (_: IOException) { null }

    @Synchronized override fun write(key: String, text: String) {
        try {
            dir.mkdirs()
            file(key).writeText(text)
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(16)?.forEach { it.delete() }
        } catch (_: IOException) { }
    }
}

/** What a gzip stream holds as far as it goes: a cut-off stream (the first megabytes of an hour in a tar) gives the bytes before the cut, not an error. */
fun gunzipPrefix(bytes: ByteArray, limit: Int = 64 * 1024 * 1024): ByteArray {
    val out = ByteArrayOutputStream(bytes.size * 2)
    try {
        GZIPInputStream(ByteArrayInputStream(bytes), 64 * 1024).use { input ->
            val buf = ByteArray(64 * 1024)
            while (out.size() < limit) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n) }
        }
    } catch (_: IOException) { }          // (the cut: "Unexpected end of ZLIB input stream")
    return out.toByteArray()
}
