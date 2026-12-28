package simplemodelview

/**
 * Where the national products speak for a place. SPC's and WPC's outlooks cover the lower 48 states only, and the NWS warns for the United States and its territories:
 * elsewhere an empty map means "not covered", never "no risk".
 */
object Coverage {
    /** The lower 48 with a margin of some 10 to 25 miles (so a border town or an island is always inside), as lat, lon pairs from the Pacific northwest eastward. */
    private val lower48 = doubleArrayOf(
        48.6, -125.2, 49.2, -123.4, 49.2, -95.4, 49.6, -95.3, 49.6, -94.5, 48.95, -94.3, 48.9, -93.0, 48.5, -91.5, 48.35, -90.5, 48.2, -89.4, 48.4, -88.3, 47.6, -86.0, 47.0, -84.9, 46.65, -84.4,
        46.5, -83.9, 46.15, -83.2, 45.4, -82.6, 43.7, -82.1, 42.9, -82.25, 42.4, -82.7, 42.0, -82.95, 41.85, -82.4, 42.3, -81.2, 42.75, -79.3, 43.35, -79.2, 43.6, -78.8, 43.75, -76.9, 44.2, -76.6, 44.6, -75.9,
        45.15, -74.9, 45.2, -71.6, 45.5, -71.2, 45.5, -70.8, 46.5, -70.2, 47.55, -69.4, 47.55, -68.2, 47.2, -67.6, 45.9, -67.5, 45.2, -67.1, 44.9, -66.7, 44.2, -67.0, 43.2, -69.7, 42.4, -69.6, 41.0, -69.6,
        40.7, -71.6, 40.2, -73.5, 38.8, -74.5, 37.0, -75.3, 35.2, -75.2, 34.2, -76.3, 33.5, -77.6, 32.5, -79.3, 31.0, -80.9, 28.5, -80.2, 26.7, -79.7, 25.2, -79.9, 24.4, -80.8, 24.3, -83.2, 24.9, -83.2, 25.2, -82.0,
        26.5, -82.6, 28.0, -83.2, 29.3, -83.8, 29.3, -85.5, 30.0, -86.8, 30.0, -88.2, 28.7, -88.7, 28.7, -90.8, 29.3, -92.8, 29.3, -94.3, 28.1, -96.2, 27.2, -97.0, 25.7, -96.9, 25.7, -97.6, 25.9, -98.4,
        26.2, -99.3, 27.4, -99.8, 28.6, -100.8, 29.2, -101.3, 29.5, -102.3, 28.8, -102.8, 28.75, -103.4, 29.3, -104.6, 30.5, -105.3, 31.5, -106.5, 31.5, -108.0, 31.1, -108.1, 31.1, -111.2, 32.2, -114.9,
        32.35, -117.4, 32.6, -118.7, 33.0, -119.8, 33.8, -120.8, 34.3, -121.0, 35.5, -121.7, 36.5, -122.4, 37.6, -123.3, 38.9, -124.1, 40.3, -124.8, 43.0, -124.9, 46.2, -124.5, 48.6, -125.2,
    )

    /** SPC's and WPC's outlooks, and the winter storm severity index. */
    fun outlooks(lat: Double, lon: Double): Boolean = pointInRing(lat, lon, lower48)

    private fun alaska(lat: Double, lon: Double) = lat in 51.0..72.0 && (lon <= -141.0 || lon >= 172.0) || lat in 54.5..60.4 && lon in -141.0..-130.0

    /** The Climate Prediction Center's outlooks: the lower 48 and Alaska. */
    fun climate(lat: Double, lon: Double): Boolean = outlooks(lat, lon) || alaska(lat, lon)

    /** NWS warnings: the states, Puerto Rico and the Virgin Islands, Guam and the Marianas, American Samoa. */
    fun warnings(lat: Double, lon: Double): Boolean = climate(lat, lon) || lat in 18.5..23.0 && lon in -161.0..-154.0 || lat in 17.5..18.8 && lon in -68.2..-64.3 ||
        lat in 13.0..20.8 && lon in 144.4..146.4 || lat in -14.8..-11.0 && lon in -171.3..-168.0

    /** Whether the outlook of [type] says anything about a place there. */
    fun of(type: OutlookType, lat: Double, lon: Double): Boolean =
        if (type == OutlookType.CpcTemp || type == OutlookType.CpcPrecip || type == OutlookType.CpcHazards) climate(lat, lon) else outlooks(lat, lon)
}
