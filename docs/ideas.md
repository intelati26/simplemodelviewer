# Ideas

A running list, so an idea survives a crash or a closed session. One or two lines each; a longer sketch gets its own file and a link.

## Combine pages

- **MRMS + Analysis** into one "now" page. Analysis has 12 surface fields (temperature, dewpoint, humidity, wind, gust, pressure, visibility, ceiling, cloud and more), the last 6 hours every 15 minutes, and hourly history; MRMS already draws some of the same analysis under the radar (temperature fill; temperature, dewpoint and humidity lines).
  - Step 1 (built): MRMS' surface fill can be any analysis field, not only temperature, and wind or gust barbs go over the radar. Not on the globe yet (the barbs).
  - Step 2 (built): the Analysis fields are a group in the MRMS product picker (an analysis field as the main picture, radar as an overlay), with history in the Loop menu (24 hours to 30 days, picked dates; radar from the AWS bucket). Radar older than late 2020 would need another source (IEM images); not wanted for now.
  - Step 3 (done 2026-12-04): the Analysis page is removed; its shared code and setting names stay, and a link to it opens the radar page. The checks below were made before removing it.
    - On the radar page now (tested): the 12 fields as a group, hourly history from 2013 and the picked dates, the 6-hour loop (Loop menu), the source on the Valid line, the T / Td / RH buttons (colored: they are the line key), the time picker (wheels for year, month, day and hour; a time with no file says so and shows the closest), the arrows stepping among the 12 fields, the Analysis page's line and second-pane choices taken over once, compare of two fields, the globe, a shared picture with its key.
    - Done 2026-12-03: analysis loops download ahead; a time with no analysis says "no file" (header and middle of the page), a loop passes over it and a loop video leaves it out; Loop > Pick dates stops at the radar archive's start for radar products (not opened on screen).
    - Checked 2026-12-03 on the emulator: an analysis field redraws sharply when zoomed in; its loop video is right; sharpness is about the Analysis page's (slightly more stepped edges). The missing time was tested with a build that faked one.
    - Checked again 2026-12-04 (code, and an analysis temperature field on the emulator): nothing missing found.
    - Differences to know about, not gaps: the radar page opens on radar; by default a radar loop is 30 scans (1 hour) and an analysis field's is 3 hours (Analysis: 6); temperatures follow the unit setting; the Contours setting does not draw the field's own lines (the buttons do); the same 6 MB messages are shared through one disk cache, so a field and its lines are not downloaded twice.
  - **MRMS time picker** (built: tap "Valid at ..." under the title), like the NSSL viewer's (not a list): UTC year, month, day, hour and minute fields, the minutes snapping to the product's scan interval, step buttons beside them (2 min, 4 min, 10 min, 30 min, 1 hr, 6 hr, 1 dy), "Current Time" and an auto-update tick. In the app: opens the scan nearest the time picked (archive back to 2020-10-14; analysis fields every 15 min, hourly further back), and the steps move by that size.
  - **Loop spacing switch** (built 2026-12-04): a header chip on the radar page, 2m (every scan) or 15m (the analysis times, 6 hours). Not offered with an analysis field as the main picture, or in history.
  - Cheaper alternative: keep both pages and add "same time" hop buttons, as between GFS and REFS.
- **Overview + Outlook**, the same way ([sketch](overview-outlook-merge.md)). Compared in the code 2026-12-03 (not on the emulator). Steps 1 (the Alerts tab; in 0.5.6), 2 (the day tabs) and 3 (Days 4-8) of the sketch are built; 4 (removing Outlook) was built 2026-12-09: the page is gone from the menus, the Today page's links and a saved or requested `outlook` page open the Overview (links on its Day 1 tab). Days 4 to 8 are SPC's twice-daily product since early December 2026 (about 10Z, a new window, and about 21Z, an update of it; the archive knows both).
  - Both: the SPC categorical risk and WPC excessive rain, Days 1 to 3.
  - Only Overview: the Now tab (warnings, watches, discussions, statements), NWS hazard products on the day tabs, SPC fire weather, REFS max gust, region picker, tap a risk area to zoom, alert list with Radar links, heights and winds, rereading every 3 minutes.
  - Only Outlook (must be kept): Days 4 to 8; tornado, wind, hail and severe-chance maps (Overview gives only the highest chance as text); tap a point for its risk; the "Your places" line; issued and valid times; the forecasters' discussion; the excessive-rain explainer.
  - Shape: Overview as the base, tabs Now, Day 1 to 3 and Days 4–8, the outlook kinds as chips on a day tab, places line and discussion under the map. Days 4 to 8 have only the outlook.
  - **Convective + rainfall together** (floated 2026-12-09; built the same day on the Days 4-8 tab only: dotted blue outlines on the severe-chance map for Days 4 and 5, a legend entry, "· rain" under the day in the strip; not on Days 1-3): keep SPC's solid fill colors and draw the WPC excessive rain areas on top as dotted blue outlines, so one map shows both. Days 4-5 only for rain. Needs a dashed stroke, a legend entry for the dotted line, and the strip of small maps showing both; the Rain button would then be for the rain text and a rain-only map.
  - Days 4 to 8 perhaps as one tab, not five (floated 2026-12-03); a similar idea for the place page (Today: built, one Days 4–8 card).
  - To settle: what a map tap does (zoom to the area, or read the point). Today's links to the outlook need to open the Day 1 tab. Outlook is nationwide only, so its places line and maps must also work with a region picked.
- **Overview's Now list: sort and group by region or hazard, in collapsing lists** (floated 2026-12-03; built the same day, the tab is now "Alerts"). Group by hazard or region, with severity inside each group (not a grouping of its own). Today: five fixed severity groups, always open, at most 15 rows each.

- **Days 4-8 card with no risk at the place** (floated 2026-12-04, on hold: no design yet). Perhaps the card for days with no local risk belongs only on Overview, not on Today.

- **Show what is downloading on the map** (floated 2026-12-04): a slow product (the humidity / wind / vorticity stack as a second pane) looks stuck, most of all in the minimal layout. Built for REFS, GFS and NBM (a cover on each map or pane); still open: MRMS and Analysis, progress counts, loading the two panes at once.

- **Preload the frames either side** (floated 2026-12-04): after a frame is shown, read the one back and the one forward at the chosen time step, so the arrows answer at once; at F00, with nothing behind, two steps forward.
  - Built 2026-12-04: REFS, GFS, NBM and the radar page, along the time step, two one way at either end; not on metered data when loops are Wi-Fi only.

- **The basemap as its own layer** (floated 2026-12-04), at least for the regional views: drawn once for a region and size, kept, and laid over each frame, instead of baked into every picture. Half there: the renderer can draw the field and the lines apart (the compare uses it); contours and barbs would need to stay above the basemap. The aim (owner): see the basemap and lines at once while a product loads, instead of a spinner. Measured 2026-12-04 on the emulator: a region basemap is about 1 MB and draws in 7-40 ms (CONUS 6 MB, 75-130 ms); the wind stack takes 0.85-1.2 s to render after about 2 s of loading. So draw it when needed; no cache of all regions is called for.
  - Built 2026-12-04: only the bare map standing in (first picture and region changes; REFS, GFS, NBM, radar). The layers are not split.

- **Render time** (measured 2026-12-04, x86 emulator, alpha build, wind stack over dewpoint): the alpha build compiles the native drawing code without optimization (beta uses -O2); with -O2 the color raster halves (Midwest 590 to about 250 ms; whole frame about 1000 to 600 ms). Vorticity (a setting, in Kotlin) costs 200-300 ms, CONUS height contours about 200 ms; lines and barbs are small.
  - Done 2026-12-04: the alpha build now compiles the native code with -O2. Vorticity and CONUS contours are as before.
  - Target (owner, 2026-12-04): the CONUS wind stack with vorticity in about 1/3 s; the rest follows. Candidates: threads for the flat color raster (only the globe has them), vorticity in the native code, height contours from every few cells at CONUS scale, the layers worked out side by side.
  - Done 2026-12-04, not yet pushed: threads for the flat color raster; REFS CONUS height contours from every third cell. Picture, median ms on the emulator, before and after: REFS wind stack + vorticity 598 / 401; analysis temperature + Td lines 1439 / 1171; GFS 500 mb 212 / 195; GFS CAPE 173 / 150; NBM temperature 1046 / 935; NBM gust 137 / 105.
  - Done 2026-12-04, not yet pushed: lines of a second field on a grid over 1200 cells across (the radar page's T / Td / RH) from 3 x 3 block means. Analysis temperature + Td picture 1226 / about 455 ms (target 500), the lines 1055 / 300. 
  - Done 2026-12-04, not yet pushed: analysis step with preload, tap to finished map, about 3.6 / 2.4-2.5 s: surface temperature and dewpoint decoded beside the main field (alone it saved little) and reprojection on several threads. A product's own contour lines on grids over 1200 cells across are also from every third cell (NBM temperature picture 918 / 335-344 ms). Still: the three draws a step; preloading decoded fields.
  - Done 2026-12-04, not yet pushed: analysis steps tap to finished map about 2.4 / 0.34 s on the emulator (temperature with dewpoint lines, and humidity). Preload decodes the neighboring analysis frames, traces their lines and reads their warnings (not with data saver on). Only once preload has had a few seconds.
  - Found and fixed 2026-12-04: the warnings archive refuses more than two types in a request (HTTP 422), so past times showed no warnings.
  - Done 2026-12-04, not yet pushed: radar frames with analysis layers are prepared too (tap to finished map 1.9 s / 487 ms). Java heap about 415 MB of the emulator's 576 in that test: check before release.
  - Idea (owner asked 2026-12-04: can preparation cover everything?): draw the neighboring frames' pictures ahead and keep them, through each page's own draw path; a step is then a swap. About 25 MB a CONUS picture; the key must hold everything that changes the picture.
  - Done 2026-12-04, not yet pushed: the resampling of one grid onto another keeps its cell mapping per pair of grids, and works it out by projecting every 8th cell (output identical). This, not the file decoding (about 30 ms for 3.7 million cells), was the cost of every surface field. With files downloaded and nothing prepared ahead, tap to finished map: analysis temperature + Td 2.4 s / about 0.65 s, radar with analysis layers 1.9 s / 0.9 s.
  - Idea (owner): smaller value types. Fields are 4-byte floats in memory; int16 would halve memory but saves little time now that the mapping is kept.
  - Globe and polar views, done 2026-12-05: every 8th pixel is projected and the rest filled in, with the limb, poles, seam and grid edges projected exactly. On 4 cores of the computer, zoomed in went from about 45-60 to 12-20 ms, the world grid about 25-50 to 14-20 ms; off-grid views about 1-4 ms slower; only color shades differ.
  - Done 2026-12-05: globe and polar contour lines are kept as directions on the sphere, so projecting them takes no trig (emulator, GFS globe: 100-170 to 11-20 ms; the whole picture 280 to 170 ms median).
  - Next for the globe: barbs (about 50 ms) and drawing the contour lines (25-35 ms).
  - Noticed 2026-12-05: a one-cell gap shows along the date line on the GFS globe / polar colors (the world grid's last column is not joined to its first).
  - Next: vorticity in the native code (about 145 ms of the stack).
- **Time step label** (floated 2026-12-04): "Step 1 h" misleads where the frames are not an hour apart (24-h products, the later GFS and NBM hours).
  - Done 2026-12-04: "Every frame" where the step passes over nothing.

## Overlays

- **Regional / globe parity** (2026-12-05): left over: the globe has no two-pane compare (turning it on goes to the nearest region); warnings and storm arrows show over a rainfall-since total on the globe but not on the regional map; smooth rainfall drawing is only on the globe. Done the same day: zoom about the fingers, hold-and-drag read-out, 1 km overlays when zoomed, frames made ready ahead, rainfall since a time, color keys and notes.

- **Storm motion on the radar page** (asked and built 2026-12-05): arrows from the storm objects of NOAA's MRMS ProbSevere JSON. Left: speed on tap; wX's per-radar Level III tracks (NexradLevel3StormInfo) are not used.

- **REFS hazards as one product each, with the window as a selection** (floated 2026-12-04): Thunder (1 h, 4 h, rest of the convective day), Tornado, Wind and Hail (4 h, 24 h), instead of nine list entries. The data has no 1-hour tornado / wind / hail and no 24-hour thunder, and no lightning-flash count. Added the same day: one "Day" slot holds the 24 h files and the rest-of-convective-day thunder (the map still says the real span); the thunder files as overlays, as the widget draws them, on the REFS page too.
  - Built 2026-12-04: four entries with 1 h / 4 h / Day chips (only the windows the run has; all four runs have the 24-hour files), and an Overlay chip on the REFS page for any one of them as lines.
- **Rain / snow / sleet on the radar page and the widget** (floated 2026-12-03; [two sketches](precip-type.md), [architecture](precip-type-architecture.md)). Built: Winter mode on the radar page with MRMS rain / snow / hail. Next: GFS ice hatching, the NBM suggestion, the widget. MRMS PrecipFlag has rain, snow and hail only; sleet and freezing rain need a model's type (GFS, NBM).
- **A general REFS overlay** (floated 2026-12-03). First version built: the radar page, Overlays > REFS guidance (thunder 1 h / 4 h / rest of the convective day; GREFS tornado, wind and hail 4 h / 24 h), labeled contours from the newest run with the scan's time, in exports and on the globe. Still open: the REFS neighborhood probabilities (reflectivity, updraft helicity and the like), the other pages, more than one at a time.

## Now / location page

- **A "ladder" of decision cards for one place** (floated 2026-12-03). Built: a "Now" card on top of Today, closed to one summary from a decision tree (warning, lightning within 20 km, clearing within 30 minutes, 1-hour thunder 10%, watch or rest-of-day 40%), opening to the steps and evidence. Still open: arrival time, flood clearing from observed water, a held all-clear after a warning expires, overnight wake (the drafts are kept outside this repository).

## Open from earlier work

- Compare panes: numbered 1 and 2, and the product pickers choose which pane the product goes into (built).
- Forecast graph: the card and the widget set up separately ([sketch](forecast-graph-settings.md)).
- MRMS temperature bar: range lines for dewpoint and relative humidity too.
- Settings: shorter explanations in Display.
- Model pages: the one-line time bar of the MRMS page.

## Parked

- GLM total lightning (a new file format to read; the MRMS strikes are cloud-to-ground only).
- mPING reports (waiting on a key).
- [NOMADS SPC products](nomads-spc-post.md).
- A [stable release channel](update-channels.md).

## Zoomed redraw: next steps
- Pixels already chosen: at a given zoom, draw the radar once over an area wider than the screen and only move it on a pan (no redraw until the zoom or scan changes). The cost is bitmap memory: 3 x 3 screens at full resolution is about 90 MB, so it would be at a lower resolution or a smaller margin.
- Globe: the same order as the flat maps (product, then lines, then underlay) as separate layers; it still draws one whole picture, coarse then full.
- GFS and regional REFS stay soft or get no redraw when zoomed in very far (the redraw's pixels-per-cell limit).

## SPC storm reports as an overlay
- Feed: https://www.spc.noaa.gov/climo/reports/today_filtered.csv (also today.csv unfiltered, yesterday and YYMMDD_rpts files). One CSV with three sections: tornado (F scale), wind (speed, mph) and hail (size, hundredths of an inch), each with UTC time (HHMM), place, county, state, lat, lon, comment and office. The day runs 12Z to 12Z.
- As an overlay on the radar and globe: marks by type, shown up to the frame's time, tap for the comment. Not built.

## Cities and roads (from wX)
- wX has them under app/src/main/res/raw: hwv4 (highways, 3.3 MB), hwv4ext (more, 3.0 MB), cityall.txt (1.2 MB), also lakesv3. Same project and license the state and county lines already come from.
- Wanted in the underlay layer (drawn in the redraw's last step). Not built.
- Owner (Dec 2026): show storm reports like mPING reports would be, as icons by type. Roads under warnings, text and lines; cities possibly over everything.

## Reports, highways and cities: built Dec 2026, what is left
- On the radar page (flat map and globe), under "Reports and places" in Overlays. Left: they are not in shared pictures or loops exported, nor on rainfall totals or the forecast pages; city names are drawn over storm arrows and lightning contours; mPING reports could use the same marks.

## Highways follow wX (Dec 2026)
- Plain gray (135,135,135), same weight as the other lines, only when the picture is about 900 km across or less (wX: zoom over 0.45).
- Not brought over: wX's extended highways (hwv4ext, off by default there, only under about 135 km across), and its gate for city names (about 800 km).

## Map lines: where the time went (Dec 2026)
- Measured on the emulator: drawing a layer's lines 5 ms, culling to the screen 2 ms; projecting onto a new MRMS window grid about 300 ms (roads 130-200 ms), now 0-1 ms (scaled and shifted from a kept full projection, see MapLines.shifted).
- The bitmap path still draws lines as pixels, so they stretch thick when pinched. wX draws them on the GPU (one buffer per layer, the view matrix does the zoom). A GL layer under the map, with radar, text and stations staying bitmaps, is the real fix: not built.

## One engine, then GL (Dec 2026)
- Owner: no more work on the "bulging" while panning (the stretched overview under a drag) before the OpenGL layer and one render engine; the beta's ballooning stays until then.
- Step 1, in progress: the zoomed redraw of MRMS, REFS, NBM and GFS goes through shared pieces in DetailRender.kt (DetailScheduler, widenedViewport, DETAIL_MARGIN, DetailStages). Still separate: each family's drawing of a window, MapRenderer (flat) and GlobeRenderer (globe) as two bitmap paths.
- Step 2: a GL layer (wX style: line buffers projected once, view matrix does zoom and pan) under the bitmap field, plugged in at that one place; then globe and flat share it.
- Owner decision: the GPU layer is Vulkan (wX's principles: buffers once, view matrix for zoom and pan). Needs checking: emulator Vulkan support (verification), devices at minSdk 26 with only Vulkan 1.0, the NDK's Vulkan headers and shaderc (both in the installed NDKs), and a small interface (upload buffers, draw with a matrix) kept apart from the app's pages.
- GL/Vulkan plan: see docs/vulkan-plan.md (owner chose Vulkan, wX principles).
- City labels, bigger cities always (Dec 2026): a bigger city is always labeled. Where its full name (Springfield) has no room, its airport station ID (KSGF) goes there instead, being shorter, so a smaller neighbor (Licking, Bolivar) never shows in its place; the same for Branson (the ID is KBBG; owner wrote KBBB, check against the station list). Needs a city-to-station mapping, for example the nearest station in the app's own list; not built.
- Rivers and lakes in blue (Dec 2026, owner asked "Rivers blue?"): the basemap has no hydrography today (only the `mx`, `ca`, `county`, `statev2` and `roads` line files), so rivers and lake shores would be a new thin blue line layer (one more asset file, one more GPU line layer drawn under the state borders, population/zoom gated like the roads). Not built; what the owner meant is not yet confirmed.

## Persistent location marker (Dec 2026, owner asked)
- Owner: a marker that stays on every map, the way other weather apps do it: a plain dot for a saved place, a dot inside a circle for the GPS position.
- Fit: the places are in PlacesStore (saved places, plus the Today page's current one) and LiveLocation gives the GPS fix; the GPU map already has anchored layers (a mark keeps one size on screen at every zoom), so each marker is a small anchored layer per page (MRMS, NBM, REFS, GFS, flat only), no bitmap work. The GPS circle could widen to the fix's accuracy radius (screen-size minimum). Needs the location permission only for the GPS one; per the owner's earlier decision nothing here alerts on location, it only draws.
- Open: which saved places show (all, favorites, or just the one the Today page uses), a setting to turn each off, and whether a tap on the marker names it.
- Built (Dec 2026): `LocationMarks` (master switch, saved places, GPS, "in exports", all in Settings and in the settings backup as `loc_marks*`); the GPU draws them as anchored layers on MRMS, NBM, REFS and GFS (`GpuMapEngine.markLayers`), exports draw them with `MapRenderer` when the export check is on. Not done: the bitmap fallback map (GPU off or failed) shows none; no accuracy radius for the GPS circle; no tap on a marker.

## Logging, apart from crash dumps (Dec 2026, owner: "another project in itself")
- Owner: logging for what is not a crash (a stale page, a stuck load, a GPU that gave up, a download that stalled) is a project of its own, separate from crash dumps. Not started.
- Starting points when it is: the Timings object (on screen, and to logcat with the "+ Logcat" mode) already records stage times, and `AppContainer.gpuFallbackReason` keeps why the GPU gave up; neither survives a restart. What is missing is a small on-phone event log (what loaded, what failed, what was skipped, with times) that Settings could show or share, kept private like the rest.

## 850 mb heights on MRMS and the widget (Dec 2026, owner asked)
- Owner: "a 850 heights for the mrms/widget", with "wind/wind coming" (the 850 mb wind, to be described by the owner). Not started.
- Starting points: the REFS/GFS wind products already carry a height plane per level (contours via the GPU height lines), and the MRMS page already takes an RTMA surface layer (Barbs / lines) the same way an upper-air layer could be added; which source gives 850 mb on the MRMS grid (a GFS/RAP analysis) and what the widget shows are open.
- Built (Dec 2026): a REFS 850 mb height line switch on the MRMS Surface menu (brown, every 3 dam, same hour/lookup as the 500 mb lines; `mrms_under_z850`, in the backup), and on the radar widget when it is on. The 850 mb wind is still to come.

## Animated wind particles instead of streamlines or barbs (Dec 2026, owner floated mapbox/webgl-wind)
- Owner: https://github.com/mapbox/webgl-wind as an alternative to the streamlines and the barbs. Not started.
- How it works (that project): the wind is one texture (u and v in two channels); thousands of particles live in a state texture (their position), each frame a shader moves every particle along the wind there and respawns some at random, and they are drawn as points into a screen texture that is faded a little each frame, so each leaves a trail. Two textures swap (ping-pong); no CPU work per frame.
- Fit: `GpuMapView` is GL ES 3.0 and already uploads float value textures, so the wind field is there (the REFS/GFS color plane's u and v planes, the RTMA wind). Needs: a float color-attachment (EXT_color_buffer_float, to check on the Pixel) or transform feedback for the particle state; a continuous render loop only while the layer is on (battery: a frame cap, off when the page pauses); a zoom/pan that resets the trails; export draws one still frame or none.
- Open: an extra choice beside Barbs and Streamlines (not a replacement); the speed color of the trails; whether it also suits the globe.
- Owner (Dec 2026): start the wind particles with RRFS (the REFS wind the app already reads), and also wants the **hourly RRFS and HRRR runs** to view (today the REFS page has only SPC's ensemble runs). That is a new data source, not a layer: see docs/grib-companion-scope.md (HRRR / RRFS fields over `.idx` byte ranges, M2 about 3 weeks; HRRR on `noaa-hrrr-bdp-pds`, the grid is the same Lambert as REFS) and docs/nomads-spc-post.md (the rrfsd and sfcoa-hrrr feeds are NetCDF, skipped). The GRIB reader the RTMA analysis uses is the starting point.
- Hourly runs spike (2026-12-09, owner chose "hourly HRRR/RRFS runs" first): **HRRR works with what is there.** The AWS bucket `noaa-hrrr-bdp-pds` lists with S3 (`?list-type=2&prefix=hrrr.YYYYMMDD/conus/hrrr.tHHz.wrfsfcf`), has a `.idx` per file, and a real 2 m temperature message (f06, 3.97 MB) decodes with the app's own GRIB reader (Lambert 3.30, packing 5.3: 1799 x 1059, 3 km, 38.5 N, 97.5 W, 251 to 301 K). Built so far: `shared/.../Hrrr.kt` (run and file names, listing, field catalog with units, `HrrrRepository` for runs, hours and one field by byte range) with `HrrrTest`. Not built: the page (run and hour pickers, field list, map, loop; the NBM page is the pattern), the HRRR grid's geography (the core takes the grid from the message). Runs at 00/06/12/18Z go to 48 h, the others to 18 h. **RRFS has no operational files on AWS** (the `noaa-rrfs-pds` bucket holds only `retro_output_final/`), so RRFS waits for NOMADS or a bucket to appear; check again later.
- RRFS found (2026-12-09, owner pointed to it): the operational bucket is **`noaa-rrfs-ops-pds`** (not `-para`; `noaa-rrfs-pds` is the old prototype and stops). Folders `rrfs.YYYYMMDD/HH/` (also `refs.`, `rrfsens.`, `firewx.`), files `rrfs.tHHz.2dfld.3km.fNNN.conus.grib2` with an `.idx` each (also `.13km.fNNN.na`, `.2p5km` hi/pr, `.3km` ak, `subh` sub-hourly). The **3 km CONUS file is on exactly HRRR's grid** (Lambert 38.5 N, 97.5 W, 1799 x 1059, templates 3.30 and 5.3) and a real 2 m temperature message (1.7 MB) decodes with the app's reader. Runs: 00/06/12/18Z have 85 hours (0 to 84), the 03Z run 19 (0 to 18); the other hours are still to be checked (07Z had no 3 km CONUS files on 2026-12-09). Index words differ a little from HRRR's (reflectivity level "entire atmosphere (considered as a single layer)"); the hour's rain is "2-3 hour acc fcst" in both. Next: make `Hrrr.kt` model-generic (HRRR and RRFS: bucket, file name, hours per run, field words) before the page.
- Hourly runs, RRFS hours checked (2026-12-09, random hour 17Z of 12-08 and 01, 02, 04, 09, 15, 21, 22): only RRFS runs at 00, 03, 06, 09, 12, 15, 18 and 21Z write the hourly `2dfld.3km.fNNN.conus` files (00/06/12/18Z to 84 h, the others to 18 h); every other hour's run writes only the `subh` files (f001 to f018, four 15-minute steps each; the full-hour step has the same index words as an hourly file, but only the total rain since the start, not the hour's). Built: `Hourly.kt` (was `Hrrr.kt`) is now model-generic (`HourlyModel` HRRR / RRFS, `HourlyRun`, `HourlyFields.of(model)`, `HourlyRepository`), tested on real index lines of both.
- Hourly runs, the product list (2026-12-09, owner: the f01 to f18 files, and "generally the GFS product listing"): the page's hours are 1 to 18 (`HourlyRun.viewLeads`) and its products are the GFS page's surface list (`HourlyCatalog`: the same ids, titles, colors and conversions from `GfsCatalog.surface`, with the HRRR and RRFS index words, plus the gust). Both models' files have those messages (2 m temperature and dewpoint, sea level pressure, precipitable water, the hour's rain and the total, snow depth, surface / mixed-layer / most-unstable CAPE and CIN, reflectivity, precipitation type). "Heights and winds" come from the pressure-level files, not built yet: HRRR `wrfprsf` (every run) and RRFS `prslev.3km.fNNN.conus` (a real 500 mb height decodes on the same grid: 45 levels, 2 to 1000 mb) - but **only for the RRFS runs that write the hourly files** (00, 03, 06 ... 21Z); the off-hour RRFS runs (sub-hourly files only) have no pressure fields (checked on 17Z, 2026-12-09). An earlier note here said RRFS had no pressure levels: that came from a listing cut at 1000 keys.
- Owner decision (2026-12-09): on the hourly-runs page, Heights and winds are hidden for the off-hour RRFS runs (no pressure files, `HourlyRun.hasPressureFiles` false), for now; borrowing the nearest older main run's pressure fields is a later option.
- Built (2026-12-09): the HRRR/RRFS page (`HourlyViewModel`, `HourlyScreen`, page "hourly", Advanced mode): model chips, product list, run menu (off-hour RRFS marked 'surface only'), hours 1 to 18 with a slider, tap read-out, legend, Now (asks the server again). Checked on the emulator: HRRR 11Z and RRFS 11Z (a sub-hourly-file run) both draw 2 m temperature. Not yet: loop/play, compare, globe, GPU map, sectors, share, Heights and winds, markers, settings.
- Built (2026-12-09, owner: 'composite+helicity'): the hourly page's list gains Composite Reflectivity + Updraft Helicity (the reflectivity with the 2-5 km updraft helicity as lines of 50 and 100 over it), Updraft Helicity 2-5 km and 0-3 km (the last hour's maximum), and Storm-Relative Helicity 0-3 and 0-1 km. A real HRRR MXUPHL / HLCY and an RRFS UPHL message decode. An RRFS run with only sub-hourly files has no hour maximum and no HLCY: its 2-5 km updraft helicity is UPHL (the value at the hour), and the 0-3 km and storm-relative products are left out of its list (`HourlyCatalog.products(run)`). Not looked at on the emulator (nothing rotating in the data today).
