package simplemodelview

/** Where the blend forecasts ice for one hour: outlines (latitude, longitude pairs), even-odd, one list per kind; [run] and [valid] say which forecast. */
class IceArea(val run: Long, val valid: Long, val freezingRain: List<DoubleArray>, val sleet: List<DoubleArray>) {
    /** "freezing rain", "sleet", both, or null at a place outside every outline. */
    fun kindsAt(lat: Double, lon: Double): String? {
        fun inside(rings: List<DoubleArray>) = rings.count { pointInRing(lat, lon, it) } % 2 == 1
        return listOfNotNull("freezing rain".takeIf { inside(freezingRain) }, "sleet".takeIf { inside(sleet) }).joinToString(" and ").ifEmpty { null }
    }
}

/**
 * Ice for winter mode, which the radar's precipitation type does not have: the blend's chances of freezing rain and of sleet, outlined where one is at least
 * [TYPE_PERCENT] and the chance of precipitation at least [PRECIP_PERCENT] (the type chances alone could mark a dry cold day). A forecast, not an observation.
 */
object WinterIce {
    const val FREEZING_RAIN = "prbfzrain"
    const val SLEET = "prbsleet"
    const val PRECIP = "pop01"
    const val TYPE_PERCENT = 30.0
    const val PRECIP_PERCENT = 20.0

    const val FREEZING_RAIN_COLOR = 0xff3fa4
    const val SLEET_COLOR = 0xa855f7

    // what the outlines are traced on: the radar's area at about 10 km
    private const val SOUTH = 20.0
    private const val WEST = -130.0
    private const val CELL = 0.1
    private const val COLUMNS = 701
    private const val ROWS = 351

    fun grid(core: Core): Grid = core.defineLatLonGrid(COLUMNS, ROWS, SOUTH, WEST, CELL, CELL)

    /** [type] where precipitation is likely enough, else 0; the border is 0 so that every outline closes. All three on [grid]. */
    fun mask(type: FloatArray, precip: FloatArray, columns: Int = COLUMNS): FloatArray {
        val rows = type.size / columns
        return FloatArray(type.size) { i ->
            val c = i % columns; val r = i / columns
            if (c == 0 || r == 0 || c == columns - 1 || r == rows - 1 || type[i].isNaN() || !(precip[i] >= PRECIP_PERCENT)) 0f else type[i]
        }
    }

    /** The outlines of [mask] at [TYPE_PERCENT], as latitude / longitude rings. */
    fun rings(masked: FloatArray, grid: Grid): List<DoubleArray> {
        val view = View("ice", 0, 0, grid.columns, grid.rows, 1, 1, grid)
        val style = Style(Kind.Banded, emptyList())
        val spec = ContourSpec(10.0, smoothing = 0)
        return Contours.lines(masked, grid, view, style, spec, smoothing = 0, levelsOverride = listOf(TYPE_PERCENT)).filter { it.closed }.map { line ->
            val p = line.points
            DoubleArray(p.size) { k ->
                if (k % 2 == 0) SOUTH + (grid.rows - 0.5 - p[k + 1]) * CELL else WEST + (p[k - 1] - 0.5) * CELL
            }
        }
    }

    /**
     * The forecast for the hour nearest [at]: from the newest run that began at least an hour before it and has the three fields there.
     * Null when no run of the last two days covers it. Throws when the server cannot be read.
     */
    suspend fun load(repo: NbmRepository, core: Core, at: Long, now: Long): IceArea? {
        val hour = (at + 1800) / 3600 * 3600
        val grid = grid(core)
        for (cycle in repo.listCycles(now).filter { it.epoch <= hour - 3600 }.take(3)) {
            val files = listOf(FREEZING_RAIN, SLEET, PRECIP).map { id -> repo.listFrames(id, cycle).firstOrNull { it.valid == hour } }
            if (files.any { it == null }) continue
            suspend fun field(i: Int): FloatArray = repo.loadFrame(files[i]!!).let { core.reproject(it.values, it.grid, grid) }
            val precip = field(2)
            return IceArea(cycle.epoch, hour, rings(mask(field(0), precip), grid), rings(mask(field(1), precip), grid))
        }
        return null
    }
}
