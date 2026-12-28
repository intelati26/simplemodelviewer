# NBM fire weather: what exists, what is missing, what building it needs

Written 2026-12-20 from the real indexes of the 12Z run of 2026-12-19 (CONUS), the NBM v5.0 service change notice (SCN 26-24) and the app's code.

**Built 2026-12-28, more simply than planned here.** The rendered (GeoTIFF) files of v5.1 do have the 16 joint chances, as folders named with the thresholds: `probrhlte25wspdgte15` is humidity 25% or less with wind 15 mph or more, `probrhlte25wgustgte30` the same with gusts. That settles the unit (mph) and makes the GRIB reader below unnecessary; the 25% / 15 mph file of f024 (12Z 27 Dec) has the same mean and maximum as the GRIB record labeled `RH_le_25_WSPD_ge_6.7`. Hours: 1-60 hourly, 63-204 every 3, 210-264 every 6 h, on the 00, 06, 12 and 18Z runs. The rendered ventilation rate is in thousands of knot-feet (28,485 m2/s is 182). SPC's Days 3-8 are on the Overview's Fire map. The rest of this page is the plan as it was written.

Owner's aim: use NBM more, rather than add another global model.

## What NBM has for fire weather

| Field | Where | Span (12Z 19 Dec run, sampled) | In the app now |
|---|---|---|---|
| **Joint wind or gust with humidity probability (JFWPRB)**, 16 records | GRIB bucket `qmd` files only; not in the GeoTIFF bucket | every hour f001-f264 (all 12 sampled hours had all 16) | **no** |
| Relative humidity, with the full percentile ladder (1 to 99) | GeoTIFF and GRIB `qmd` (22 records) | to f264 | yes (`rh`, hourly, daily max and min) |
| 2 m temperature and dewpoint, percentiles and exceedances | GeoTIFF and GRIB `qmd` | to f264 | yes (temperature, dewpoint) |
| Wind, gust, with percentiles and chance of speed or gust | GeoTIFF and GRIB `qmd` | to f264 | yes |
| Fosberg index (6 h maximum) | GeoTIFF and GRIB `core` | to f264 | yes (`fosindx`) |
| Mixing height; transport wind speed | GeoTIFF and GRIB `core` | to about f192 (gone by f240) | yes (`mixhgt`, `trwspd`) |
| Transport wind direction; **ventilation rate (VRATE)** | GeoTIFF (`trwdir`, `vrate`) and GRIB `core` | to about f192 | **no** |
| Snow depth and its chances (the notice ties them to fire weather) | GeoTIFF and GRIB | to about f36 for the GRIB `SNOD` (4 records); the GeoTIFF `snowdepth*` not surveyed | yes (`snowdepth`) |
| Thunder chance (for dry thunderstorms) | GeoTIFF and GRIB | to about f192 | yes (`tstm`) |
| Haines index | removed by v5.0 at the Fire Weather Program's request | none | no (not coming back) |

### JFWPRB, as decoded (12Z 19 Dec, f024 and f264; the labels were identical)
- GRIB bucket `noaa-nbm-grib2-pds`, `blend.<date>/<HH>/qmd/blend.t<HH>z.qmd.f<FFF>.<dom>.grib2`; domains co, ak, hi, pr, gu. The same 16 records open every `qmd` file, in this order.
- Product template 4.0, local parameter category 19, number 235, level "surface" in the index (10 m in REFS), instantaneous at the lead hour. Values are percent, 0 to 100. CONUS grid 2345 x 1597 (Lambert, template 3.30), packing 5.3, about 1 MB a record.
- **The thresholds are not in the index and not in the product definition.** Each message has them as ASCII in the **local-use section 2**, a name like `RH_le_35_WSPD_ge_4.5`.
- The 16: wind speed with relative humidity at or below 35/4.5, 30/6.7, 25/4.5, 25/6.7, 25/8.9, 20/6.7, 20/8.9, 20/13.4, 15/6.7, 15/8.9, 10/13.4 (percent / m/s); gust with 35/11.2, 25/13.4, 25/24.6, 15/11.2, 15/15.6.
- The m/s numbers are whole mph: 4.5 = 10, 6.7 = 15, 8.9 = 20, 13.4 = 30; gusts 11.2 = 25, 15.6 = 35, 24.6 = 55 (unit is an inference from that pattern; the file does not say).
- Seen: the 35 / 4.5 record at f024 peaks at 98% near 30.6 N 104.1 W (West Texas), 3,500 cells at 50% or more.

## What REFS has, for comparison
One JFWPRB record per `prob` file (label "prob >=9 <20", carried as probability limits 9 and 20), f01-f60, neighborhood probability; no 2 m humidity or gust in mean or spread; no Fosberg. SPC's REFS Zarr, which the REFS page reads, is richer: 14 of its 15 wind-and-humidity combinations (folded into one product), gust, humidity, Fosberg. **REFS fire is complete in the app; the gap is past 60 hours.**

## Missing, in order of what it buys
1. **JFWPRB in the app** (nothing else in NBM gives the joint chance; REFS stops at 60 h, SPC's Day 3-8 fire outlook is forecaster-drawn and not in the app).
2. **SPC's Day 3-8 Fire Weather Outlook** layer (the app has Days 1 and 2 only, `FireOutlook.layers` in `Outlooks.kt`). 40% and 70% critical (dry thunderstorms 10% and 40%, within 12 miles of a point). The pair with item 1: official outlook plus raw guidance. **Cheaper than it looked:** the NWS map service the app already uses for Days 1 and 2 (`fire_weather/SPC_firewx`) has Days 3 to 8 too, three layers a day: for day d at 3 or more, dry thunderstorm is layer 3d-2 and "Winds and Low Humidity" is layer 3d-1 (7 and 8 for Day 3, 10 and 11 for Day 4, up to 22 and 23 for Day 8; layer 6, 9, ... "Fire Weather Outlook" gave no features in a quick query). Checked live 2026-12-20: Day 3 "Winds and Low Humidity" had one 40% polygon (lon -106.2 to -101.0, lat 35.7 to 44.9), valid 21 Dec 12Z to 22 Dec 12Z, **issued 19 Dec 2155Z**, so Day 3-8 comes out in the afternoon (the Day 1-2 ones, and the severe outlooks, in the morning). Same fields (`dn`, `label`, `valid`, `issue`, `expire`) as Days 1-2, so parsing is nearly the existing code.
3. **Ventilation rate and transport wind direction** (GeoTIFF fields already in the bucket, only not in the picker). Fire-relevant (mixing height times transport wind).
4. A "Fire" picker group on the NBM page, collecting what is already there (`rh`, `fosindx`, `mixhgt`, `trwspd`, wind and gust chances, `tstm`, `snowdepth`) with the new ones. Today the products sit in separate groups ("Fire and more" has only the Fosberg index).
5. The "NBM past REFS's 60 h" handoff rule (see ideas.md): REFS leads to f60, NBM after.

## Requirements for item 1 (JFWPRB)

### Data
- Read the `qmd` file's index for each frame; `NbmGribFields`/`findGribMessage` already match by variable, level, time text and the text after it, but a JFWPRB index line has **no text after the time** (all 16 look alike), so the match needs the **record's position among the 16** (order has been identical at f024 and f264) **or the label from section 2**.
- Choose, with the owner: (a) hard-code the 16 labels in the order seen and check the first record's label before trusting the rest (cheap: one 120-byte range request); or (b) read each message's section 2 (16 small range requests per run, cached) and name the product from it. (b) survives a reorder; (a) is simpler. Recommended: (b), cached per run, with (a)'s table as the display names.
- The `qmd` files exist only for the 00, 06, 12 and 18Z runs (as `NbmGribBucket` already notes), so JFWPRB offers those runs only; the run list must grey the other hours the way the Run list does for the GeoTIFF fields.
- All 16 records of a frame are about 16 MB for CONUS; a frame must fetch **one** record (about 1 MB), by range, never the file.
- Domains: the app's NBM page is CONUS; Alaska, Hawaii, Puerto Rico and Guam have the same fields but no page for them.

### Core
- A decoder routine that returns section 2 as text (a small addition to `grib_decode.cpp`; the core reads it nowhere now), plus a fixture and a test against eccodes. Lambert 3.30 and packing 5.3 are already read (the same as the other NBM GRIB fields and the core's NBM test).
- Values are 0 to 100 already; no unit conversion; missing cells (if any) as NaN.

### Catalog and UI
- One product family "Chance of dry, windy weather" (name to settle) in a "Fire" group, two first-choice lists: **Wind speed** or **Gust**, then the combination as two drop lists, **humidity at or below** (10, 15, 20, 25, 30, 35%) and **wind at or above** (10, 15, 20, 30 mph; gust 25, 30, 35, 55 mph), the pattern of the REFS `fold-rhwind` product (`ProductFolds.kt`), so a combination that does not exist greys out.
- Palette: the REFS joint probability table (`rh2m_s10m_prob_t<020_t>015` in `SpcColormaps.kt`) for the same meaning, so the two pages agree.
- Availability notes (the dagger and the line under the map) from the span table above: every run that has a `qmd` file, every hour to f264.
- Units on screen in mph (the GeoTIFF fields are in knots elsewhere on this page; JFWPRB's thresholds are whole mph, so show them as such and say so).

### Tests
- The 16 labels parsed from a real fixture (the 4 KB-sized REFS-style message is not enough: a CONUS NBM record is 1 MB, so cut a small subgrid fixture as for the other GRIB fixtures).
- The coverage table (`NbmCoverageData`) regenerated with the JFWPRB hours.
- An emulator check: pick a combination, pan, loop 24 hours, read-out at a tap.

### Effort (rough)
- Core section 2 reader and fixture: about half a day. `qmd` listing, index and range fetch: about half a day (the machinery exists for `core`). Family, folds, palette, notes, tests: about a day. **About two days for JFWPRB.**
- SPC Day 3-8 fire layer: about a day (the Day 1-2 version exists; the Day 3-8 service layers are not checked).
- Ventilation rate and the Fire group: about half a day, GeoTIFFs only.

## Not checked (do before building)
- Whether the GeoTIFF bucket really lacks JFWPRB (only seen absent in a field-name survey, not by listing all folders again).
- The unit of the wind numbers (m/s inferred) and whether "RH" is 2 m.
- Whether SPC's Day 3-8 fire outlook uses NBM (SPC's own discussions mention ensemble guidance only).
- The GRIB `qmd` spans between the sampled hours, and for the 00, 06 and 18Z runs.
- Any wording from NWS about how JFWPRB is meant to be used (the VLab pages returned an access error).
- The Fire Weather Program's Day 3-8 verification of NBM guidance (not found).

## Other GRIB-only fields seen while looking (not fire, noted so they are not lost)
`ELLINX` (400-300 mb, unknown meaning), `FRZSPR` (freezing spray), `PWTHER` (present weather), `THUNC` (thunderstorm coverage? the GeoTIFF `tstmcoverage` may be the same), `DIST` (not identified), significant wave height `HTSGW` in the `qmd` files with 33 records (the GeoTIFF bucket has no matching field in the survey; the ocean domain has no page), `SNOD` snow depth. The GeoTIFF bucket has fields the picker does not show: `cwasp` with percentiles and probabilities, `spctor4hr`/`spchail4hr`/`spcwind4hr` and the 24 h versions (they end before f60), `lowlevelturbulence`, `wbgt`, `tstmcoverage`, `cdcb`.
