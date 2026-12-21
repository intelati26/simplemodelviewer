# Tornado signals: what was measured (2026-12-21)

A one-day analysis of how early, and how reliably, radar and ProbSevere signals showed a tornado, so a "look here" setting can be chosen from data. Nothing here is built. The scripts are kept locally in `docs/originals/tornado-signals/` (gitignored); they read public NOAA files.

## Data and definitions
- **Truth:** SPC daily preliminary tornado reports (`spc.noaa.gov/climo/reports/YYMMDD_rpts.csv`), Nov 29 to Dec 18, 2026: 81 reports after merging duplicates inside the covered windows. Not damage-survey confirmed; the report time is not touchdown; Dec 5-6 supplies most of them (one outbreak). The NWS survey and warning archives could not be reached.
- **Signals:** MRMS 0-2 and 3-6 km azimuthal shear and rotation tracks (`noaa-mrms-pds/CONUS/...`, 2 min), `CREF_1HR_MAX` (published only hourly), and ProbSevere (`noaa-mrms-pds/ProbSevere/<day>/`, JSON every 2 min; sampled every 4 min).
- **Detected:** a storm at or above the threshold within 25 km of the report in the 15 min before it. **Lead:** how long that storm's flag had been unbroken. **False-alarm episode:** an unbroken run above the threshold with no report within 25 km while flagged or in the next 30 min.
- An earlier count credited a storm only if first flagged in the hour before the report. It scored early flags as misses (36% at 10%); it is superseded by the definitions above.

## ProbTor (the best signal tested)
| Threshold | Reports detected | Median lead | Flagged episodes | False-alarm share |
|---|---|---|---|---|
| 1% | 94% | 85 min | 6,736 | 97% |
| 5% | 80% | 61 min | 1,632 | 93% |
| 10% | 77% | 42 min | 765 | 89% |
| 20% | 60% | 23 min | 321 | 80% |
| 30% | 47% | 17 min | 165 | 77% |

10% is a knee, not a peak. In the app, "Check velocity" is Off by default (chips: 5, 10, 20, 30, 50%). The emulator used for testing held an old saved value of 1%, which was misread as the default; a 1% choice no longer exists in the chips.

## What did not beat it (matched numbers of flagged storms)
Radar shear alone (a level of 0.006 /s flags ~4,200 storms for 98% false alarms), mid-level shear, environmental shear (barely discriminates between storms in one line), OR-mixes of ProbTor with shear and reflectivity, a logistic model over all ProbSevere fields trained on other days, a mean of the three shear ranks, and rising-over-12-minutes rules. A rise is a late signal: lead falls from 42 to about 9 min at the same level, with no false-alarm gain.
- ProbSevere's shear fields are inputs to ProbTor, not independent evidence: the radar ones are the MRMS azimuthal shear inside the storm outline; the environmental ones (effective shear, 0-1 km helicity, CAPE) come from a background analysis.
- About 10% of reports had no ProbSevere storm within 10 km, so storm-based flags cap near 90%.

## Rotation and the reflectivity gate
- Rotation (0-2 km) reached 6 (x1e-3/s) within 15 km a median of ~21 min before a report; 10 or more at 6-12 min in half the cases. Late and uneven.
- Real tornadoes ran 7-27; Canadian snow-shield noise (Dec 21, Saskatchewan/Alberta) ran to 85, so no value or size cutoff separates them. Reflectivity does: all tornado cases had 53+ dBZ under the rotation; the snow had 0% at 40 dBZ.
- Gate "hour-max composite reflectivity 40+ dBZ, or within 10 km of 45+" kept 94-100% of rotation cells on Dec 6 and 97-100% across 16 further reports. Needs `CREF_1HR_MAX` (hourly, so up to ~70 min stale) plus the current composite.
- Not built. A first test only: one outbreak, one snow day.

## Siloam Springs, AR (06:26Z Dec 6; report time, warning time unverified)
The owner noted the tornado was on the ground by correlation coefficient before it was warned. The storm (ProbSevere id 111904) ranked in the top ~3-10% of the 100-150 strong storms in 30-40N, 100-88W for ProbTor, low-level shear and 0-1 km helicity from 05:16Z, but the values were modest (ProbTor 5-16%, low-level shear 0.017). Mid-level shear led by ~45 min then faded. A selection effect: no check of how many other top-ranked storms produced nothing.

## NWS yardsticks (not directly comparable: warnings are forecaster-issued polygons)
FY2010 tornado-warning goals: 12 min lead, 70% detection, 72% false alarm (actual 14 min, 72%, 74%). The 2025 Commerce Inspector General report says detection and lead goals are mostly missed. Sources: the NWS GPRA table and OIG-25-026-I.

## Not tested
Correlation-coefficient debris (needs NEXRAD Level II), NWS warning times, damage-survey truth, STP/VGP, quiet-season data. None of this is a case for an alert: the owner decided no location alerts. The owner's reading: use as a "look here" aid; a local-threat view is a declutter idea (see ideas.md), not a detector.

## VIL-swath gate, tested on every EF3+ of 2021-2025
Rule: keep a rotation cell if the 2 h VIL swath is 2 or more there, or within 10 km. 166 surveyed EF3+ tornadoes (SPC database, 2021-2025), 2 h rotation track, cells within 10 km of the path: kept 100% at 10, 15, 20 and 30 (x1e-3/s) and 99.99% at 6. Lowest peak VIL near any path was 10, so no strong tornado with little VIL turned up. Peak rotation: median 28, lowest 12; 7 of the 166 peaked at 14 or less, so a rotation-strength flag would miss some EF3s. Noise removal was tested separately (snow days only); cells within 10 km may include neighboring storms; the rule is permissive, so keeping nearly everything is expected. Sheets and scripts: `docs/originals/tornado-signals/` (local).

## EF3+ of 2021-2025: path coverage and ProbTor (166)
Max ProbTor within 15 km of the start in the 30 min before: median 82%; 146 of 166 reached 30%; 10 stayed under 10% (2 under 5%). Far higher than on the 81 mostly weak 2026 reports (median 23% near report time): strong tornadoes read high. A 30-min rotation track of 10 or more covered at least 75% of the first 15 km of path for 157; 4 were under 25%, of which one (NE, 2024-06-25) has a database time one hour late and three (TX EF4 2022-11-04, IN 2023-04-01, MO 2025-03-15) have no track on the path. No tornado had both a poor track (under 50%) and ProbTor under 10%. False alarms were not measured on this set.
