# Vulkan line layer: plan (Dec 2026)

Owner decisions: the GPU layer is Vulkan, following wX's principles; one render engine first (done for the zoomed redraw: DetailRender.kt); no more tuning of the bitmap redraw.

## wX principles to keep
- Each line layer (state borders, counties, highways, lakes, rivers) is projected **once** into a vertex buffer for the site/region; zooming and panning only change a view matrix (a push constant or a small uniform), never the vertices.
- Layers are drawn as thin lines of fixed pixel width; highways only above wX's zoom 0.45 (about 900 km across), city names by their own gate.
- Radar, text, stations and alerts stay as they are (bitmaps); the GPU layer sits under or over them.

## Shape here
- A native layer in `core/` (C++, Vulkan via the NDK headers; `shaderc` is in the installed NDKs, or precompile the two shaders to SPIR-V at build time, which is simpler and needs nothing at run time).
- A `SurfaceView` (or `TextureView` if it must stack under Compose content) behind the bitmap `Image`; the bitmap field is drawn with a see-through background so the lines show through, or the lines go over it with the field's own halo kept.
- Interface kept small so it is the only place that knows Vulkan: `setLayer(id, FloatArray lonLatPairs, color, width)`, `setView(centerX, centerY, scale, rotation)`, `draw()`. The same call set serves the flat map (Lambert/lat-lon grid coordinates) and, later, the globe (a 3D view matrix).
- Source of line data: MapLines already holds raw lat/lon per layer; the GPU buffer takes those in the **map's grid coordinates** (projected once per grid, as MapLines.cellsFor does now), so a new MRMS window grid costs one upload, not per-frame work.

## Order
0. Check: Vulkan on the emulator (`ro.hardware.vulkan`, `vkjson`), and device floor (minSdk 26 has Vulkan 1.0 only on some phones; fall back to the bitmap lines when `vkCreateInstance` fails).
1. Spike: one layer (states) on the MRMS flat map, view matrix from the ZoomableMap transform; compare against the bitmap lines for position.
2. All line layers, widths and colors from the existing settings; roads gate.
3. Remove the lines from the bitmap redraw (the redraw gets cheaper: field, text, stations only) and delete the thick-line workarounds.
4. REFS, NBM, GFS pages, then the globe, then export/share images (these still need a bitmap path: keep the CPU lines for exports and widgets).

## Risks
- Compose layering: a SurfaceView under a transformed Compose layer (graphicsLayer scale/translate) does not follow it; the view matrix must be driven from the same gesture state, or the map gesture moves to a native surface.
- Two code paths for lines remain (GPU on screen, CPU for exports, widgets, Android Auto) unless the CPU one is dropped later.
- Devices without Vulkan: the bitmap lines stay as the fallback, so the old path cannot be deleted until the floor is raised.

## Revised scope (owner, Dec 2026): everything possible on the GPU, with a CPU warning
- Not just lines: the field too (the grid values as a texture, the color table as a 1-D lookup in the shader, so zoom, smoothing between cells and color changes cost no redraw), then contours/barbs/arrows as instanced geometry, station plots and alert polygons as buffers, text as a glyph atlas. Only what cannot sensibly go there (decoding, projection planning, readouts) stays on the CPU.
- Zooming and panning become a view matrix everywhere: the stretched overview and the "detail layer" redraw go away, and with them DetailRender.kt's stages and margin.
- A **CPU warning**: when the GPU path cannot start (no Vulkan/GL, a driver on a blocklist, a lost device) the app falls back to the bitmap engine and says so on screen (a small badge and a line in Settings > About), so slowness is never a mystery; the fallback is also what exports, widgets and Android Auto use.
- Consequence for the Compose question: with this scope the Compose-only `drawRawPoints` spike no longer answers anything; the map must become one native surface that owns its gestures (or is driven by them), with Compose drawing the controls around it.
- API: Vulkan or OpenGL ES stays open (owner may go back to GL); the engine's interface hides it. GL ES is the lower-risk first backend; the shaders (field lookup, line, instanced symbol) are the same ideas either way.

## First slice: built (Dec 2026)
- OpenGL ES 3.0, from Kotlin (EGL on a TextureView, GpuMapView.kt), no native code yet: line segments in picture fractions uploaded once (MapLines.fractions), drawn as instanced quads, the zoom and pan reaching the shader as numbers. Behind the preference `gpu_lines_test` (1 true colors, 2 magenta to compare), MRMS flat map, state borders only; off by default.
- Checked on the emulator (ES 3.0 translator, Vulkan present): lines line up with the picture at every zoom tried, stay 1.5 dp thin, and no redraw happens on a zoom. Not yet checked: during a live pinch and on the Pixel, other layers, the dark theme, the globe, and a lost surface (rotation, app switch).
- The tap and pan gestures still reach the map under the surface.
- All line layers now (Mexico, Canada, counties under about 1500 km across, highways under 900 km when on, states), with the bitmap lines' colors and weights, shown or hidden by the zoom alone; clipped to the picture. Preference 3 forces a start failure to see the fallback: the page keeps the bitmap lines, no crash (checked).
- Step 3 is done for the GPU field mode (4): the bitmap there holds no lines, roads or city names, and a fallback restores them. Modes 1 and 2 still draw the lines twice on purpose, to compare.
- CPU warning, built for MRMS: when the GPU path fails (or the test preference forces it) a small badge, "Drawing on the CPU (the GPU could not start)", shows at the top of the map; the line in Settings > About is not built.

## Text on the GPU: wX's gates, population first (owner, Dec 2026)
- How wX does it (NexradRenderTextObject.kt): the city list is sorted by population (ours already is: parseCities sorts it, 29,515 lines in assets/cities.txt); labels appear only above a zoom gate (cities: zoom 0.50, about 800 km across; county names: zoom 1.5), and the first N cities of the list that fall on screen get labels (16 a view, fewer with several panes). Because the list is in population order, a bigger place always wins, and zooming in lets smaller ones in as the larger ones leave the screen.
- Here: the same rule as a gate plus a cap on the CPU, in a few milliseconds when the zoom settles (not per frame): walk the population-sorted list, keep those on screen up to the cap, with the existing overlap test. Tiers by population (say the top 300, the top 3,000, then all) would let the walk stop early instead of scanning 29,515 places.
- The chosen labels go to the GPU as glyph quads from an atlas (text rendered once with Android's own text drawing), their anchor moved by the view matrix and their size fixed in pixels, so labels neither blur nor scale. The outline/halo of today's text becomes a second pass of the same quads (or an SDF atlas).
- The station plots and storm-report marks are the same machinery (symbols as instanced geometry, text from the atlas); their keep-or-drop rule stays today's (stations by the density setting).

## Field on the GPU: built (Dec 2026)
- Preference `gpu_lines_test` = 4 (MRMS flat map, a plain scan only): the grid's values as a 32-bit float texture (no rounding), the color table as a small stops texture the shader walks (the core's banded and blended rules, hide-below and opacity; a 4096-entry lookup broke on the winter style's large offsets), smooth between cells and nearest across families or gaps as the core does; drawn under the lines, with the picture bitmap holding only what goes over it (alerts, stations, cities, reports, the field's own contours and barbs are left to the bitmap path, so those scans fall back).
- Checked on the emulator against the bitmap picture of the same scan (05:34Z): the same colors and shapes, sharp at 2.5x with no redraw. The zoomed redraw (detail layer) is switched off while the GPU field is shown.
- Precision: shader math is highp; values are not quantized (R32F); colors come from the stops themselves, so there is no lookup step size.
- Status: seen working on the emulator with the winter radar style; a pixel-for-pixel comparison with the CPU render has not been made. City names are drawn from a glyph atlas by the wX gates; a place that loses its name to a station plot still holds its ground. Measured on the emulator: choosing the names 2 ms, a frame's submit 1 to 5 ms.
- Falls back for: halo products, cubic styles, categorical and paintball styles, overlays and the surface-analysis fill, a compare, the globe, and when the GPU cannot start (the page redraws as a bitmap, for the session).
- Left: text and symbols still stretch with the zoom (they are in the bitmap): the next step; contours/barbs on the GPU; the other pages.
- Lines on the REFS and NBM pages (test preference 1 or 2, drawn over their bitmap as on MRMS, built by the shared gpuLineLayers in GpuLines.kt): seen on the emulator in magenta over both pages. GFS (flat and globe) and the field texture on these pages are not done.
- One shared GpuMapEngine (GpuMapEngine.kt): the test preference, cached line layers, the field's colors, the choice of place names and the fall-back switch live there; MRMS, REFS and NBM each only decide what is eligible and keep their own state. GFS (the flat map; the globe stays a bitmap) has joined for the lines.

## The globe: one engine, a projection setting (Dec 2026)
- Not a separate renderer. Shared: state and fallback switch, badge, eligibility, color stops texture, glyph atlas, instanced line quads, gesture and settle logic. Different: only the projection stage. Flat: lines projected once on the CPU into picture fractions, the view matrix pans and zooms. Globe: latitude/longitude on a sphere, the camera as a rotation uniform, orthographic projection in the vertex shader; the field's fragment shader goes the other way (pixel to lat/lon to grid cell).
- So a layer carries a projection mode and the shaders have a flat and a globe variant. The globe then gets sharp zoom, the 400x depth and fast drags without the coarse-then-full redraw.
- Risks, so it goes last: the far side and the horizon edge, GFS's polar view, the radar globe's detail zoom.
- Order: fields, contours and barbs on the flat pages; station plots and polygons; then the globe.
- Contours on the GPU, first slice: the core's traced lines become halo + ink layers (ordinary and bold) in GpuMapEngine.contourLayers; NBM draws them over its bitmap (test preference 1 or 2), seen sharp at zoom and on the band edges. Labels, REFS and GFS, and taking them out of the bitmap (needed before the field itself can move on these pages: the bitmap's Over part holds no contours) are next.

## The recipe for each layer (Dec 2026)
1. Add it on the GPU first, drawn over the bitmap's own copy (test preference), and compare.
2. Take it out of the bitmap, behind a flag that the fallback flips back.
3. Make the GPU path the default, once it has been seen on the Pixel.
Done this way so far: lines (all pages), field and city names (MRMS only), contours (step 1, NBM only). Each layer repeats it per page, which is why the shared engine matters.
- Contours, step 2 on NBM: with the preference gpu_contours_only (and the GPU lines on) the bitmap leaves its contours out, the GPU draws them with their labels (a text layer without dots, sharing the place names' glyph atlas; the map takes a list of text layers); a GPU failure turns the flag off for the run and the bitmap brings them back (that path is built but not exercised). Seen sharp at zoom. Labels are placed once for the whole picture, so a deep zoom may show a stretch of line without a label. REFS, GFS and making it the default are not done.
- Alpha option: Settings > Advanced > "Faster map redraws (GPU, alpha test)" (alpha app only) sets gpu_lines_test = 4 and gpu_contours_only; reopen the page after changing it. No adb needed.
- NBM field on the GPU (with the alpha switch, i.e. mode 4 + gpu_contours_only): the bitmap holds only what goes over it (no field, lines, contours); the GPU draws the field, lines, contours and their labels. Not for comparisons, the globe or wind-plane products. Seen on the emulator (whole map, zoomed, mid-drag); not compared pixel for pixel with the CPU render, not tried on the Pixel.
- REFS: contour layers, their labels and the field are wired the way NBM's are (gated off for member paintball, wind planes, comparisons and the globe). Checked on the emulator only on the thunder product, which has no contours (so it stays a bitmap with GPU lines and shows no change); the contour and field path itself has not been seen on a REFS product, nor has the compare or the fallback.
- GFS joined for contours and the field (same gates as NBM: not for wind-plane products, comparisons, the vorticity layer or the globe). With the alpha switch on, every page's bitmap now leaves the map lines out whenever the GPU draws them (GpuMapEngine.linesOwned), even where the field stays a bitmap: the GFS winds stack no longer shows stretched thick state lines while zoomed. Seen on the emulator for GFS's wind stack (lines and contours on the GPU, barbs and field still bitmap); the GFS field and contour-only path on a non-wind product, and the fallback, were not seen.
- MRMS scans the GPU field cannot take (halo products such as rotation tracks, wind planes): with the alpha switch on, the bitmap also leaves its lines and roads out and the GPU draws them (not for overlays or comparisons). Seen on the rotation track: thin sharp lines under the stretched station plots (those are the next layer to move).

### Status: station plots on the GPU (MRMS, alpha switch)
`GpuMapEngine.plots` lays the station plots out for what is on screen (same thinning as the bitmap, sized in screen pixels so they do not blur or stretch when zoomed): flight-category dots, temperature, dew point, weather and station id as text layers, wind barbs as anchored line layers (pixel offsets from the dot). While the GPU owns the field the bitmap leaves its plots out and taps open stations from the GPU's own plot positions; cities avoid them as before. Seen on the emulator on MRMS (plots chosen in ~12 ms); not yet seen on a Pixel, and no pixel comparison with the bitmap plots. The other pages still draw plots in the bitmap.

### Status: alert, ProbSevere, lightning and storm-track outlines on the GPU (MRMS, alpha switch)
`GpuMapEngine.alertLayers` takes the plain solid outlines (no fill, hatch, dash or watch patchwork) as line layers, a dark casing under the colored line, widths in screen pixels; the bitmap drops exactly those and keeps the rest (filled outlooks, dashed and shaded areas). Seen on the emulator on MRMS (the storm tracks first came out far too thick and were thinned); not seen on a Pixel, no pixel comparison. Other pages still draw their alerts in the bitmap.

### Status: every alert kind on the GPU (MRMS, alpha switch)
`alertLayers` now takes all of them, nothing is left to the bitmap: shaded fills and hatching through the stencil (the rings' triangle fans mark it even-odd, with primitive restart; a quad over the picture is colored where marked; hatch lines are clipped to the same mark), dashes cut on the CPU in picture pixels as the bitmap's dash pattern, a watch's outline from the union of its counties. EGL now asks for an 8-bit stencil. Seen on the emulator on MRMS with warning/watch outlines only; the fills, hatching and dashes were not on screen then, so those paths are written but unseen.

### Status: storm reports on the GPU (MRMS, alpha switch)
`GpuMapEngine.reports` draws the SPC reports as the bitmap does (red inverted triangle on top, blue square, green circle, white edges; magnitudes when zoomed in), in screen pixels: squares as a zero-length thick line, circles as the text layer's dot, triangles as stacked rows. The bitmap leaves them out while the GPU owns the field. Seen on the emulator on MRMS (all three kinds on screen); magnitude labels and a Pixel run not seen yet. Cities still do not step aside for report marks on the GPU path.

### Status: outlook outlines on the GPU for NBM, REFS and GFS (alpha switch)
The three model pages draw their SPC outlook areas through the same `alertLayers` as MRMS while the GPU owns the field, and their bitmaps leave them out (the layers are kept per view and appended to the line layers). Seen on the emulator on NBM (a rainfall outlook's outlines over the GPU field and contours); REFS and GFS compile the same way but were not run, and the hatched (significant) outlook areas are still unseen anywhere. Those pages have no station plots or storm reports to move.

### Status: the GPU owns what goes over the picture even when it cannot draw the field (MRMS)
Found on the Pixel (rotation + RTMA overlays on): the GPU field was not eligible, so the bitmap kept the plots, alerts, reports and city names, and its zoomed-in detail redraw drew them larger the closer the zoom (hail sizes and magnitudes "showing large", the ballooning). Now `MrmsState.gpuOver` (lines owned by the GPU, no compare) decides: the bitmap's main and detail redraws leave out plots, alerts, reports, names, roads and borders, and the GPU draws them at one size on screen at every zoom, over a bitmap field. Checked on the emulator only that the normal MRMS view still draws (the rotation overlay did not show with the test prefs, so the overlay case itself is unseen); needs the Pixel's overlay view to confirm. NBM, REFS and GFS have no such features to move.

### Status: as many field layers as requested on the GPU (MRMS)
The GPU draws a list of fields, each with its own textures, in order: the surface analysis fill under the radar (its own coarser grid over its part of the picture), the radar, then every overlay as a field on the picture's grid, however many are on. An overlay that is a hail swath or rotation track gets the shader's black edge and white halo, a sparse single-cell product a pixel of extra weight, and strike crosses become mark layers (a layer per color and one of eight opacities). The page takes the GPU path only when every layer can be drawn there (a style the shader cannot walk, such as categorical, keeps the whole stack on the bitmap); the plots, alerts, reports, names and lines are the GPU's either way. Seen on the emulator: the radar with two overlay fields (one at half opacity) on the GPU path, no crash. Not seen: the halo/edge effect (no hail swath in the data), strike crosses on the GPU (no strikes that run), the surface fill under the radar, or any of it on a Pixel. The REFS wind stack with vorticity is next on this list (vorticity is a layer computed from the wind planes, so it needs the same list on that page).

Status, REFS wind products (stack and single level): the color plane (speed, or the chosen field) and the vorticity layer are now stacked GPU fields (`RefsViewModel.gpuWindFieldsFor`, `RefsState.gpuFields`); the bitmap then holds only the borders, height lines and barbs, which `RenderPart.Over` now draws and the zoomed detail redraw lays out again for the zoom (no stretched barbs). Heights and barbs are still bitmap, not GPU lines. Checked on the emulator: stack with dewpoint color and vorticity draws and submits GPU frames; zoomed detail and the fallback on REFS are unseen. GFS wind (color plane and its own vorticity layer) takes the same path (`GfsViewModel.gpuWindFieldsFor`); the emulator showed the wind view drawing, with the vorticity layer not separable by eye from the speed colors.
