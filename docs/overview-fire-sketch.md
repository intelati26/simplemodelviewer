# Overview: Fire as a map choice (sketch 2026-12-20; **Stage 1 built 2026-12-20**, see the end of this file)

Owner: "Fire is another pillar I forgot" (after the Map menu showed Both / Convective / Rainfall / Winter). Written from `Overview.kt` as it stands and the findings in [nbm-fire-weather.md](nbm-fire-weather.md).

## Where it sits
The Map menu (`MapMode`: Both, Convective, Rain, Winter; the Overview's day tabs Today, Tomorrow, Day 3, and the Days 4-8 tab) gets a fifth entry, **Fire**. Like Winter, it is a mode that stands alone: **Both stays convective plus rain**; the All chip on a day already draws the fire outlook of Days 1 and 2 with everything else (that exists: `loadForecast` draws `listOfNotNull(wssi, cat, ero, fire)`).

```
 Today | Tomorrow | Day 3 | Days 4-8
 [Map: Fire v] [Shading: NBM wind + low RH v] [All] [Winds + low humidity] [Dry thunderstorms]
 Issued Sun 2155Z  ·  valid Tue 12Z to Wed 12Z
 +--------------------------------------------+
 |  CONUS map: SPC areas as outlines, shading |
 |  under them, Red Flag Warnings on Day 1-2  |
 +--------------------------------------------+
 key:  Critical / Extremely critical  ·  Dry thunderstorms  ·  shading scale
 Your places:  Home: none · Cabin: critical (Day 3)
 SPC's words (fire weather discussion)
```

## What each tab shows in Fire mode

| Tab | Outlines (SPC) | Warnings | Shading choices (under the outlines) |
|---|---|---|---|
| Today, Tomorrow | Day 1 / 2: Elevated, Critical, Extremely critical; dry thunderstorms isolated / scattered (already read: `FireOutlook.layers`, service layers 1, 2 and 4, 5) | **Red Flag Warnings and Fire Weather Watches** (already in the alert groups, "Fire weather"; draw as outlines in this mode) | REFS wind and humidity chance, REFS Fosberg, NBM wind and humidity chance, none |
| Day 3 | Day 3 "Winds and Low Humidity" (40% and 70%) and "Dry Thunderstorm" (layers 8 and 7) | Fire Weather Watches, if any | as above (REFS only to hour 60: the first half of Day 3 for a 12Z run, none for 00Z), NBM |
| Days 4-8 | Days 4 to 8 the same way (layers 10 and 11 for Day 4, up to 22 and 23 for Day 8) | none | **NBM only**; Fosberg from NBM |

Day 3-8 layers are **probabilistic** (40% and 70% critical; dry thunderstorms 10% and 40%) where Days 1 and 2 are **categorical** (5, 8, 10): the key and the tap read-out name them as SPC does ("40% chance of critical fire weather"), not as a risk level.

## Shading choices (a Fire list under the same Shading menu; the convective list stays as it is)
1. **NBM: wind or gusts with low humidity** (JFWPRB; one combination at a time, default humidity 25% or less with wind 15 mph or more, the line under the map says so). The only choice for Days 4 to 8 and the only whole-CONUS one for Day 3's second half.
2. **REFS: wind and humidity chance** (the Zarr's `rh2m_s10m_prob_t<RH>_t><wind>` arrays, already in the REFS page's "Wind and Humidity Probability" fold; default 20% / 15 mph), Days 1 to 3's first 60 hours.
3. **Fosberg index** (REFS `fosberg_prob_t>075` for Days 1-3; NBM `fosindx` beyond).
4. None.

### The one real design question: a day, not an hour
The Overview's shadings are **day** products (REFS 24 h maximum gust, NBM 24 h chances). JFWPRB and the REFS probabilities are **instantaneous by the hour**. Options, in cost order:
- **A.** the **peak-heating hour** of the day (21Z): one record, about 1 MB for NBM; says "at 3 pm Mountain time" and is wrong at the coast edges. Recommended for a first version, named on the screen ("Chance at 21Z").
- **B.** the **highest of 18Z, 21Z and 00Z** per cell: three records, about 3 MB for NBM; closer to "the afternoon".
- **C.** the highest of every hour of the day: 24 records, **about 24 MB** for NBM; too heavy for a phone, and REFS (about 4 KB a record, nearly empty) would be cheap but is not the bottleneck.
The emulator is a low-end phone: A or B only.

## What is new code, what is reuse
- **Reuse:** the mode menu, chips, legend, key, tap read-out, places list, alert groups, the underlay machinery (`Shading`, `GustUnderlay`/`MlUnderlay` pattern), the REFS Zarr readers and the REFS palette `rh2m_s10m_prob_t<020_t>015` (`SpcColormaps.kt`).
- **New, small:** `MapMode.Fire`; `FireOutlook.layers(day)` extended to Days 3 to 8 (layer numbers in the table; **the Day 3-8 layers' properties differ: `dn` 40 / 70 for the winds layers; `dn` 0 "Probability Too Low" (it came with a polygon) is an empty day**, where Days 1-2 return a feature without geometry for an empty day); the key and read-out wording for probabilities; the fire alerts drawn as outlines in this mode; Fire entries in the shading list; the line under the map for each shading.
- **New, medium:** the **REFS daily fire shading** (one array read at the chosen hour, like the REFS gust one) and the **SPC fire discussion** text (not checked: the product address and the format; SPC publishes a Day 1-2 and a Day 3-8 fire weather discussion).
- **New, large:** **NBM JFWPRB** (GRIB `qmd` reader: file listing and index per run, the record's label from section 2, one range fetch; core change for section 2): about two days, see [nbm-fire-weather.md](nbm-fire-weather.md).

## Staging (each stage usable alone)
1. **Fire mode with SPC's outlines only** (Days 1 to 8 layers, Red Flag Warnings and Fire Weather Watches as outlines, places, key, tap read-out). About a day, no new data reader. The Day 3 view is already worth having: SPC's call beside nothing else. **Open question:** the Day 3-8 layers' exact fields need a look at a live non-empty day (today's Day 3 has one 40% "Winds and Low Humidity" polygon; the category layers 6, 9, 12 ... returned no features in a quick query).
2. **REFS shading** (Days 1 to 3): about half a day.
3. **NBM JFWPRB shading** (Days 1 to 8): about two days.
4. **SPC's fire discussion text**, then the **Day 3 "weather only" guidance snapshot** (REFS 12Z hours 48-60 and NBM against SPC's call at 2155Z, with the caution that fuels are not included): later.

## Restraint check
It adds one Map entry and reuses nearly everything, but the NBM stage is a new reader; the owner's preference is to use NBM more rather than add models, and this adds no model. Stage 1 alone answers the pillar. Cut candidates: the Fosberg shading (a niche for the first version), the Day 3 guidance snapshot (a feature of its own; see ideas.md).

## Not checked
- Whether the Map menu should show Fire on the Days 4-8 tab for days above 5 (the menu is hidden there today for Day 6 or later because Rain stops at Day 5; Fire would need it shown).
- The key colors for Day 3-8 probabilities (the service has `stroke` / `fill`? not read).
- Red Flag Warning shapes are county or zone polygons from the alerts API; drawn as outlines they cover entire zones (large in the West).
- Whether the REFS fire arrays reach the Day 2 evening and the Day 3 first half for each run (a 06Z run reaches hour 60 = 18Z of Day 3's start; a 00Z run reaches only the end of Day 2).

## Extended days: CPC alongside SPC (owner floated 2026-12-20: "combine the CPC outlooks too for the extended, days 3-10?")
What CPC offers, checked live 2026-12-20 (NWS map services):
- **6-10 and 8-14 day temperature and precipitation odds** (`outlooks/cpc_6_10_day_outlk`, `cpc_8_14_day_outlk`): **already in the app** (`Cpc.kt`, `OutlookType.CpcTemp` / `CpcPrecip`), with the day arithmetic for 6 to 14.
- **The U.S. Hazards Outlook, days 3-7 and 8-14** (`hazards/cpc_weather_hazards`, layers: 1 and 3 temperature hazards, 4 and 6 precipitation hazards, 7 and 8 wildfire and drought): **not in the app**. One polygon per hazard, **each with its own start and end date** (`label`, `start_date`, `end_date` in epoch milliseconds, so a day view filters the polygons that cover that day). Seen today: 3-7 day: High Winds (5), Frost/Freeze (3), Hazardous Cold (1); Heavy Precipitation (2), Flooding Likely (1), Flooding Occurring or Imminent (1), Severe Weather (2), Heavy Snow (3), Heavy Rain (1); Severe Drought (27 polygons); 8-14 day: High Winds (2), Heavy Precipitation (1), no wildfire or drought area.
- **Fire relevance:** the wildfire and drought layers are the nearest thing to the missing **fuels** ingredient (the app has no fuel dryness source; SPC's fire outlook uses it); High Winds is the other fire-relevant hazard. In winter the wildfire layer is empty and only drought shows.

How it could combine (a sketch, not a decision):
- Rename the Days 4-8 tab **Extended** and make it Days 4 to 14 (or 4 to 10, per the owner's question): SPC for Days 4 to 8 (severe, fire), WPC rain Days 4 and 5, **CPC hazards for Days 3 to 14 filtered to the day on screen**, CPC temperature and precipitation odds for Days 6 to 14. Days 9 to 14 would be CPC-only, which is honest about where the forecasters stop.
- Map entry **Hazards (CPC)** next to Fire; or inside Fire mode the drought and wildfire layers as the "fuels" context under the Day 3-8 fire outlines.
- A hazard that spans several days (a High Winds area valid 23 to 25 Dec) shows on each of those days; the read-out names its dates.
- **Overlap:** CPC's "Severe Weather" polygons are likely SPC's Day 4-8 areas, coordinated; **not checked**, so treat as a possible duplicate and compare on a day with both.
- **Cost:** small: one GeoJSON per layer (thinned geometry like `Cpc.url`), no raster, no new reader; the tab rename and a longer day strip are the UI work.
- **Restraint:** days 9 to 14 are the new reach; the question for the owner is whether a probabilistic-odds map that far out earns its place in an app about convection, rain, winter and fire.

### Decision (owner 2026-12-20): keep Days 4-8, add a separate CPC tab
"Keep the 8 day overview, show a 9-14? (or the closest full CPC product)". So **Days 4-8 stays as it is** and a **sixth tab, "Days 8-14"**, shows **CPC's 8-14 day products as CPC issues them**, not a per-day 9-14 slice: the 8-14 day temperature and precipitation outlooks are one **seven-day mean** forecast (days 8 to 14), so no single day can be cut out of them. Day 8 appears on both tabs (SPC's last day, CPC's first); the tab names say so.
- **Map entries on the tab:** Temperature odds, Precipitation odds (both already readable: `Cpc.url(8, type)`), and **Hazards 8-14** (layers 3, 6 and 8 of `hazards/cpc_weather_hazards`: temperature hazards such as High Winds, precipitation hazards, wildfire and drought), the hazard polygons keeping their own dates in the read-out (a hazard valid 26 and 27 Dec says so). **Hazards 3-7** belong on the Days 4-8 tab as another Map entry (they cover Days 3 to 7).
- **Fire on this tab:** the 8-14 wildfire/drought layer (empty in winter) as the only fire content; no SPC fire outlook exists past Day 8.
- **CPC's 6-10 day** odds overlap both tabs (days 6 to 10); left out of the first version, and the existing model-page overlays keep them.
- **CPC also issues a week 3-4 outlook (days 15 to 28)**: beyond the owner's question; noted, not recommended for an app about convection, rain, winter and fire.
- **Work:** `OVERVIEW_TABS` gains a sixth entry and a second extended constant; the tab reuses the Cpc outlook read and drawing, the legend and tap read-out of the Days 4-8 tab; hazards are one more GeoJSON per layer. About a day for odds plus hazards, most of it the tab wiring.

### Checked 2026-12-20: CPC's "Severe Weather" hazard repeats SPC
Live comparison (CPC hazards layer 4, label "Severe Weather", against SPC's Day 3 and Day 4 files): CPC had two polygons, Tue 22 Dec (lon -99.0 to -89.1, lat 29.2 to 36.9) and Wed 23 Dec (lon -90.8 to -82.2, lat 30.3 to 34.8); SPC's 15% areas for the same days are Day 3 (lon -98.8 to -89.0, lat 29.3 to 37.4) and Day 4 (lon -90.4 to -81.9, lat 29.2 to 34.7): the same shapes to within a few tenths of a degree (SPC's 5% Day 3 area is larger and CPC does not carry it). Days 5 to 8 of SPC were empty and CPC drew nothing for them. **Decision: drop the "Severe Weather" label from the CPC Hazards map entries** (SPC's own files are the source and already on the Overview); keep High Winds, Heavy Precipitation and Rain, Flooding, Heavy Snow, Hazardous Cold, Frost/Freeze, Heat, Drought and Wildfire. One day's comparison only; re-check in a severe season.

### Checked 2026-12-20: CPC's heavy rain areas, against WPC's excessive rainfall outlook
Yes, CPC's Hazards Outlook has them (precipitation layers 4 for 3-7 day and 6 for 8-14 day): labels **Heavy Precipitation**, **Heavy Rain**, **Flooding Likely**, **Flooding Occurring or Imminent** (and Heavy Snow). Live today:
- 3-7 day: Heavy Rain Wed 23 to Fri 25 Dec over the East (lon -92.9 to -67.0, lat 29.0 to 46.2); Heavy Precipitation Tue 22 over the Gulf of Alaska side (lon -164.8 to -130.0, lat 54.4 to 61.6) and Thu 24 over the Pacific Coast (lon -124.7 to -121.2, lat 38.6 to 49.0); Flooding Likely Tue 22 to Thu 24 in Arizona (lon -114.1 to -110.2, lat 32.1 to 36.8); Flooding Occurring or Imminent in central Florida (lon -81.7 to -80.6, lat 27.4 to 29.3).
- 8-14 day: Heavy Precipitation Mon 28 Dec to Fri 1 Jan on the Pacific Coast (lon -124.9 to -119.2, lat 34.4 to 49.0).
- WPC's Excessive Rainfall Outlook (the app's Rainfall mode, Days 1 to 5; read from `exper/eromap/geojson/DayN_Latest.geojson`, fields `dn`, `OUTLOOK`, `VALID_TIME`) for the same days: Day 4 Marginal over the East (lon -88.6 to -72.0, lat 27.7 to 42.7) and Day 5 Marginal over the Northeast (lon -73.7 to -66.7, lat 40.3 to 47.0).
- **Overlap and difference:** for Days 4 and 5 CPC's East "Heavy Rain" and WPC's Marginal areas cover the same region; CPC's is larger, looser and multi-day (it is a hazard, not a flash-flood risk level). CPC adds what WPC does not: the **Pacific Coast and Alaska heavy precipitation**, **river-flood language** (Likely, Occurring or Imminent), and **Days 6 to 14**, where WPC's outlook has ended (Day 5).
- **Use:** in the Rainfall mode, show CPC's rain hazards **from Day 6 on** (and on the Days 8-14 tab); for Days 4 and 5 keep WPC's levels and offer CPC's as a separate Map entry ("Hazards (CPC)") rather than drawing both together.

### Order (owner 2026-12-20): Fire first, then the CPC tab.


## Stage 1 built (2026-12-20)
`MapMode.Fire` ("Fire" in the Map menu) on the day tabs and on Days 4-8, `OutlookType.FireWeather`, `FireOutlook.extendedLayers` / `candidates` / `parseExtended` (shared, tested in `FireOutlookDaysTest`), `loadFire` in `Overview.kt`.
- **Days 1 and 2:** the layers the app already read (categorical and dry thunderstorm). **Days 3 to 8:** SPC's probabilistic layers, titles "40% / 70% chance of critical fire weather" and "10% / 40% chance of dry thunderstorms".
- **The day is found by its valid time, not its number:** the Day 3-8 files are issued at about 2155Z and are a day behind until then, so for the Overview's Day k the app tries SPC's Day k and Day k+1 and keeps the one whose valid time is Day 1's valid time plus k-1 days (seen on the emulator at 11:50Z on 20 Dec: Day 3 is SPC's "Day 4" layers until the afternoon issue). Day 8 shows "not read" until the afternoon issue (SPC's Day 9 does not exist yet).
- **Red Flag Warnings and Fire Weather Watches** of the day are outlined on Days 1 to 3 (seen: Day 3 showed Fire Weather Watches and a Red Flag Warning in Colorado while SPC's Day 3 areas were empty, "Probability Too Low").
- **No shading yet** (Stage 2 and 3): the Shading menu is hidden in Fire mode; the lines under the map keep their fire line and the explainer replaces the convective discussion.
- **Left:** the SPC fire weather discussion text, REFS and NBM shading, the Day 3 guidance snapshot.
- **Seen while testing, fixed in its own commit:** the Days 4-8 strip dated the days from `convectiveDayStart(now)`, which moves at 12Z, while SPC's Day 1 moves at about 06Z; between 06Z and 12Z the strip said "Tue 22" for a day SPC's file said is valid on the 23rd. The strip now counts from the valid time of any outlook it has read.


## Days 8-14 tab built (2026-12-20)
A sixth tab, **Days 8-14** (`WEEK2` in `Overview.kt`), with three views as chips: **Temperature** and **Precipitation** (CPC's 8-14 day odds, read with the existing `OutlookChoice(8, CpcTemp / CpcPrecip)`) and **Hazards** (`CpcHazards` in `Cpc.kt`, shared and tested in `CpcHazardsTest`: layers 3, 6 and 8 of `hazards/cpc_weather_hazards`; "Severe Weather" left out; each area titled with its label and days, "Heavy Precipitation, 28 Dec-1 Jan"; the most serious drawn last). Seen on the emulator on 20 Dec: the odds map with the legend and "Your places"; the hazards view with the Pacific Coast Heavy Precipitation and High Winds areas; a tap reads the point ("equal chances here" or "no hazard area here" where none).
- The period is **as CPC issues it**: issued 19 Dec, valid 27 Dec to 2 Jan (the 8-14 day outlook counts from its issue day), shown in the line under the chips.
- The wildfire/drought layer is read but empty in winter.

## CPC hazards on the Days 4-8 tab built (2026-12-20)
`MapMode.Hazards` ("CPC hazards" in the Map menu, Days 4-8 only; on the day tabs a saved choice shows as Convective): the 3-7 day hazards outlook (layers 1, 4 and 7) **filtered to the date of the day on screen** (a hazard that spans days is on each of them, its days in its name), also in the strip's small maps (the most serious hazard's first word under each day). Day 8 says the 3-7 day outlook does not reach it and points to the Days 8-14 tab. Seen on the emulator on 20 Dec: Frost/Freeze, Severe Drought and Hazardous Cold for Day 4, and "Your places: Norman, OK - Day 4 Severe Drought, 22-26 Dec".


## Fire shading from REFS built (2026-12-20)
Under the Fire map of Today, Tomorrow and (when REFS reaches it) Day 3: SPC REFS's chance of relative humidity under 20% with a 10-m wind over 20 mph (`rh2m_s10m_prob_t<020_t>020`, one frame at 21Z, peak heating, of the day), shaded from 10% in four oranges to dark red, the outlooks and warnings on top (`FireUnderlay` in `Overview.kt`). Seen on the emulator for Tomorrow (22 Dec): the shading lines up with SPC's Elevated area over Colorado and New Mexico and extends over the Four Corners. Day 3 usually says REFS does not reach it (runs go out 60 hours). The other 13 REFS humidity-and-wind thresholds and Fosberg are not used yet; the NBM `JFWPRB` (Stage 3) is what will carry the shading past REFS.
