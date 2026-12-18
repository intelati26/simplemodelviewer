# Concurrency audit, 2026-12-18

Why: two crashes that did not repeat (a Compose "state created after the snapshot" crash after resizing a widget, and a one-off crash switching the REFS globe to flat after MRMS) pointed at races. Method: every `object`, every class-level cache and every lazily made state was listed (`grep` for `object`, `var`, `HashMap`, `LinkedHashMap`, `ArrayList`, `mutableStateOf`, `lazy`), then each was checked for which threads reach it and how it is guarded. The app runs coroutines on Main, Default and IO; the widget worker and the alert worker are further threads; the GPU map has its own GL thread.

## Fixed

| Where | Race | Fix |
|---|---|---|
| `MeteogramLook` (Compose states made on first touch) | the widget worker and the first composition could each be first: "reading a state created after the snapshot was taken" | made in `Application.onCreate`, with the other Compose-state objects (`AppMode`, `MinimalUi`, `PanLock`, `LoopBar`, `TimeStep`) |
| `GlobeGpuKit` field cache (`ArrayList`), border, graticule and alert caches | two globe renders at once (a render and an export, or the globe and a detail frame) changed the list under each other; a cache set its key before its layers, so a second caller took stale layers | the four entry points are `@Synchronized` |
| `Gfs`, `Hourly`, `Nbm` index caches (access-order `LinkedHashMap`: a read changes it) | two coroutines on two threads reading at once can corrupt the map | `SyncCache` (new, `shared`): one at a time, the lock held only for the map operation, never across a download |
| `Repository` (`validTimes`, `memberNames`, `written`), `NbmText` indexes, `Bufkit` listings, `SynopticHeight` stores (plain maps written by several threads) | lost entries, or a crash on a write during a read | `SyncCache` |
| `CompareViewModel.radarCache` (`HashMap`) | the share picture asks from a Default thread while the page asks from Main | `synchronized` |
| `GpuExport.view` | two exports at once made two GL views (two threads and contexts) | one `Mutex`ed creation |
| `GpuMapView.failed`, `offscreen` | set on one thread, read on another without a barrier | `@Volatile` |

## Checked, fine

`CpuRenderStats`, `Timings`, `DownloadMonitor`, `GlobeDomains` (each locks its map); `GlobeRenderer` (render, contour and paintball methods share one lock); `MapRenderer.fieldLineCache`, `MapLines.unitCache`, `RefsOverlay.prepared`, `CompareViewModel.tileCache` (synchronized); `RefsGuidanceRepository` (a Mutex around everything); `Metar` and `Analysis` (a Mutex); `GpuMapView` draw queue (`queued` is synchronized, the GL state lives on its own handler thread and a snapshot runs there); the `AppContainer` members (`lazy` is synchronized by default).

## Assumed, not proved (the weaker spots)

- View-model caches (`NbmViewModel.decoded`, `GfsViewModel`, `MrmsViewModel` maps, `Overview` cache) are plain or access-order maps. They are safe as long as every caller runs on Main (`viewModelScope`). `Dispatchers.Default` blocks that call into them would break that; the Compare case above was one. None found in the others by reading, but it is the thing to check when a new background path is added.
- `MemoryGribStore` (an access-order map, no lock) is used by tests only; the app uses the disk store.
- Widget and alert workers share the repositories above; the fixes cover them.
- This is a reading of the code. No race was reproduced; none of the fixes has been seen to remove a crash.
