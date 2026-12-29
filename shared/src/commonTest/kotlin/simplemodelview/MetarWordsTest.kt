package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class MetarWordsTest {
    @Test
    fun presentWeatherInWords() {
        val cases = listOf(
            "FZFG" to "Freezing fog", "BR" to "Mist", "-SN BR" to "Light snow, mist", "+SN" to "Heavy snow", "-FZRA" to "Light freezing rain",
            "RASN" to "Rain and snow", "-SHRA" to "Light rain showers", "VCSH" to "Showers nearby", "VCTS" to "Thunderstorm nearby",
            "TS" to "Thunderstorm", "+TSRA" to "Thunderstorm with heavy rain", "TSRAGR" to "Thunderstorm with rain and hail",
            "-PL" to "Light sleet", "BLSN" to "Blowing snow", "DRSN" to "Low drifting snow", "MIFG" to "Shallow fog", "BCFG" to "Patches of fog",
            "PRFG" to "Fog over part of the airport", "+FC" to "Tornado or waterspout", "FC" to "Funnel cloud", "UP" to "Unknown precipitation",
            "RERA" to "Recent rain",
        )
        for ((code, words) in cases) assertEquals(words, weatherWords(code), code)
    }

    @Test
    fun weatherThatIsUnknownStaysAsSentAndNoneIsNull() {
        assertEquals("XXYY", weatherWords("XXYY"))
        assertEquals("Light rain, FZ", weatherWords("-RA FZ"))
        for (none in listOf(null, "", " ", "//")) assertEquals(null, weatherWords(none), "$none")
    }

    @Test
    fun visibilityInWords() {
        val cases = listOf(
            "METAR KRRL 291535Z AUTO 00000KT 1/4SM FZFG OVC002" to "Visibility 1/4 mile",
            "METAR KCHT 291535Z AUTO 00000KT M1/4SM FG OVC002" to "Visibility under 1/4 mile",
            "METAR KASG 291448Z 00000KT <1/4SM FZFG OVC003 M01/M01 A3021" to "Visibility under 1/4 mile",
            "METAR NCPY 291530Z AUTO 05001KT 20KM FEW220/// 27/25" to "Visibility 20 km",
            "METAR KMQB 291515Z AUTO 00000KT 1 1/2SM BR VV007" to "Visibility 1 1/2 miles",
            "METAR KAAA 291515Z 00000KT 1SM BR" to "Visibility 1 mile",
            "METAR KAAA 291515Z 00000KT 4SM BR" to "Visibility 4 miles",
            "METAR KOKC 181052Z 16007KT 10SM FEW250" to "Visibility 10 miles or more",
            "METAR CYYZ 181052Z 16007KT P6SM FEW250" to "Visibility over 6 miles",
            "METAR EGPL 291520Z 23014KT 9999 VCSH FEW014" to "Visibility 10 km or more",
            "METAR YPPH 291530Z 18009KT CAVOK 21/03" to "Visibility 10 km or more",
            "METAR LFPG 291530Z 18009KT 0800 FG" to "Visibility 800 m",
            "METAR LFPG 291530Z 18009KT 4500 BR" to "Visibility 4.5 km",
            "METAR EHPG 291525Z AUTO 24024KT //// // FEW024" to null,
            "METAR KAAA 291515Z 00000KT RMK VIS 2SM" to null,
        )
        for ((raw, words) in cases) assertEquals(words, visibilityWords(raw), raw)
    }

    @Test
    fun cloudsInWords() {
        val cases = listOf(
            "METAR KBZN 181056Z 4SM -SN BR FEW025 OVC036 00/M01" to "Few clouds at 2,500 ft, overcast at 3,600 ft",
            "METAR KRRL 291535Z 1/4SM FZFG OVC002 M02/M03" to "Overcast at 200 ft",
            "METAR SBMQ 291500Z 9999 BKN035 SCT038TCU 33/24" to "Mostly cloudy at 3,500 ft, scattered clouds at 3,800 ft (towering clouds)",
            "METAR KAAA 291500Z 3SM TSRA BKN030CB" to "Mostly cloudy at 3,000 ft (thunderstorm cloud)",
            "SPECI KDBQ 291517Z M1/4SM FZFG VV001 M03/M03" to "Sky hidden above 100 ft",
            "METAR KAAA 291500Z 10SM CLR 05/02" to "No clouds below 12,000 ft",
            "METAR KAAA 291500Z 10SM SKC 05/02" to "Clear sky",
            "METAR YPPH 291530Z CAVOK 21/03" to "No significant clouds",
            "METAR LFPG 291530Z 9999 FEW020 10/05 TEMPO BKN008" to "Few clouds at 2,000 ft",
            "METAR LHSN 291530Z AUTO ////// 10/05" to null,
        )
        for ((raw, words) in cases) assertEquals(words, cloudWords(raw), raw)
    }

    @Test
    fun theWholeReportInOrderWithoutWhatIsMissing() {
        val fog = Metar("KDBQ", 0, 42.4, -90.7, -3.0, -3.0, 40, 4, null, "0.25", "FZFG", "LIFR", "SPECI KDBQ 291517Z 04004KT M1/4SM FZFG VV001 M03/M03 A3016")
        assertEquals(listOf("Freezing fog", "Visibility under 1/4 mile", "Sky hidden above 100 ft", "Wind from the northeast at 5 mph", "27°F, dewpoint 27°F"), metarWords(fog, false))
        assertEquals("-3°C, dewpoint -3°C", metarWords(fog, true).last())
        val bare = fog.copy(tempC = null, dewC = null, weather = null, raw = "METAR KDBQ 291517Z AUTO", windDir = 350, windKt = 20, gustKt = 30)
        assertEquals(listOf("Wind from the north at 23 mph, gusting 35"), metarWords(bare, false))
        assertEquals(listOf("Wind at 3 mph"), metarWords(bare.copy(windDir = null, windKt = 3, gustKt = null), false), "variable")
        assertEquals(listOf("Calm"), metarWords(bare.copy(windDir = null, windKt = 0, gustKt = null), false))
    }
}
