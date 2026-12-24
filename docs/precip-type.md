# Rain, snow, sleet on the radar: two sketches

2026-12-03. Nothing built. For the radar (MRMS) page and the radar widget.

Architecture: [precip-type-architecture.md](precip-type-architecture.md).

**Decided:** winter mode is A and B together (MRMS type, with GFS saying where it is ice); NBM only suggests turning it on.

**Built 2026-12-23 with the NBM in place of GFS** (finer over the US): see `WinterIce.kt`. The GFS passages below are the earlier plan.

## A. MRMS only (observed)

Echoes keep their intensity from composite reflectivity; the color family comes from MRMS PrecipFlag (same 0.01 degree grid, 2-minute files).

| PrecipFlag code | Drawn as | Family |
|---|---|---|
| 1, 10, 91 (stratiform), 6, 96 (convective) | rain | usual radar colors |
| 3 | snow | blues |
| 7 | hail | magenta |
| 0 or missing, with an echo | rain colors | (type unknown is not guessed) |

```
Radar page                                   Widget
  Overlays > [x] Color by precipitation type   +---------------------------+
  +--------------------------------+           |   map, echoes by type     |
  |  echoes by type                |           |                           |
  +--------------------------------+           | rain  snow  hail          |
  key:  rain ▁▃▅▇  snow ▁▃▅▇  hail             | 22:40Z · type from radar  |
  tap:  "38 dBZ · snow (MRMS)"                 +---------------------------+
```

- The flag is read for the scan's own time; a loop pairs each frame with its flag. No flag file: plain radar, and the caption says so.
- Widget: type colors only when snow or hail is in the picture, otherwise as now.
- Says nothing about sleet or freezing rain. The key does not list them.
- Cost: a second file per frame, small: about 255 KB beside 1.95 MB of reflectivity (measured 2026-12-03, national files), so about 13% more data. Memory and drawing time are the bigger question.

## B. Model prediction added (ice from a forecast)

A, plus: where there is an echo and the model says freezing rain or sleet, that echo takes the ice family.

| Model field (GFS, already read by the app) | Family |
|---|---|
| CFRZR | freezing rain, pink |
| CICEP | sleet / mix, purple |
| CSNOW, CRAIN | not used: MRMS decides rain and snow |

```
echo?  no  -> nothing
       yes -> model says ice here at this time?  yes -> ice color (hatched: "model")
                                                 no  -> MRMS type, as in A
```

- Hatching marks the model's part, so observed and predicted are never the same look.
- Caption: "ice: GFS 18Z +6 h forecast".
- No run covering the time: A alone, said in the caption.
- Not a forecast of its own: it only labels echoes that are there.
- Weak points: GFS is about 25 km and hourly at best, so the rain/ice edge is rough; freezing drizzle too weak for the radar is not shown at all.
- Later options: NBM chances of sleet and freezing rain (finer, US only, a chance rather than yes/no); a forecast view of type with no radar, on the model pages.

## NBM as the check: is winter mode worth it? (the intended use, 2026-12-03)

NBM is not drawn. It is read now and then to say whether to offer winter mode.

```
radar page opens or area changes
  NBM for the hours ahead, in the area:  wintry type chance high  AND  precipitation chance not near zero?
    yes -> banner: "Wintry precipitation possible. [Turn on winter mode]"   (dismissed = not again that day)
    no  -> nothing
```

- Radar page: suggests, never switches by itself.
- Widget: may switch on its own, and its caption says why.
- Needs both chances if the type chances are conditional on precipitation (to be checked), or a dry cold day would trigger it.
- Starting thresholds, to be tuned: wintry 30%, precipitation 20%, next 12 hours.
- The banner need not warn that ice cannot be shown: winter mode gets it from GFS (say so only when no GFS run covers the time).
- A failed read offers nothing and claims nothing: winter mode stays in the Overlays menu either way.
- MRMS flag showing snow in view is a second trigger, needing no forecast.

## Where they disagree: show both

The echo keeps its MRMS color; GFS ice is hatching on top (pink lines freezing rain, purple lines sleet / mix), never a replacement. A tap says both: "38 dBZ · snow (MRMS) · sleet (GFS 18Z +6 h)". This replaces B's recoloring above.

Sleet and freezing rain belong to the transition zone between rain and snow (snow melts in a warm layer aloft; with a deep enough cold layer below it refreezes to sleet, otherwise it falls as freezing rain), so expect the hatching along the MRMS rain / snow edge.

## Winter mode

One switch for A and B together ("Winter mode"), since the extra cost is small: the flag per frame, and a GFS crop of the four type fields (tens of KB) once per model hour.

## To settle

- Check B against station reports of sleet and freezing rain before trusting the edge.
