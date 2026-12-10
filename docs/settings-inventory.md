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
| Advanced | Faster map redraws (GPU) | `gpu_lines_test`, `gpu_contours_only` | Two hidden keys behind one switch |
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
