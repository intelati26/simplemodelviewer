package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class HttpTest {
    private val base = "simplemodelview/0.1 (unofficial viewer; +https://github.com/intelati26/simplemodelviewer;)"

    @Test fun emailValidation() {
        for (ok in listOf("me@example.com", " a.b+c@sub.example.org ", "x@y.zz")) assertEquals(true, isValidEmail(ok), ok)
        for (bad in listOf("", "me", "me@", "@example.com", "me@example", "me@example.", "me@@example.com", "me @example.com", "m\u00e9@example.com"))
            assertEquals(false, isValidEmail(bad), bad)
    }

    @Test fun noContactLeavesTheBase() {
        assertEquals(base, userAgent(base, ""))
        assertEquals(base, userAgent(base, "   "))
    }

    @Test fun contactIsAppended() = assertEquals("$base contact: me@example.com", userAgent(base, " me@example.com "))

    @Test fun nonAsciiAndHeaderBreakersAreDropped() {
        assertEquals("$base contact: mecaf@example.com", userAgent(base, "me\u00e9caf@exa mple.com\r\n"))
        assertEquals("$base contact: ab", userAgent(base, "a(b);"))
    }

    @Test fun contactIsCapped() = assertEquals(100, userAgent("", "x".repeat(500)).removePrefix(" contact: ").length)

    @Test fun onlyWeatherProvidersGetTheContact() {
        val providers = listOf("www.spc.noaa.gov", "nomads.ncep.noaa.gov", "data.nssl.noaa.gov", "api.weather.gov", "aviationweather.gov", "mapservices.weather.noaa.gov",
            "mesonet.agron.iastate.edu", "meteor.geol.iastate.edu", "cimss.ssec.wisc.edu", "data.ecmwf.int", "data.dynamical.org",
            "noaa-mrms-pds.s3.amazonaws.com", "noaa-nbm-grib2-pds.s3.amazonaws.com", "ecmwf-forecasts.s3.eu-central-1.amazonaws.com")
        providers.forEach { assertEquals("$base contact: me@example.com", userAgentFor(it, base, "me@example.com"), it) }
        val others = listOf("api.github.com", "github.com", "objects.githubusercontent.com", "en.wikipedia.org", "nominatim.openstreetmap.org",
            "notnoaa.gov", "noaa.gov.example.com", "other.s3.amazonaws.com", "noaa-x.s3.amazonaws.com.example.com", "127.0.0.1", "")
        others.forEach { assertEquals(base, userAgentFor(it, base, "me@example.com"), it) }
    }
}
