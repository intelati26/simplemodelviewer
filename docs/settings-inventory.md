# Settings inventory (2026-12-10)

Every choice a user can make that is kept (a preference), where it is set today, and what it applies to. Made for the settings rework ([ideas](ideas.md), "Settings layout rework"). Nothing here is changed yet.

## Where choices are made today

| Place | How it opens | What it holds |
|---|---|---|
| **Settings dialog** (`MainActivity.kt` `SettingsDialog`) | ⋮ → Settings on REFS, GFS, NBM, MRMS, Point and the pages using `SettingsMenuButton` | One long scrolling list: Data, Display, then collapsible Updates, Widgets, Forecast graph colors, Backup, then "Advanced ▾" |
| **Map layers dialog** (`MapFeatures.kt`) | "Map layers: …" line under the map on REFS, GFS, NBM, HRRR/RRFS | Contours, Highways, SPC outlook kind |
| **Overlay tree** (`OverlayTree.kt`) | "Overlays: …" line on the MRMS page | Radar fields, Alerts, SPC/WPC outlook, LightningCast, ProbSevere, Storm motion (+ Check velocity), Surface, REFS guidance, Stations, Reports and places, Rotation, Contours |
| **Color bar popup** (`ColorChoices.kt`, new today) | Tap any color bar | Range shown, colorblind-safe reflectivity (per color scale) |
| **Share dialog** | Share on map pages | Area, size, Save to Photos |
| **Today page** | Header and cards | Simple / Advanced mode, the forecast graph's length, classic colors, gust and thunder lines, the place |
| **Overview page** | Menus on the map | Shading (Gusts / Rain / Wind / None), map mode, area |
| **Page headers** | Chips and menus | Product, area, level, run, loop length, pan lock, history (each page's own, kept per page) |
| **Widget setup** | Adding or reconfiguring a widget | Per widget: place, length, background (graph); area, model, slides (Jet + dew) |
| **Storage dialog** | Settings → Storage and cache → Open… | Cache size, clearing |

## The Settings dialog, item by item

| Section | Choice | Key | Note |
|---|---|---|---|
| Data | Download loops on Wi-Fi only | `wifi_only` | |
| Data | Data saver | `data_saver` | Halves the whole-US map's resolution (memory), not downloads: the name says otherwise |
| Data | Storage and cache → dialog | `cache_mb` | |
| Display | Minimal layout | `minimal_ui` | Map pages only |
| Display | Contour lines | `contours` | **Also** in Map layers and in the MRMS overlay tree |
| Display | 500 mb wind as streamlines | `wind_streamlines` | A map-drawing choice |
| Display | Wind barb spacing | `barb_density` | Map layers says "their spacing is in Settings" (points away) |
| Display | County lines (Auto/Always/Never) | `counties` | A map-drawing choice |
| Display | Units "(MRMS page)" | `u_metric_length`, `u_celsius`, `u_km` | Also read by Today's Now card (°F/°C), so the label is wrong; the model pages keep fixed units |
| Updates | Channel, check, update | `update_checked` | |
| Widgets | Allow background use | (system setting) | |
| Forecast graph colors | Line/bar colors, grid lines, default strength, classic panels | (meteogram color keys) | The graph's other choices live on the Today card |
| Backup | Export / Import, include rain history | | |
| Advanced | Crop regions with NOMADS | `gfs_crop` | GFS data source |
| Developer | Draw maps on the GPU | `gpu_lines_test` | One switch for flat maps and globes since 2026-12-24 (was four) |
| Advanced | Timings (Off / On screen / + Logcat) | `show_timings`, `log_timings` | Developer |
| Advanced | Location markers (+ saved places, GPS, in exports) | `loc_marks*` | A map layer, kept under Advanced |
| Advanced | Use these in exports too | `options_in_export` | A second export switch, apart from "Markers in exports" |
| Advanced | Your email (optional) | `contact_email` | Sent in the User-Agent; also asked once at first start |

## The same choice in more than one place

1. **Contours**: Settings → Display, Map layers, and the MRMS overlay tree (one key, three switches).
2. **Highways**: Map layers and the MRMS overlay tree ("Reports and places").
3. **SPC outlook kind**: Map layers and the MRMS overlay tree.
4. **Exports**: "Use these in exports too" and "Markers in exports" are separate switches in two parts of Advanced; Share has its own size and Save to Photos.

## Choices kept apart from things like them

- Barb spacing, streamlines and county lines are map drawing but sit in Settings, while contours and highways sit in Map layers.
- Location markers are a map layer but sit under Advanced.
- Forecast graph colors are in Settings; the graph's length, classic colors and lines are on the Today card.
- Simple / Advanced mode, which changes the whole app, is set from the Today header and the page menu, not from Settings.
- Developer switches (GPU, timings, NOMADS crop) share Advanced with the user's email.

## Proposed shape (to discuss)

One home per choice, three homes in all:

- **Map layers** (one dialog on every map page; MRMS keeps its radar overlays in the overlay tree and links here for the shared ones): contours, highways, counties, SPC outlook, wind barbs and their spacing, 500 mb streamlines, location markers. "In exports" sits here as one switch covering all of them.
- **Color bar** (tap): range and colors per scale. Already done.
- **Settings**, in titled groups, each collapsed to a one-line summary:
  - *Layout*: Simple / Advanced mode, minimal layout.
  - *Units*: rain, temperature, height, labeled for every page that reads them.
  - *Data and storage*: Wi-Fi-only loops, lower-memory map (renamed from Data saver), storage and cache.
  - *Widgets*: background use, forecast graph colors.
  - *Updates*, *Backup*.
  - *Developer* (collapsed): GPU redraws, timings, NOMADS cropping.
  - *About you*: the optional email.

## Questions for the owner

1. Should map-drawing choices (barbs, counties, streamlines, markers) move out of Settings into Map layers, leaving Settings for non-map choices?
2. Should Simple / Advanced mode move into Settings, as well as or instead of the Today header?
3. Should Data saver be renamed "Lower-memory map", or should it also cut downloads (it doesn't today)?
4. Should the MRMS overlay tree keep its own Contours / Highways / Outlook switches, or link to the shared Map layers?

## Owner's answers (2026-12-10) and what was done

1. **Map choices**: a *Map* folder in Settings for the general map choices. Built: contours, 500 mb streamlines, barb spacing, county lines, location markers (with saved places, GPS, in exports) and "Use these in exports too" moved there from Display and Advanced. Map layers on each page keeps the page's own layers (highways, the SPC outlook).
2. **Simple / Advanced**: built as Settings → Layout → Pages (Simple / Advanced, with what each shows). The button on the Today header is gone; the page menu's "Show all pages" / "Fewer pages" line stays as the shortcut from a page.
3. **Data saver**: investigated (below), then **removed** at the owner's word: anything that saves real data (no read-ahead, shorter loops) costs usability, and caching (Storage → cache size) and Wi-Fi-only loops already cover the rest. Every page now always draws at full resolution; the old preference is cleared at start and an old backup's `dataSaver` is ignored.
4. **MRMS overlay tree**: the owner's "??": the question is explained below.

Groups built (owner: "the groupings can be made"): Layout (pages, minimal layout), Units (the chips only), Map (folder), Data and storage (Wi-Fi-only loops, storage, NOMADS cropping, email), Widgets (background use, forecast graph colors), Updates, Backup, Developer (folder: GPU redraws, timings) in place of "Advanced".

Also fixed: "Units (MRMS page)" now says what reads the units (the radar page and Today's temperature).

### What Simple mode hides

| Where | Hidden in Simple |
|---|---|
| Page menu, Today's "Look closer" | NBM, GFS, HRRR/RRFS and Compare (Simple offers Today, Radar (MRMS), Overview, REFS, Extended) |
| Product pickers (REFS, MRMS) | All but a short list (`SimpleProducts`: 12 REFS, 12 MRMS products, plus favorites and the current one); "All products (n)" shows the rest |
| REFS, MRMS, NBM, GFS pickers | The 1 / 2 pane numbers (the second pane, compare) |
| ⋮ menus on REFS, MRMS (and GFS's More) | Compare / One picture, Swap the two panes, Sounding stations near the crosshair |
| REFS and MRMS footers | The loop range bar, the loop length menu, the loop toggle on the step row |
| MRMS header | The ⇄ flip to the previous product |
| REFS hazard row | The "Overlay ▾" chip (unless an overlay is already on) |
| Overview | The "Heights & winds (REFS, else GFS)" button |
| Pane taps | A tap on pane 2 does not open a compare |

### Data saver: what it does

The name promises less data; it saves **memory and drawing time**, not downloads:

| Page | Effect |
|---|---|
| MRMS (map, globe, detail) | Every other cell in each direction (`mrmsStep` x2): a quarter of the cells drawn. Also skips readying the next frame (analysis or radar with surface layers) |
| REFS | The CONUS view on the REFS grid at half resolution; sectors unchanged |
| NBM | Every view at half resolution |
| GFS, HRRR/RRFS, widgets, Android Auto | Nothing |
| Downloads, everywhere | Unchanged: MRMS files are whole-CONUS, REFS reads the same Zarr chunks, NBM the same GRIB messages |

What does cost data, and could make a real data saver (on a metered connection, or always):
- Read-ahead: NBM and GFS fetch the neighboring frames in the background, Overview reads the tabs either side, MRMS readies the next frame.
- Loops: the frame count (MRMS 30 by default) and loop length; "Wi-Fi only" already blocks loops on metered connections.
- GFS: "Crop regions with NOMADS" (Advanced) already cuts each field from about 0.8 MB to tens of KB.

Proposal: rename the current switch to **Lower-memory maps** (what it is), and make **Data saver** a real one: no read-ahead on a metered connection, NOMADS cropping on, shorter default loops on metered. To decide.

### MRMS overlay tree, the question again

The radar page has its own "Overlays: …" list (radar fields, alerts, lightning, ProbSevere, storm motion and the rest) instead of the "Map layers" line the model pages have. Three switches are in both: Contours, Highways and the SPC outlook kind. They are the same setting (switching one switches the other), so nothing breaks; the question is only whether the radar list should keep its own copies (everything for the radar in one list) or drop them and point to Map layers (one place for each choice). Suggested: keep them, since the radar page has no Map layers line of its own.
