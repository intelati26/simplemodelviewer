package simplemodelview

/** How a field is drawn; ordinals match the core's SPC_BLENDED / SPC_BANDED / SPC_PAINTBALL / SPC_CATEGORICAL. */
enum class Kind { Blended, Banded, Paintball, Categorical }

/** Colors, units and the stored-to-shown conversion (shown = stored * factor + offset). */
data class Style(
    val kind: Kind = Kind.Blended,
    val stops: List<Stop> = emptyList(),
    val factor: Double = 1.0,
    val offset: Double = 0.0,
    val hideBelow: Double = -1e30,
    val units: String = "",
    val digits: Int = 1,
    /** Categorical fields: the name of each stop's code (parallel to [stops]). */
    val labels: List<String> = emptyList(),
    /** Banded tables of the SPC viewer: [top] is the last level (the bands end there), [under] / [over] the colors below the first level / above [top] (null: transparent). */
    val top: Double? = null,
    val under: Int? = null,
    val over: Int? = null,
    /** How opaque the data is drawn over the map (the viewer uses 0.9 for most fields). */
    val opacity: Double = 1.0,
    /** The globe only: draw smoothly between the cells (clamped Catmull-Rom, rounded edges; the core's SPC_CUBIC). */
    val cubic: Boolean = false,
    /** Shown values above this are not drawn (1e30: none); the color bar's range sets it. */
    val hideAbove: Double = 1e30,
    /** The table stretches to the picture's own largest value when that is above its last level ([withAutoStops]: snowfall amounts, where a big storm would otherwise be one color). */
    val fit: Boolean = false,
)

/** An SPC REFS product: an array in the store plus how to show it. */
data class Product(
    val id: String,          // array name in the Zarr store
    val title: String,
    val group: String,
    val style: Style,
    val hasMembers: Boolean,       // 4-D (member, time, y, x): one member at a time
    val timeDimension: String?,    // key of the time coordinate array (prefixed like the product's own for secondary stores)
    val grid: Grid = Grid.REFS,
)

/** The buckets of SPC's own REFS viewer menu, in its order (the viewer's "Overlays" and "Member Viewer" aside from the last, which holds single-member fields). */
object Groups {
    const val GUIDANCE = "Guidance"
    const val SYNOPTIC = "Synoptic"
    const val SEVERE = "Severe"
    const val WINTER = "Winter"
    const val FIRE = "Fire"
    const val PRECIP = "Precipitation"
    const val STORM = "Storm Attributes"
    const val MEMBERS = "Member Viewer"
    const val OTHER = "Other fields"
    val ordered = listOf(GUIDANCE, SYNOPTIC, SEVERE, WINTER, FIRE, PRECIP, STORM, MEMBERS, OTHER)

    /** The bucket a product belongs to, matching the site's menu. [hasMembers]: a single-member (4-D) field. */
    fun of(id: String, hasMembers: Boolean): String = when {
        id.startsWith("grefs-") || id.startsWith("refsct-") -> GUIDANCE
        hasMembers -> MEMBERS
        id.startsWith("s10m_01h") || id.startsWith("rh2m") || id.startsWith("fosberg") || id.startsWith("gust") -> FIRE
        WindProducts.isWind(id) || id == WindProducts.CHOOSER_ID -> SYNOPTIC
        PaintballLines.isPaintballLines(id) -> STORM
        listOf("z500", "z700", "z850", "t500", "t700", "t850", "t2m", "td2m", "pmsl", "cld_", "pwat").any { id.startsWith(it) } -> SYNOPTIC
        listOf("sbcape", "mucape", "sbcinh", "srh", "shrmag", "stp", "lr75").any { id.startsWith(it) } -> SEVERE
        id.startsWith("snow") || id.startsWith("frzr") || id.startsWith("bliz") -> WINTER
        id.startsWith("qpf") -> PRECIP
        listOf("cref", "maxref", "uh25", "uh03", "wmax", "s10m").any { id.startsWith(it) } -> STORM
        else -> OTHER
    }
}

object Catalog {
    /** GREFS: SPC's calibrated 4-h and 24-h probabilities of tornadoes, damaging wind and severe hail (a coarse 40.6 km grid), and REFSCT thunder probability. */
    private val grefsList = listOf(
        "grefs-4hr/tor_prob" to "4-h Tornado Probability (GREFS)",
        "grefs-4hr/wind_prob" to "4-h Damaging Wind Probability (GREFS)",
        "grefs-4hr/hail_prob" to "4-h Severe Hail Probability (GREFS)",
        "grefs-24hr/tor_prob" to "24-h Tornado Probability (GREFS)",
        "grefs-24hr/wind_prob" to "24-h Damaging Wind Probability (GREFS)",
        "grefs-24hr/hail_prob" to "24-h Severe Hail Probability (GREFS)",
        // REFSCT: thunder probability, the viewer's "Guidance" menu has these three (there is no lightning-flash product in the data)
        "refsct-1hr/thunder_prob" to "1-h Thunder Probability (REFSCT)",
        "refsct-4hr/thunder_prob" to "4-h Thunder Probability (REFSCT)",
        "refsct-full/thunder_prob" to "Remainder of Convective Day Thunder Probability (REFSCT)",
    )
    private val allCurated = curatedList + grefsList
    private val curated = allCurated.toMap()
    private val curatedOrder = allCurated.mapIndexed { i, t -> t.first to i }.toMap()

    /** Colors and units from the array's name and its `units` attribute (ported from the desktop viewer). */
    fun styleFor(id: String, units: String): Style {
        if (id.startsWith("refsct-")) {
            // already in percent (0-100), unlike GREFS's fractions
            return Style(Kind.Banded, bands(listOf(10, 20, 30, 40, 50, 60, 70, 80, 90),
                listOf(0xfef0a8, 0xfed976, 0xfeb24c, 0xfd8d3c, 0xfc4e2a, 0xe31a1c, 0xbd0026, 0x800026, 0x4d004b)), hideBelow = 10.0, units = "%", digits = 0)
        }
        if (id.startsWith("grefs-")) {
            // stored in percent already (wind peaks ~17, tornado ~3; verified on real chunks), shown with the colors of SPC's convective outlook probabilities
            val tornado = id.endsWith("tor_prob")
            // tornado and hail start one step under SPC's lowest level, in a quiet gray-blue so it does not read as a risk area
            val below = 0x5F6E87
            val stops = if (tornado) listOf(1.0 to below, 2.0 to 0x008B00, 5.0 to 0x8B4726, 10.0 to 0xFFC800, 15.0 to 0xFF0000, 30.0 to 0xFF00FF, 45.0 to 0x912CEE, 60.0 to 0x104E8B)
            else listOfNotNull((2.0 to below).takeIf { id.endsWith("hail_prob") }) + listOf(5.0 to 0x8B4726, 15.0 to 0xFFC800, 30.0 to 0xFF0000, 45.0 to 0xFF00FF, 60.0 to 0x912CEE)
            return Style(Kind.Banded, stops.map { Stop(it.first, it.second) }, factor = 1.0, hideBelow = stops.first().first, units = "%", digits = 0)
        }
        if ("_pb_" in id) return Style(Kind.Paintball, units = "members")
        if ("nmep" in id || "_prob" in id)
            return Style(Kind.Banded, Palettes.probability, factor = 100.0, hideBelow = 5.0, units = "%", digits = 0)
        val banded = Style(Kind.Banded)
        return when (units) {
            "dBz" -> banded.copy(stops = Palettes.reflectivity, units = "dBZ", hideBelow = 10.0)
            "meter ** 2 / second ** 2" ->
                if ("srh" in id) banded.copy(stops = Palettes.helicity, hideBelow = 50.0, units = "m2/s2", digits = 0)
                else banded.copy(stops = Palettes.updraftHelicity, hideBelow = 25.0, units = "m2/s2", digits = 0,
                    factor = if ("uh25min" in id) -1.0 else 1.0)   // negative (anticyclonic) helicity shown as a magnitude
            "inch" -> when {
                id.startsWith("snow") -> banded.copy(stops = Palettes.snow, hideBelow = 0.1, units = "in", digits = 2)
                id.startsWith("frzr_fram") -> banded.copy(stops = Palettes.iceAccretion, hideBelow = 0.01, units = "in", digits = 2)
                id.startsWith("frzr") -> banded.copy(stops = Palettes.freezingRain, hideBelow = 0.01, units = "in", digits = 2)
                id.startsWith("pwat") -> banded.copy(stops = Palettes.precipitableWater, hideBelow = 0.0, units = "in", digits = 2)
                else -> banded.copy(stops = Palettes.qpf, hideBelow = 0.01, units = "in", digits = 2)
            }
            "percent" ->
                if (id.startsWith("cld_")) Style(Kind.Blended, Palettes.cloud(if ("low" in id) 0x19199e else if ("mid" in id) 0x3c7d2b else 0x8c2721),
                    hideBelow = 10.0, units = "%", digits = 0)
                else banded.copy(stops = Palettes.relativeHumidity, units = "%", digits = 0)
            "degree_Fahrenheit" -> Style(Kind.Blended, Palettes.temperature(true), units = "F")
            "degree_Celsius" -> Style(Kind.Blended, Palettes.temperature(false), units = "C")
            "knot" ->
                if (id.length > 1 && (id[0] == 'u' || id[0] == 'v') && ("_mean" in id || "shr" in id))
                    Style(Kind.Blended, Palettes.component, units = "kt")
                else banded.copy(stops = Palettes.windSpeed(1.0), hideBelow = 10.0, units = "kt")
            "mile / hour" -> banded.copy(stops = Palettes.windSpeed(1.15), hideBelow = 11.5, units = "mph")
            "kelvin / kilometer" -> Style(Kind.Blended, Palettes.rainbow(4.0, 10.0), units = "C/km", digits = 1)
            "meter / second" -> banded.copy(stops = Palettes.updraftSpeed, hideBelow = 10.0, units = "m/s")
            "joule / kilogram" ->
                if ("cinh" in id) banded.copy(stops = Palettes.cin, factor = -1.0, hideBelow = 25.0, units = "J/kg", digits = 0)
                else banded.copy(stops = Palettes.cape, hideBelow = 100.0, units = "J/kg", digits = 0)
            "meter" -> Style(Kind.Blended, when {
                "z500" in id -> Palettes.rainbow(5000.0, 6000.0)
                "z700" in id -> Palettes.rainbow(2700.0, 3300.0)
                else -> Palettes.rainbow(1200.0, 1650.0)
            }, units = "m", digits = 0)
            "pascal" -> Style(Kind.Blended, Palettes.rainbow(985.0, 1035.0), factor = 0.01, units = "hPa")
            "dimensionless" ->
                if ("stp" in id) banded.copy(stops = Palettes.stp, hideBelow = 0.5)
                else Style(Kind.Blended, Palettes.rainbow(0.0, 70.0))
            else -> Style(Kind.Blended, emptyList(), units = units)   // no table: the picture's own range is used
        }
    }

    fun describe(array: ArrayInfo): Product {
        val title = curated[array.name] ?: array.name.replace('_', ' ')
        val group = Groups.of(array.name, array.dims.size == 4)
        return Product(array.name, title, group, siteStyle(array.name, styleFor(array.name, array.units)), array.dims.size == 4,
            if (array.dims.size >= 3) array.kind.prefix + array.dims[array.dims.size - 3] else null, array.grid ?: Grid.REFS)
    }

    /** Every displayable field of a store (3-D / 4-D on the CONUS grid), in menu order: groups, then SPC's order within a group. */
    fun build(arrays: Collection<ArrayInfo>): List<Product> =
        (arrays.filter { it.isGridField && it.name != "ptype_consensus" && PaintballLines.spec(it.name) == null }   // (precipitation-type codes have no documented key; a paintball that is drawn with its lines is built below)
            .map(::describe) + windProducts(arrays) + paintballLines(arrays) + cloudTotal(arrays))
            .sortedWith(compareBy<Product>({ Groups.ordered.indexOf(it.group) }, { curatedOrder[it.id] ?: Int.MAX_VALUE }, { it.id }))

    /** Total cloud cover, from the three layers a run holds (see [CloudTotal]). */
    private fun cloudTotal(arrays: Collection<ArrayInfo>): List<Product> {
        val byName = arrays.associateBy { it.name }
        if (CloudTotal.sources.any { byName[it]?.isGridField != true }) return emptyList()
        val low = describe(byName.getValue(CloudTotal.sources[0]))
        return listOf(low.copy(id = CloudTotal.ID, title = "Total Cloud Cover (approximate, from low, mid and high)", style = Style(Kind.Blended, Palettes.cloud(0x333333), hideBelow = 10.0, units = "%", digits = 0)))
    }

    /** The paintball-contour products whose member array is in the store (see [PaintballLines]). */
    private fun paintballLines(arrays: Collection<ArrayInfo>): List<Product> {
        val byName = arrays.associateBy { it.name }
        return PaintballLines.specs.mapNotNull { spec ->
            val source = (if (spec.source.isEmpty()) byName[spec.mask] else byName[spec.source])?.takeIf { it.isGridField && (spec.source.isEmpty() || it.dims.size == 4) } ?: return@mapNotNull null
            if (spec.threshold.isNaN() && byName[spec.mask]?.isGridField != true) return@mapNotNull null          // (no member thresholds to fall back on)
            Product(spec.id, spec.title, Groups.STORM, Style(Kind.Banded, PaintballLines.levels.zip(PaintballLines.colors) { v, c -> Stop(v, c) }, top = 100.0, units = "% of members", digits = 0), hasMembers = false,
                timeDimension = describe(source).timeDimension, grid = source.grid ?: Grid.REFS)
        }
    }

    /**
     * The virtual wind products: for each level whose height, u and v arrays are in the store, one per color whose array is there too (see
     * [WindProducts]), and the single chooser entry the picker shows in place of all of them.
     */
    private fun windProducts(arrays: Collection<ArrayInfo>): List<Product> {
        val byName = arrays.associateBy { it.name }
        val out = ArrayList<Product>()
        for (level in WindProducts.levels + WindProducts.STACK) {
            val stack = level == WindProducts.STACK
            val needed = if (stack) WindProducts.stackSources() else WindProducts.sources(level).toList()
            val height = byName[needed[0]]?.takeIf { it.isGridField } ?: continue
            if (needed.any { byName[it]?.isGridField != true }) continue
            for (color in WindProducts.colors) {
                val id = WindProducts.id(level, color)
                val source = WindProducts.colorSource(level, color)
                val style: Style
                val title: String
                if (source == null) {
                    style = Style(Kind.Banded, Palettes.upperWind, hideBelow = 10.0, units = "kt", digits = 0)
                    title = curated[id] ?: "500 mb Height with 850 / 700 / 500 mb Wind Barbs"
                } else {
                    val array = byName[source]?.takeIf { it.isGridField } ?: continue
                    style = describe(array).style
                    title = (if (stack) "500 mb Height with 850 / 700 / 500 mb Wind Barbs" else "$level mb Height and Wind Barbs") + " over ${color.title}"
                }
                out += Product(id, title, Groups.SYNOPTIC, style, hasMembers = false, timeDimension = describe(height).timeDimension, grid = height.grid ?: Grid.REFS)
            }
        }
        out.firstOrNull()?.let { first ->
            out += first.copy(id = WindProducts.CHOOSER_ID, title = curated.getValue(WindProducts.CHOOSER_ID))
        }
        return out
    }

    /**
     * What the picker leaves out because the Heights & Winds product shows it (owner, 2026-12-18: "just the heights + barbs"): the wind components the model stores (u and v at 10 m,
     * 500, 700 and 850 mb, the 0-6 km shear), the inputs of the wind products, and the height and temperature of each of those levels alone (both are on the Heights & Winds
     * entry: the height as its contours, the temperature as its color).
     */
    private val components = Regex("^[uv](10m|500|700|850)_mean$|^[uv]shr06_mean$|^[zt](500|700|850)_mean$")

    /** What the picker lists: the virtual wind products of every level and color are folded into their one chooser entry. */
    fun forPicker(products: List<Product>): List<Product> {
        val listed = HashSet<RefsHazard>()
        val hazardsFolded = products.filter { !WindProducts.isWind(it.id) && !components.matches(it.id) }.mapNotNull { p ->
            // each hazard's windows are one entry too, where its first product was
            val hazard = RefsGuidance.of(p.id)?.hazard ?: return@mapNotNull p
            if (listed.add(hazard)) p.copy(id = hazard.chooserId, title = hazard.productTitle) else null
        }
        // and each winter amount family's probabilities (a duration and a value chosen on chips) and amounts (a statistic and a duration)
        return Folds.foldPicker(Amounts.foldPicker(hazardsFolded))
    }
}
