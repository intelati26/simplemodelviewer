package io.github.intelati26.simplemodelview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EventLogTest {
    @Test fun aRequestIsNamedWithoutThePlaceItAsksAbout() {
        assertEquals("Request failed (HTTP 500): api.weather.gov", EventLog.describe("https://api.weather.gov/points/35.2220,-97.4395", 500))
        assertEquals("Request failed (HTTP 503): api.weather.gov", EventLog.describe("https://api.weather.gov/gridpoints/OUN/42,31/forecast", 503))
        assertEquals("Request failed (no answer): meteor.geol.iastate.edu", EventLog.describe("https://meteor.geol.iastate.edu/data/bufkit/rrfs_koun.buf", 0))
        assertEquals("Request failed (HTTP 502): nomads.ncep.noaa.gov filter_gfs.pl", EventLog.describe("https://nomads.ncep.noaa.gov/cgi-bin/filter_gfs.pl?leftlon=262&toplat=36", 502))
    }

    @Test fun modelFilesKeepTheirNames() =
        assertEquals("Request failed (SocketTimeoutException): noaa-hrrr-bdp-pds.s3.amazonaws.com hrrr.t05z.wrfsfcf01.grib2",
            EventLog.describe("https://noaa-hrrr-bdp-pds.s3.amazonaws.com/hrrr.20261225/conus/hrrr.t05z.wrfsfcf01.grib2", 0, "SocketTimeoutException"))

    @Test fun aBucketListingIsCalledThat() =
        assertEquals("Request failed (no answer): noaa-gfs-bdp-pds.s3.amazonaws.com listing", EventLog.describe("https://noaa-gfs-bdp-pds.s3.amazonaws.com/?list-type=2&prefix=gfs.20261225/", 0))

    @Test fun askingForARunThatIsNotOutIsNoFailure() {
        for (status in listOf(200, 206, 304, 403, 404, 416)) assertNull(EventLog.describe("https://a.s3.amazonaws.com/x", status))
    }

    @Test fun aLongLogKeepsItsNewestWholeLines() = assertEquals("cccc\ndddd\n", EventLog.trimmed("aaaa\nbbbb\ncccc\ndddd\n".let { "x$it" }))
}
