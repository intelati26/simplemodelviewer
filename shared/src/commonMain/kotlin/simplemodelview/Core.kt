package simplemodelview

/** A window of the grid: cells from (col0, row0) at the south-west, drawn `scale` pixels per cell. Row 0 is the south row. */
data class View(
    val name: String, val col0: Int, val row0: Int, val cols: Int, val rows: Int, val scale: Int, val step: Int = 1, val grid: Grid = Grid.REFS,
) {
    val pixelWidth get() = cols * scale / step
    val pixelHeight get() = rows * scale / step

    /** The same window with every [n]-th cell drawn (data saver: ~4x less memory for n = 2). Only whole-grid views are decimated. */
    fun decimated(n: Int) = if (n > 1 && scale == 1) copy(step = n) else this

    companion object {
        val CONUS = View("CONUS", 0, 0, GRID_COLUMNS, GRID_ROWS, 1)

        /** The whole of a grid. The coarse GREFS grid is drawn 8 pixels per cell (and smoothed) so it fills a screen. */
        fun whole(grid: Grid) = if (grid == Grid.REFS) CONUS else View("Whole grid", 0, 0, grid.columns, grid.rows, 8, 1, grid)
    }
}

/** How MRMS cells are combined when a window is decimated: the maximum of the valid cells, their mean, or the most common value (category codes). */
enum class Pool { Max, Mean, Mode }

/** A decoded MRMS window: [values] fill [grid] (row 0 = south, NaN where there is no value). */
class MrmsWindow(val grid: Grid, val values: FloatArray, val validTime: Long, val sourceCellDegrees: Double)

/** A decoded raster: [values] fill [grid] (row 0 = south, NaN where nothing is stored). */
class GridField(val grid: Grid, val values: FloatArray, val meta: GribMeta? = null, val decodedValues: Int = -1)

/** What a decoded GRIB message is: its parameter (category / number) and first fixed surface (type and value), to tell the messages of a cropped file apart. */
class GribMeta(val category: Int, val number: Int, val levelType: Int, val levelValue: Int)

/** The native core (C++: blosc decode, grids, MRMS GRIB2 decode, rasteriser). Implemented over JNI on Android and cinterop on iOS. */
interface Core {
    /** Blosc-decompresses to raw bytes; throws on a malformed buffer. */
    fun inflate(raw: ByteArray): ByteArray

    /** Raw or blosc chunk -> floats in C order. Throws on a malformed buffer or unsupported dtype. */
    fun decodeFloats(raw: ByteArray, dtype: String, compressed: Boolean, count: Int): FloatArray

    /**
     * Decodes a (gzip-compressed) MRMS GRIB2 file's part inside the box (west-negative degrees), every [step]-th cell in each direction
     * (cells combined by [pool]); stored values at or below [missingAtOrBelow] become NaN. With [despeckleAbove] (not NaN) a cell at or above it needs at least 5 of its
     * 8 neighbours (in the file's own cells, before pooling) at or above it too, else it is dropped: single cells and thin specks of noise go, tracks stay. Throws on a damaged / unsupported file.
     */
    fun decodeMrms(file: ByteArray, west: Double, south: Double, east: Double, north: Double, step: Int, pool: Pool, missingAtOrBelow: Double, despeckleAbove: Double = Double.NaN): MrmsWindow

    /**
     * Decodes a GeoTIFF raster (an NBM field: LZW or deflate tiles, integer or float samples, a Lambert conformal grid in the file's own georeferencing)
     * whole. The grid it lands on is registered by the core. Throws on a damaged / unsupported file.
     */
    fun decodeGeotiff(file: ByteArray): GridField = throw UnsupportedOperationException()

    /**
     * Decodes one GRIB2 message (an NBM field: Lambert conformal grid, simple or complex packing with spatial differencing) whole. The grid it lands on is
     * registered by the core. Throws on a damaged / unsupported message.
     */
    fun decodeGrib(message: ByteArray): GridField = throw UnsupportedOperationException()

    /**
     * Like [decodeGrib] for the first bytes of a message (cut off after its group tables): the whole groups that are there are decoded, in scan order (a GFS
     * field's top rows), the cells after them are NaN, and [GridField.decodedValues] says how many values there are. Throws when even the tables are cut.
     */
    fun decodeGribPrefix(message: ByteArray): GridField = throw UnsupportedOperationException()

    /** The longitude (east-positive, -180..180) of every cell of [grid], row 0 = south: for turning east / north wind components into the grid's own axes. */
    fun gridLongitudes(grid: Grid): FloatArray = throw UnsupportedOperationException()

    /**
     * A Lambert conformal grid (REFS's projection) covering a latitude / longitude box with square cells of [cellMeters]; the same definition gives the
     * same grid. MRMS windows are reprojected onto it ([reproject]) so the map is not stretched and every line / outline uses one projection.
     */
    fun planLambertBox(west: Double, south: Double, east: Double, north: Double, cellMeters: Double): Grid = throw UnsupportedOperationException()

    /** A window of a Lambert [base] grid (cells [colMin]..[colMax] x [rowMin]..[rowMax]) with cells of [cellMeters], in the same projection; null if [base] is not a Lambert grid. */
    fun planLambertCrop(base: Grid, colMin: Double, rowMin: Double, colMax: Double, rowMax: Double, cellMeters: Double): Grid? = throw UnsupportedOperationException()

    /** A regular latitude / longitude grid (row 0 = south), by the centers of its south-west cell and its cell sizes; the same definition gives the same grid. */
    fun defineLatLonGrid(columns: Int, rows: Int, southLat: Double, westLon: Double, dLat: Double, dLon: Double): Grid = throw UnsupportedOperationException()

    /** Resamples [values] of grid [from] onto grid [to] (nearest cell; NaN where [to] lies outside [from]). */
    fun reproject(values: FloatArray, from: Grid, to: Grid): FloatArray = throw UnsupportedOperationException()

    /** Fractional grid position (column from the west, row from the south) of a latitude / longitude. Returns [column, row]. */
    fun latLonToGrid(grid: Grid, lat: Double, lon: Double): DoubleArray

    /** Latitude / longitude of a fractional grid position. Returns [lat, lon]. */
    fun gridToLatLon(grid: Grid, column: Double, row: Double): DoubleArray

    /**
     * Renders the grid values into [argb] (view.pixelWidth x view.pixelHeight, north up, 0xAARRGGBB, transparent where nothing
     * is shown). [memberRgb] is the paintball color per member bit.
     */
    fun render(values: FloatArray, view: View, style: Style, memberRgb: IntArray, argb: IntArray)

    /**
     * Renders the data onto an orthographic globe ([width] x [height], sphere of [radius] pixels centered in the buffer, looking
     * down on [centerLat] / [centerLon]). Pixels outside the REFS grid stay 0; inside it with nothing to show they get
     * [domainArgb]. [stride] > 1 draws coarse blocks (a fast preview while dragging).
     */
    fun renderGlobe(
        grid: Grid, values: FloatArray, width: Int, height: Int, radius: Double, centerLat: Double, centerLon: Double, stride: Int,
        domainArgb: Int, style: Style, memberRgb: IntArray, argb: IntArray,
    )

    /**
     * A polar stereographic map of one hemisphere (see [Polar]) into [argb] (width x height): the pole at the center, the circle of [radius] pixels reaching to
     * [edgeLat], [centerLon] at the bottom (the top for the south pole). Where the core has none it says so, and the globe stays the only view.
     */
    fun renderPolar(
        grid: Grid, values: FloatArray, width: Int, height: Int, radius: Double, centerLon: Double, edgeLat: Double, north: Boolean, stride: Int,
        domainArgb: Int, style: Style, memberRgb: IntArray, argb: IntArray,
    ) { throw UnsupportedOperationException("this core has no polar map") }
}

/** A latitude / longitude box (west-negative longitudes). */
data class Sector(val name: String, val west: Double, val south: Double, val east: Double, val north: Double) {
    /** Whether this box lies inside [other] (a degree over its edge is let pass: the Pacific Northwest reaches a little out to sea), and is not all of it. */
    fun isWithin(other: Sector): Boolean = west >= other.west - 1 && south >= other.south - 1 && east <= other.east + 1 && north <= other.north + 1 &&
        !(west == other.west && south == other.south && east == other.east && north == other.north)

    /** The grid window around the box, drawn 4 x 4 pixels per 3 km REFS cell (16 per 42 km GREFS cell) and smoothed. The box bends on the Lambert grid, so walk its outline. */
    fun view(core: Core, grid: Grid = Grid.REFS, pixelsPerCell: Int = if (grid == Grid.REFS) 4 else 16): View {
        var minCol = 1e9; var maxCol = -1e9; var minRow = 1e9; var maxRow = -1e9
        for (i in 0..40) {
            val t = i / 40.0
            val lon = west + (east - west) * t
            val lat = south + (north - south) * t
            for ((la, lo) in listOf(south to lon, north to lon, lat to west, lat to east)) {
                val (c, r) = core.latLonToGrid(grid, la, lo)
                minCol = minOf(minCol, c); maxCol = maxOf(maxCol, c)
                minRow = minOf(minRow, r); maxRow = maxOf(maxRow, r)
            }
        }
        val col0 = kotlin.math.floor(minCol).toInt().coerceIn(0, grid.columns - 2)
        val row0 = kotlin.math.floor(minRow).toInt().coerceIn(0, grid.rows - 2)
        val col1 = kotlin.math.ceil(maxCol).toInt().coerceIn(col0 + 1, grid.columns - 1)
        val row1 = kotlin.math.ceil(maxRow).toInt().coerceIn(row0 + 1, grid.rows - 1)
        return View(name, col0, row0, col1 - col0 + 1, row1 - row0 + 1, pixelsPerCell.coerceIn(1, 32), 1, grid)
    }

    companion object {
        /** CONUS, then regions that are all the same ground size (10.5 degrees of longitude at the equator by 9.5 of latitude) and between them leave none of it out. */
        val all = listOf(
            Sector("CONUS", -125.0, 24.0, -66.5, 50.0),
            Sector("Midwest", -98.2, 33.5, -84.8, 43.0),
            Sector("North Central", -104.4, 40.1, -89.6, 49.6),
            Sector("Central", -103.9, 32.9, -90.7, 42.4),
            Sector("South Central", -103.8, 25.6, -91.6, 35.0),
            Sector("Northeast", -81.4, 39.0, -66.8, 48.5),
            Sector("Central East", -87.7, 32.1, -74.6, 41.6),
            Sector("Southeast", -91.9, 24.2, -79.8, 33.8),
            Sector("Southwest", -116.1, 29.0, -103.4, 38.5),
            Sector("Northwest", -119.1, 39.9, -104.3, 49.4),
            Sector("Great Lakes", -93.2, 39.2, -78.6, 48.8),
            Sector("Intermountain West", -117.6, 36.2, -103.6, 45.8),
            Sector("Pacific Northwest", -125.8, 40.2, -111.0, 49.8),
            Sector("California", -124.8, 31.6, -111.8, 41.1),
        )
    }
}
