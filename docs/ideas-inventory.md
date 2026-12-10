# Ideas inventory (2026-12-10, after 0.6.2)

Everything still open in [ideas.md](ideas.md), sorted by size. Built items are left out; ideas.md keeps the history and the details.

## Next big one (owner)

- **Animated wind particles** (webgl-wind style), an extra choice beside Barbs and Streamlines, starting with the REFS/RRFS wind. GL ES 3.0 is there and the wind's u and v are already uploaded as float textures. Needs: a float render target for the particle state (EXT_color_buffer_float, to check on the Pixel), a render loop only while the layer is on (frame cap, off when paused), trails reset on zoom/pan, one still frame (or none) in exports. Open: trail color by speed; the globe.

## Big (weeks)

| Idea | State | Notes |
|---|---|---|
| The GPU draws the exports | not started | Pictures match the screen, loops render faster; offscreen surface + `glReadPixels`, bitmap stays as fallback |
| Compare on the GPU | not started | Model pages' two-pane compare is the easy half; the Compare page's tiles are the larger change |
| One engine, then Vulkan | step 1 in progress | [vulkan-plan](vulkan-plan.md); owner chose Vulkan with wX's principles |
| Now card (the decision ladder) | first card built | Left: arrival time, flood clearing, held all-clear, overnight wake |
| Overview: one time bar | owner undecided | Hourly through Day 1, days after; radar fading out as outlooks fade in |
| On-phone event log | not started | "Another project in itself": what loaded, failed, stalled, viewable/shareable from Settings |
| HRRR archive picker | checked, not built | HRRR back to 2014 on AWS; RRFS only from about Oct 2026 |

## Medium (days)

| Idea | Notes |
|---|---|
| Displacement figure on the 40 dBZ compare | A matching index or offset vectors between radar and member lines |
| Colorblind-safe colors beyond reflectivity | Same popup; which fields first is open |
| Tap-to-lift parcel on the skew-T | Tap a level, lift from there |
| NBM's SPC-calibrated 24 h tornado/hail/wind (`spctor24hr` ...) | Check NBM documentation first; could shade Days 4-8 |
| Precip type, next steps | GFS ice hatching, the NBM suggestion, the widget |
| REFS overlay on the radar page, more | Neighborhood probabilities (reflectivity, UH), other pages, more than one at a time |
| 850 mb wind on MRMS and the widget | Heights built; the wind waits for the owner's description |
| Storm reports, the rest | Not in exports, loops, rainfall totals or forecast pages; mPING could use the same marks |
| Model page chrome, the rest | Legend and overlay slots, the shared view-model base |
| HRRR/RRFS page: compare | The last parity gap besides the globe barbs |
| City labels: a big city always labeled | Its airport ID where the name has no room; needs a city-to-station mapping |
| Rivers and lakes in blue | A new line layer; what the owner meant is unconfirmed |
| Location markers, the rest | Bitmap fallback map, GPS accuracy circle, tap to name |
| Coverage shading elsewhere | Shaded on Compare today; the radar page could show where radar ends too |
| Library updates | activity, lifecycle, core, work: small steps; the Android build plugin 8 to 9 separate |

## Small (hours)

- One-cell gap along the date line on the GFS globe and polar colors.
- Vorticity in the native code (about 145 ms of the wind stack); globe barbs (about 50 ms) and contour drawing.
- Download progress on the MRMS page; loading two panes at once.
- Range lines for dewpoint and humidity on the MRMS temperature bar.
- The MRMS page's one-line time bar on the model pages.
- Forecast graph: the card and the widget set up separately ([sketch](forecast-graph-settings.md)).
- Globe / regional parity leftovers: globe compare, warnings over a rainfall total on the regional map.
- Zoomed radar drawn wider than the screen, so a pan does not redraw.
- Android's own cloud backup (`allowBackup`): decide whether it should back up the settings too.
- The 8 multi-line preference writes lint still flags.

## On hold, parked or declined

- On hold: the GPU fuzz test; a Days 4-8 card with no local risk; Protomaps 404 (needs a screen from the owner).
- Parked: GLM total lightning; mPING (waiting on a key); [NOMADS SPC products](nomads-spc-post.md); a [stable release channel](update-channels.md); Level II velocity in the app (wX does it; the link to wX declined for now).
- Declined: location-based alerts (standing owner decision); more "bulging" work before the GPU engine.
