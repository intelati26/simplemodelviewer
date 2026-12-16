# The model pages off the old renderer, and big exports (sketch, 2026-12-14)

Context: exports (flat), the Overview map, the Compare tiles and the widgets already draw through the GPU (`gpuPicture`, `MapRenderer.render(gpu = true)`). The app now requires OpenGL ES 3.0. What is left of `MapRenderer.render` is the model pages' own calls, and the fallback.

## 1. The pages

### What the pages call today (REFS, NBM, GFS, HRRR/RRFS, MRMS)
| Call | When | What it draws | Why it still exists |
|---|---|---|---|
| main picture, `part = Over` | the GPU draws the field (`gf != null`) | what lies over the field: alerts/outlooks when the GPU lines are off, names, station plots (MRMS), highways, location marks | most of it already has a GPU layer (`alertLayers`, `markLayers`, `cities`, `plots`); the bitmap is mostly empty |
| main picture, `part = All` | the GPU cannot draw the field (an unsupported style, a cubic color table) | everything | the fallback |
| compare pane B | the lower pane when `gpuB == null` | a whole picture | pane B takes only a field with a plain style |
| detail redraw (`detailWindow`) | a zoom: a finer picture of the part on screen | a whole window | the GPU re-samples the field itself (`st.gpuField != null` returns early), so only the non-GPU path draws it |
| globe | `GlobeRenderer`, separate | sphere pictures | already GPU for GFS/REFS/NBM/MRMS (`GlobeGpuKit`); the CPU globe is the fallback |
| widgets, thumbnails | opted in | | done |

### Plan, in order (each step ships alone)
1. **Make the field always GPU-drawable.** A page's `gpuField` is null for a few styles (`style.cubic`, odd color tables). Teach `GpuMapEngine.field` those (a cubic table is a lookup texture, not stops) so `part = All` never happens on a flat page. Check by logging every `part = All` call on the emulator over every product of each page (the `GpuExport` log trick, a counter in `render`).
2. **Move what `Over` still holds onto layers.** Alerts/outlooks (`gpu.alertLayers`, done for the pages when `gf != null`), contour labels (done), station plots (`plotGraphics`, done for exports; the MRMS page already has them as `gpuText`), highways (a GPU layer), location marks (done). Where one is missing, add the layer, then assert `Over` returns an empty list of draws and skip the call (no bitmap at all, `map = null`, only `gpuField`).
3. **Pane B for a compare = a second `GpuPane`** whatever its style (the REFS/NBM/GFS compare panes already are, when `gpuB != null`; the same field function as step 1 closes the rest). MRMS pane B likewise.
4. **Detail redraws go away**, since the GPU samples the field at any zoom; the DetailScheduler only remains for the rasters of the old path. Delete `DetailScheduler`, `DetailStages` and the margins last.
5. **Delete the page-side `renderer` fields and `MapRenderer.render`'s CPU body** once the log shows no `part = All` for a release. `MapRenderer` shrinks to `kilometersAcross`, `shareImage`/`shareCompareImage` (Canvas text composition: stays) and the basemap placeholder (becomes a GPU layer: borders only, no field).

### Risks
- Drag feel and detail sharpness, which only the Pixel can judge (the emulator is the slow case).
- Memory: no bitmap per page frame, so it should drop; check the loop, which holds frames today.
- A product whose style the shader cannot walk (check by counting, step 1) would show nothing: it needs a visible "cannot draw" note rather than an empty map.
- Taps/readouts read the values, not the bitmap: no change.

### Tests
Per page: every product of the page loaded once, the `part = All` counter must stay at 0; a screenshot per product family on the emulator; the Pixel for drag, zoom, loops and a long run for memory.

## 1a. The MRMS page's stretched state lines (owner's Pixel screenshot 2026-12-15, kept in docs/originals): first reading was wrong

**Correction, 2026-12-16.** The first reading (written 2026-12-15) said the page's bitmap still draws borders under the GPU's lines because the main picture's call leaves `borders` at its default. That is not so: every main picture already leaves them out when the GPU owns the lines. MRMS passes `borders = !over` ([MrmsViewModel.kt:1947](../androidApp/src/main/kotlin/io/github/intelati26/simplemodelview/MrmsViewModel.kt), `over` true with a GPU field), REFS, NBM and GFS pass `borders = !gpu.linesOwned()` and so does the hourly page, and the MRMS detail redraw passes `!gpuDetail` / `false`. So the "pass borders = false" fix was already in; nothing was changed. The two calls that still use the default are the compare paths (MrmsViewModel.kt:1286 and 2008, the bitmap pane of a compare), and the detail redraws of GFS, NBM, REFS and hourly, which only run when the GPU does not draw the field.

What is still open: why the lines look stretched on the Pixel. Not reproduced (the emulator's MRMS page showed no field at the time and a pinch cannot be scripted with adb). Candidates, to check on the Pixel with a screenshot at a known zoom:
- **The lines' own vertices.** The GPU lines come from `AppContainer.lines.fractions(name, view)` ([MapLines.kt:137](../androidApp/src/main/kotlin/io/github/intelati26/simplemodelview/MapLines.kt)): the line files projected once into the grid's cell units, then only a transform. At high zoom a coast or a state line is straight pieces between the source's vertices, which can read as stretched or polygonal. That is the line data's resolution, not a bitmap.
- **The over-bitmap's other content** (names, plots, marks) is stretched between redraws, but it holds no lines.
- **A compare or a non-GPU product** (the compare paths above draw borders in the bitmap).
- The stair-stepped surface edge and the blocky radar cells are the data's own cells.

**The migration (section 1) stays as planned** (it removes the bitmap altogether, so nothing can be stretched), held until the owner says go. A better line source (finer vertices for the zoomed-in view) is a separate question, to settle once the Pixel shows which of these it is.

## 2. Big exports

### Facts
- `exportScale` caps a picture at 8 million pixels (6 cells' worth of pixels per grid cell, 8 on MRMS), a globe is 3000 px (loops 2000). The largest seen on the emulator: 3585 x 1965 (MRMS CONUS), 2984 x 2548 (Central), both drawn by the GPU.
- The off-screen surface is an EGL pbuffer. A GPU has limits: `EGL_MAX_PBUFFER_WIDTH` / `HEIGHT` / `PIXELS` and `GL_MAX_TEXTURE_SIZE` / `GL_MAX_RENDERBUFFER_SIZE` (4096 on older Mali/Adreno, 8192 to 16384 on newer). A bigger one makes `snapshot` return null today, and the picture falls back to the CPU renderer, which is going away.
- Field textures are limited too: a 3600 x 1060 grid is fine; a 1799 x 1059 REFS grid is far below any limit; the world grid (3-hourly 1 degree) is small.

### Plan
1. **Ask the GPU its limits** once (`eglQuerySurface`/`glGetIntegerv`, in `GpuMapView` when it starts) and keep `maxSide`.
2. **Tile the picture.** `GpuExport.flat` draws the picture as tiles of at most `maxSide` (or 2048 for headroom and a smaller memory spike): a tile is the same scene drawn with the transform shifted to that part (`GpuTransform(viewW = tile, fitW = full, offX/offY = tile origin, scale 1)`; to confirm that the transform fits a crop of the picture, otherwise add a crop to `Scene`), read back and drawn into the final `Bitmap`. Line widths, text and barbs are in pixels and stay the same; a label that crosses a tile edge is drawn by both tiles and joins. Contour labels and city names are chosen once for the whole picture before the tiles.
3. **Limit what cannot be tiled**: the particles are not exported; a sphere (globe) export uses the globe camera and the same tiling with its own crop.
4. **Memory**: the final bitmap is 4 bytes a pixel (8 million = 32 MB, fine); a loop renders each frame, scales it to the video size at once and drops it (`LoopExporter` already does).
5. **No silent failure**: if the surface cannot be made even at 2048, the export says so ("this phone's GPU could not make this size") and offers the next smaller size.

### Risks
- The seams between tiles (sub-pixel offsets, a field sampled at a tile edge): draw tiles with a 1-pixel overlap and compare against a single-surface render on the emulator by pixel difference.
- Many tiles mean many GL passes for a loop of 100 frames: a 4000 x 4000 frame is four 2048 tiles; measure the time per frame on the Pixel.
- Dithering/blending (alpha fields over each other) must give the same result as one surface: the same shader, so it should, but the test above proves it.

### Tests
Unit: tile layout (rectangles cover the picture with overlap, no gaps). Emulator: force `maxSide = 1024` with a developer switch and export the same picture whole and in tiles; the pixel difference must be near zero outside the seams. Pixel: the largest sizes, a loop, memory.

## Built (2026-12-14): big exports
`GpuMapView.probe` starts the context on a 16 px surface and reads the limits (the emulator: 4096 px, texture 16384), so a first big picture cannot take the context down; `snapshot` takes a crop (the picture's size and the tile's origin; the existing transform places the picture, no new shader); `GpuExport.flat` draws any picture bigger than the limit (at most 4096 px) as tiles on one fixed-size surface and puts them together; a surface the GPU refuses returns null (no crash). Developer switch: preference `gpu_tile_side` (an int, edit the preferences file) forces a tile size. Tested on the emulator: an NBM CONUS still 2248 x 1570 whole against 6 tiles of 1000 px: 72 of 3.5 million pixels differ (thin lines and barbs by a sub-pixel), none along the seams. Not done: the globe (sphere) pictures still draw on one surface; a message when even a small surface fails; a unit test of the tile layout; the Pixel.
