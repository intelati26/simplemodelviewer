# SimpleModelViewer: Architectural Specification for Merging Overview and Outlook Pages

## 1. Rationale and Information Architecture Simplification

The Progressive Layered Disclosure (PLD) model of SimpleModelViewer organizes high-dimensional meteorological fields across distinct visual tiers to provide immediate situational awareness without overwhelming the user. Previously, the top-level navigation split surface diagnostics across two separate hubs: an **Overview** page (focusing on real-time NWS warnings, surface radar, and Day 1 convective threats) and an **Outlook** page (focusing on multi-day Storm Prediction Center convective outlooks and National Blend of Models probability fields).

Operational usage reveals significant functional overlap between these two pages beyond Day 1:

* **Redundant Multi-Day Views**: For forecast lead times spanning Days 2 through 8, both pages rely on identical underlying datasets—primarily SPC Day 2–8 convective categorical risk polygons, hazard-specific probability maps (tornado, wind, and hail), and NBM gridded probability fields.
* **Navigation Friction**: Requiring users to manually toggle between "Overview" and "Outlook" pages while stepping through a multi-day timeline creates unnecessary interaction overhead and fragments temporal situational awareness.
* **Streamlined Page Matrix**: Reconciling these duplicative views merges two top-level navigation items into a single, cohesive **Overview & Outlooks** hub. This reduces the primary page footprint from five pages to four:
  1. **Overview & Outlooks** (Reconciled Day 1–8 Surface & Convective Threat Hub)
  2. **MRMS Radar** (Volumetric 3D Radar, Rotation Tracks, & Dual-Pol Diagnostics)
  3. **Model Guidance** (Unified REFS Ensemble, HRRR/RRFS CAMs, & GFS Global Fields)
  4. **Extended Forecast** (Station-Based Meteograms & NBM Point Bulletins)

---

## 2. Dynamic Day 1 vs. Days 2–8 Viewport Mechanics

The merged **Overview & Outlooks** page uses a dynamic timeline slider to transition smoothly between real-time surface diagnostics and multi-day probabilistic outlooks without requiring manual mode switches.

### 2.1. Day 1 Operational Mode ($t = 0\text{h} \dots +24\text{h}$)

When the active timeline cursor sits within the first 24-hour window ("Now / Today"), the viewport prioritizes immediate threat detection and real-time situational awareness:

* **Primary Raster Backdrop**: Real-time NOAA MRMS composite reflectivity or low-level radar mosaic reprojected onto the native Lambert Conformal grid.
* **Active Alert Polygons**: Real-time NWS Watch, Warning, and Advisory polygons (Tornado, Severe Thunderstorm, Flash Flood) rendered with dark casings and official alert color codes.
* **CIMSS Severe Cell Outlines**: High-confidence CIMSS ProbSevere storm outlines ($\ge 70\%$) and LightningCast probability contours.
* **Day 1 SPC Convective Outlook**: SPC Day 1 categorical risk areas (Marginal, Slight, Enhanced, Moderate, High) and hazard probability contours (Tornado, Wind, Hail) overlaid as semi-transparent vector polygons with a togglable legend.

### 2.2. Days 2–8 Operational Mode ($t = +24\text{h} \dots +192\text{h}$)

As the user steps or loops the timeline slider beyond $+24$ hours, the viewport automatically fades out short-range radar and cell-tracking overlays, shifting smoothly to multi-day probabilistic guidance:

* **Primary Vector Backdrop**: Time-synched SPC Convective Outlook polygons matching the active forecast day (Day 2, Day 3, or Days 4–8 Categorical Risk).
* **Hazard Probability Selectors**: Single-tap toggle bar allowing users to isolate specific hazard probabilities:
  * **Tornado Probability** (Day 2–3)
  * **Damaging Wind Probability** (Day 2–3)
  * **Large Hail Probability** (Day 2–3)
  * **Extended Severe Probability** (Days 4–8)
* **NBM Probability Grids**: Underlying 2.5 km National Blend of Models probabilistic rasters (e.g., probability of precipitation exceeding 1.0 inch, probability of wind gusts exceeding 34 knots).
* **NWS Multi-Day Watch Boundaries**: Long-range hazard watch areas and hydrometeorological outlooks.

---

## 3. Adaptive Timeline Scrubber & Click-Stop Engine

Rather than maintaining a uniform hourly timeline across the entire 8-day range—which introduces dozens of redundant frames for multi-day outlooks—the merged page implements an **Adaptive Dual-Resolution Scrubber**.

### 3.1. Dual-Resolution Timeline Mechanics

1. **High-Resolution Sub-24h Range ($t = 0\text{h} \dots +24\text{h}$)**:
   * **Tick Resolution**: 1-hour (or 15-minute) frame stops.
   * **Target Data**: Real-time MRMS radar scans, high-frequency NWS warning updates, CIMSS ProbSevere cell trajectories, and hourly HRRR/REFS convective model loops.
   * **User Interaction**: Smooth continuous dragging and 1-hour step buttons allow fine-grained inspection of active storm cells.

2. **Discrete 24-Hour Click-Stop Range ($t = +24\text{h} \dots +192\text{h}$)**:
   * **Tick Resolution**: **Discrete 24-hour click stops** corresponding to Day 2, Day 3, Day 4, Day 5, Day 6, Day 7, and Day 8 validity blocks (12Z to 12Z UTC).
   * **Target Data**: SPC Day 2–8 Convective Categorical and Probabilistic Outlook GeoJSON polygons, NBM gridded probabilities, and hydrometeorological outlooks.
   * **User Interaction**: Dragging or tapping anywhere past $+24\text{h}$ automatically snaps the scrubber thumb to the discrete daily click stop (e.g., snapping directly to "Day 2", "Day 3", etc.).

### 3.2. Temporal Shifting & Alpha Cross-Fade Protocol

1. **Active Time Probe**: The controller inspects the selected valid UTC timestamp $T_{\text{valid}}$ relative to current system time $T_0$.
2. **Resolution Mode Switch**:
   * If $(T_{\text{valid}} - T_0) \le 24\text{ hours}$, set slider mode to `HOURLY_CONTINUOUS`.
   * If $(T_{\text{valid}} - T_0) > 24\text{ hours}$, set slider mode to `DAILY_DISCRETE` and snap cursor to $\text{Day } D = \lfloor (T_{\text{valid}} - T_0)/24\text{h} \rfloor + 1$.
3. **Layer Mask Interpolation**: When sliding across the $+24\text{h}$ boundary, the engine executes a smooth alpha cross-fade ($\alpha_{\text{radar}}: 1.0 \to 0.0$, $\alpha_{\text{outlook}}: 0.0 \to 1.0$) over 250 milliseconds, avoiding jarring visual jumps.
4. **Data Prefetching**: The background worker pre-fetches SPC GeoJSON polygons for $D+1$ and $D-1$ to ensure instantaneous rendering during loop playback.

---

## 4. Data Ingestion and Projection Alignment

Merging real-time MRMS radar grids with multi-day SPC outlook polygons and NBM probabilistic fields requires unified coordinate transformation inside the C++ core (`core/`).

### Projection Alignment Matrix

| Dataset | Native Coordinates | Reprojection Strategy | Grid Alignment Target |
| :--- | :--- | :--- | :--- |
| **NOAA MRMS Radar** | Plain Lat/Lon ($0.01^\circ$ grid) | C++ bilinear reprojection (`spc_reproject`) | Standard Lambert Conformal ($38.5^\circ\text{N}$, $97.5^\circ\text{W}$) |
| **SPC Outlooks (Days 1–8)** | GeoJSON / WGS84 Polygons | Native vector coordinate transform | Scaled Map Viewport Coordinates |
| **NBM Probabilities** | NCEP 2.5 km Lambert Grid | Grid clipping and bounding box alignment | Standard Lambert Conformal |
| **NWS Warnings/Watches** | GeoJSON Polygon Feeds | Real-time vector clipping with halo shaders | Scaled Map Viewport Coordinates |

By reprojecting all incoming raster and vector datasets onto a single, standardized Lambert Conformal projection grid in C++, map borders, city markers, radar echoes, and hazard polygons align perfectly without spatial drift across all zoom levels.

---

## 5. Updated Navigation and `StateConfig` Schema

The reconciliation of the Overview and Outlook pages updates the primary `StateConfig` data contract, URL deep-linking schema, and inter-page navigation routes.

### Updated `StateConfig` Data Contract

```kotlin
enum class PageEnum {
    OVERVIEW_OUTLOOK, // Reconciled Overview & Outlook Hub
    MRMS,            // Volumetric 3D Radar & Rotation
    MODEL,           // Unified REFS / HRRR / GFS Models
    EXTENDED         // Station Meteograms & NBM Bulletins
}

enum class TimelineMode {
    HOURLY_CONTINUOUS, // Day 1 (0–24h) high-res timeline
    DAILY_DISCRETE     // Days 2–8 discrete 24-hour click stops
}

data class StateConfig(
    val page: PageEnum = PageEnum.OVERVIEW_OUTLOOK,
    val product: String = "ref_composite",
    val lat: Double? = null,
    val lon: Double? = null,
    val zoom: Float? = null,
    val run: String = "latest",
    val valid: String? = null, // "now", "f006", "day2", "day3", ..., "day8"
    val dayOffset: Int = 1, // 1 to 8
    val timelineMode: TimelineMode = TimelineMode.HOURLY_CONTINUOUS,
    val overlays: Set<OverlayEnum> = setOf(OverlayEnum.WARNINGS, OverlayEnum.PROBSEVERE_70),
    val station: String? = null
)
```

### Deep-Linking URI Schema Updates

* **Day 1 Severe Overview Link**:
  `simplemodelviewer://view?page=overview_outlook&valid=now&overlays=warnings,probsevere_70,spc_tornado`
* **Day 3 SPC Tornado Outlook Link**:
  `simplemodelviewer://view?page=overview_outlook&valid=day3&product=spc_tornado&lat=35.2201&lon=-97.4423&zoom=8.0`

---

## 6. Engineering Implementation Checklist

The following tasks outline the developer action items required across system modules to complete the page reconciliation:

| Module | Technical Component | Action Item | Status |
| :--- | :--- | :--- | :--- |
| **`shared`** | `StateConfig.kt` | Update `PageEnum` to merge `OVERVIEW` and `OUTLOOK` into `OVERVIEW_OUTLOOK`, and add `TimelineMode`. | Pending |
| **`shared`** | `DeepLinkParser.kt` | Update URI string tokenizer to handle `page=overview_outlook` and `valid=day2...day8` click-stop aliases. | Pending |
| **`androidApp`** | `OverviewOutlookScreen.kt` | Construct unified Jetpack Compose screen with adaptive dual-resolution slider (1h ticks for Day 1; 24h click stops for Days 2–8). | Pending |
| **`androidApp`** | `HeaderNavigationMenu.kt` | Reduce top-level page selection menu buttons from five to four items. | Pending |
| **`core`** | `spc_reproject.cpp` | Verify Lambert Conformal grid mapping accuracy for combined SPC Day 1–8 polygon overlays over NBM rasters. | Pending |
