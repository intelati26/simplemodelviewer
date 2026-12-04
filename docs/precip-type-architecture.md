# Winter mode: architecture sketch

2026-12-03. Steps 1 to 3 built (MRMS types only). What it does is in [precip-type.md](precip-type.md).

## Data flow

```
S3 MRMS reflectivity (2 min) --loadFrame--------------------> dBZ on the picture's grid --+
S3 MRMS PrecipFlag   (2 min) --loadFrame(Onto same grid)---> type codes -----------------+--> classify (shared, pure)
                                                                                         |        -> family + intensity per cell
NOMADS GFS CFRZR, CICEP (crop, per forecast hour) --reproject--> ice mask ---------------+
                                                                                              |
                                           MapRenderer: echo colored by family, then ice hatching on top
NBM type + precipitation chance (area, next 12 h) --> suggestion only (banner, widget)
```

## Pieces

| Piece | Where | New or reused |
|---|---|---|
| `WinterRadar`: flag code to family, family palettes, ice mask, tap text | shared | new, pure, unit tested |
| Flag frame on the reflectivity's grid | MrmsRepository.loadFrame, FrameTarget.Onto | reused |
| GFS ice: pick run and hour for a scan time, fetch, reproject | shared, beside GfsCrop and PrecipType | fetch reused, time matching new |
| Echo colored by two fields | MapRenderer | new: today a picture colors one field |
| Hatching from a grid mask | MapRenderer (hatchInside exists for outlines) | trace the mask to outlines, then reuse |
| Switch, state, banner | MrmsViewModel, MrmsScreen, Overlays tree | new, small |
| Loop, export, globe | MrmsViewModel's three drawing paths | same step in each |
| NBM check | shared decision + NBM reader | decision new |
| Widget | SynopticWidget.render | same classify and draw |

## Rules

- Frame key = scan time. The flag must match the scan; GFS is the forecast valid nearest it, no more than 3 hours off.
- Each source fails on its own: no flag gives plain radar; no GFS gives MRMS types and "no model ice" in the caption.
- Past times: the flag comes from the archive like the radar. GFS for old dates is left out in the first version.
- GFS is held in memory per run and hour, shared by every frame of that hour.
- Winter mode applies to reflectivity products only.
- The viewmodel holds one `WinterState(on, flagTime, gfsRun, gfsValid, note)`.

## Order

1. `WinterRadar` and its tests.
2. Flat map, single frame.
3. Loop and export; measure memory on a long loop.
4. GFS ice and hatching.
5. NBM suggestion, then the widget, then the globe.

## How two fields are colored (built)

No second field in the renderer: after both are on one grid, the type is folded into each cell's value (rain = dBZ, snow = dBZ + 1,000,000, hail = + 2,000,000), drawn with one banded style holding all three tables. The native renderer takes the nearest cell, never a blend, where neighbors differ by more than 500,000. A frame whose type file cannot be had is shown plain and not cached.

Checked on the emulator 2026-12-04 00Z: snow cells and a tapped point match MRMS' Precipitation Type picture; the loop plays (about 350 MB total, no figure without winter mode to compare); the shared picture has the three keys. Not checked: globe, loop video, compare, past dates, hail (none that evening).
