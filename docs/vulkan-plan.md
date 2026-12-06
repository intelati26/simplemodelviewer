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
