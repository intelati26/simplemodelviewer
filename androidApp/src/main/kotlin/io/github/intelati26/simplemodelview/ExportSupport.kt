package io.github.intelati26.simplemodelview

import simplemodelview.Core
import simplemodelview.Grid
import simplemodelview.View
import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import simplemodelview.SettingsBackup
import java.io.File
import kotlin.math.ceil
import kotlin.math.floor

/**
 * What an export reads of a page, taken once when it is asked for (the page's state, its view and visible part, the globe's size, the grid shown): a loop
 * follows this, not what the page is changed to meanwhile.
 */
class ExportCtx<S>(val st: S, val view: View?, val viewport: FloatArray, val globeW: Int, val globeH: Int, val grid: Grid? = null)

/** The box [radiusKm] around a saved place (the longitude half-width widens with the latitude), as the export area "Around <name>". */
internal fun sectorAround(place: simplemodelview.Place, radiusKm: Int): simplemodelview.Sector {
    val dLat = radiusKm / 111.0
    val dLon = radiusKm / (111.0 * kotlin.math.cos(Math.toRadians(place.lat.coerceIn(-80.0, 80.0))))
    return simplemodelview.Sector("Around ${place.name}", (place.lon - dLon).coerceAtLeast(-180.0), (place.lat - dLat).coerceAtLeast(-90.0), (place.lon + dLon).coerceAtMost(180.0), (place.lat + dLat).coerceAtMost(90.0))
}

/** The radii offered for the area around a saved place, in kilometers. */
internal val AROUND_RADII = listOf(50, 100, 200, 400)

/** The grid window an export covers: a meso sector, the part on screen ([viewport] of [base]), or the whole of [base]; drawn at the export's resolution. */
internal fun exportWindow(core: Core, area: ShareArea, grid: Grid, base: View, viewport: FloatArray, maxPerCell: Int = 6): View {
    val window = when (area) {
        is ShareArea.Meso -> area.sector.view(core, grid, 1)
        ShareArea.Screen -> {
            val (l, t, r, b) = viewport.toList()
            val col0 = (base.col0 + floor(l * base.cols).toInt()).coerceIn(0, grid.columns - 2)
            val row0 = (base.row0 + floor((1f - b) * base.rows).toInt()).coerceIn(0, grid.rows - 2)
            val col1 = (base.col0 + ceil(r * base.cols).toInt() - 1).coerceIn(col0 + 1, grid.columns - 1)
            val row1 = (base.row0 + ceil((1f - t) * base.rows).toInt() - 1).coerceIn(row0 + 1, grid.rows - 1)
            View("Screen area", col0, row0, col1 - col0 + 1, row1 - row0 + 1, 1, 1, grid)
        }
        else -> base.copy(scale = 1, step = 1)
    }
    return window.copy(scale = exportScale(window.cols, window.rows, maxPerCell), step = 1)
}

/** Whole pixels per cell for an export: about 1800 px wide, at most [maxPerCell] per cell, under about 8 million pixels. */
internal fun exportScale(cols: Int, rows: Int, maxPerCell: Int = 6): Int {
    var s = ceil(1800.0 / cols).toInt().coerceIn(1, maxPerCell)
    while (s > 1 && cols.toLong() * s * rows * s > 8_000_000L) s -= 1
    return s
}

/** Writes the picture as a PNG to [file] and returns the file. */
internal fun Bitmap.savePng(file: File): File = file.also { f -> f.outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) } }

/** The visible part of a picture as fractions (left, top, right, bottom), kept inside the picture. */
internal fun clampedViewport(left: Float, top: Float, right: Float, bottom: Float) =
    floatArrayOf(left.coerceIn(0f, 1f), top.coerceIn(0f, 1f), right.coerceIn(0f, 1f), bottom.coerceIn(0f, 1f))

/** Writes the settings backup as JSON to the file the user chose; false when it could not be written. */
internal suspend fun writeSettingsFile(resolver: ContentResolver, uri: Uri, backup: SettingsBackup): Boolean {
    val text = SettingsBackup.encode(backup)
    return withContext(Dispatchers.IO) { try { resolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } != null } catch (e: Exception) { false } }
}

/** Reads a settings backup the user chose (null when the file is not one). */
internal suspend fun readSettingsFile(resolver: ContentResolver, uri: Uri): SettingsBackup? {
    val text = withContext(Dispatchers.IO) { try { resolver.openInputStream(uri)?.use { it.readBytes().take(1_000_000).toByteArray().decodeToString() } } catch (e: Exception) { null } }
    return text?.let { SettingsBackup.decode(it) }
}

/** The folder an export is written to (emptied: only the latest export is kept there). */
internal fun exportDir(context: android.content.Context): File = File(context.cacheDir, "shared").apply { mkdirs(); listFiles()?.forEach { it.delete() } }

/** The folder a video is made in, apart from [exportDir]: a picture shared meanwhile empties that one. Videos are made one at a time, so it is emptied for each. */
internal fun videoDir(context: android.content.Context): File = File(context.cacheDir, "renders/making").apply { deleteRecursively(); mkdirs() }

/**
 * Saves an export into the phone's Photos / Gallery (Pictures or Movies, in a "simplemodelview" folder) with no share sheet and no permission (Android 10 and later; older ones return false,
 * and the caller shares instead). The name carries the date and time, so nothing is overwritten.
 */
internal fun saveToGallery(context: android.content.Context, file: File, mime: String): Boolean {
    if (android.os.Build.VERSION.SDK_INT < 29) return false
    return try {
        val video = mime.startsWith("video")
        val ext = if (video) "mp4" else if (mime == "image/jpeg") "jpg" else "png"
        val name = "simplemodelview-" + java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date()) + "." + ext
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, mime)
            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, (if (video) android.os.Environment.DIRECTORY_MOVIES else android.os.Environment.DIRECTORY_PICTURES) + "/simplemodelview")
            put(android.provider.MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = if (video) android.provider.MediaStore.Video.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else android.provider.MediaStore.Images.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val resolver = context.contentResolver
        val uri = resolver.insert(collection, values) ?: return false
        try {
            resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: throw java.io.IOException("no output")
            resolver.update(uri, android.content.ContentValues().apply { put(android.provider.MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) { resolver.delete(uri, null, null); return false }
        true
    } catch (e: Exception) { false }
}
