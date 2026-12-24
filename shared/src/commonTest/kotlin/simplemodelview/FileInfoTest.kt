package simplemodelview

import kotlin.test.Test
import kotlin.test.assertEquals

class FileInfoTest {
    private val run = 1_797_271_200L / 86400 * 86400 + 18 * 3600          // an 18Z
    private val clock = { t: Long -> "${t % 86400 / 3600}:${(t % 3600 / 60).toString().padStart(2, '0')}" }

    @Test fun aModelsFile() = assertEquals(
        listOf("Now 20:30", "Run HRRR 18Z", "File 18:56 (1 h 34 min ago)", "File delay 18Z+0:56"),
        fileInfoLines(run + 9000, "HRRR 18Z", run + 56 * 60, run, clock),
    )

    @Test fun aScansDelayIsPlain() = assertEquals(
        listOf("Now 18:25", "File 18:24 (1 min ago)", "File delay 2 min"),
        fileInfoLines(run + 25 * 60, null, run + 24 * 60, run + 22 * 60, clock),
    )

    @Test fun whatIsNotKnownIsLeftOut() = assertEquals(listOf("Now 20:30"), fileInfoLines(run + 9000, null, null, run, clock))

    @Test fun theHourlyListingGivesTheUploadTimes() {
        val xml = "<Contents><Key>hrrr.20261224/conus/hrrr.t18z.wrfsfcf02.grib2</Key><LastModified>2026-12-24T18:56:10.000Z</LastModified><Size>9</Size></Contents>"
        assertEquals(mapOf(2 to isoToEpoch("2026-12-24T18:56:10.000Z")), parseHourlyUploads(xml))
    }
}
