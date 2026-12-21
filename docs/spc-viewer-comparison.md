# SPC REFS viewer against the app

Generated 2026-12-21 by `scripts/viewer-audit.py` from SPC's viewer code (`spc-refs-viewer.js`) and the app's catalog (`ViewerAuditDump`). Nothing here is hand-judged: each line is computed, so the document is regenerated, not edited.

## In short

- The viewer has 100 groups, 220 layers and 174 distinct arrays. The store has 215; the app lists 203 products (some built from several arrays).
- **Every array the viewer names is in the app.** Nothing the viewer draws is missing as a field.
- **Groups:** 41 are a single array; of the 59 with several, 12 are read together by one app product, 12 are one fold entry (its chips are the choices), 6 partly, and 29 draw layers over a fill that the app has as separate products.
- The remaining gap is the companion layers (shear, MSLP and winds, freezing line and so on): listed below.

## Arrays

Named by the viewer but in none of the six stores (`wind_adj_prob` is the adjusted wind probability of the viewer, not in any run checked; `flat` and `radial` are options of the ice-accretion layers, not arrays): `flat`, `grefs-24hr/wind_adj_prob`, `grefs-4hr/wind_adj_prob`, `radial`.

In the store but never named by the viewer: `frzr_qpf_24h_acc_overlap12h_prob_t>0p060`, `ptype_consensus`, `qpf_06h_acc`, `qpf_24h_acc_overlap12h`, `stp_fixed_24h_max_overlap12h_mean`, `uh25_24h_max_overlap12h`, `uh25min_24h_min_overlap12h`. The app lists all of them.

## Group by group

How to read the last column: *together* = one app product reads all of the group's arrays (the viewer's layers and ours are one view); *one fold entry* = the group's arrays are the chips of one picker entry; *layers over a fill* = the viewer draws the extra arrays as layers over the fill, the app has each as its own product.

| Viewer group | Layers (off by default in italics) | Status | App |
|---|---|---|---|
| Mean 500 mb Heights and Winds | 500 mb Wind Speed (Ensemble Mean); 500 mb Height (Ensemble Mean); *500 mb Temperature (Ensemble Mean)*; 500 mb Wind (Ensemble Mean) | partly | wind500_mean reads 3 of 4; not drawn with it: t500_mean |
| Mean 700 mb Heights and Winds | 700 mb Wind Speed (Ensemble Mean); 700 mb Height (Ensemble Mean); *700 mb Temperature (Ensemble Mean)*; *700-500 mb Lapse Rate (Ensemble Mean)*; 700 mb Wind (Ensemble Mean) | partly | wind700_mean reads 3 of 5; not drawn with it: lr75_mean, t700_mean |
| Mean 850 mb Heights and Winds | 850 mb Wind Speed (Ensemble Mean); 850 mb Height (Ensemble Mean); *850 mb Temperature (Ensemble Mean)*; 850 mb Wind (Ensemble Mean) | partly | wind850_mean reads 3 of 4; not drawn with it: t850_mean |
| Mean 2-m Temperature, 10-m Winds, MSLP | 2-m Temperature (Ensemble Mean); MSLP (Ensemble Mean); 10-m Wind (Ensemble Mean) | layers over a fill | pmsl_mean + t2m_mean + u10m_mean + v10m_mean |
| Mean 2-m Dewpoint, 10-m Winds, MSLP | 2-m Dewpoint Temperature (Ensemble Mean); MSLP (Ensemble Mean); 10-m Wind (Ensemble Mean) | layers over a fill | pmsl_mean + td2m_mean + u10m_mean + v10m_mean |
| Mean Cloud Cover | Low Cloud Cover (Ensemble Mean); Mid Cloud Cover (Ensemble Mean); High Cloud Cover (Ensemble Mean) | together | one product, cld_total_mean |
| Mean Precipitable Water, 700 mb Winds | Precipitable Water (Ensemble Mean); *Composite Reflectivity (Ensemble Max > 40 dBZ)*; 700 mb Wind (Ensemble Mean) | partly | wind700_mean reads 2 of 4; not drawn with it: cref_max, pwat_mean |
| Precipitable Water Probability > 0.5 in and < 0.8 in, 700 mb Winds | Precipitable Water (Ensemble Probability > 0.5 in and < 0.8 in); *Composite Reflectivity (Ensemble Max > 40 dBZ)*; 700 mb Wind (Ensemble Mean) | partly | wind700_mean reads 2 of 4; not drawn with it: cref_max, pwat_prob_t>0p500_t<0p800 |
| Paintball Composite Reflectivity > 40 dBZ | Composite Reflectivity (Paintball > 40 dBZ); Composite Reflectivity (40 km NMEP > 40 dBZ) | together | one product, pbl_cref |
| 4-h Max Reflectivity | Reflectivity (Ensemble Maximum); Reflectivity where MUCAPE > 50 J/kg (40 km NMEP > 40 dBZ) | one fold entry | fold-maxref |
| 4-h Max Reflectivity Paintball | Reflectivity where MUCAPE > 50 J/kg (Paintball > 40dBZ); Reflectivity where MUCAPE > 50 J/kg (40 km NMEP > 40 dBZ) | together | one product, maxref1km_mucape_04h_max_overlap_pb_t>040 |
| 24-h Max Reflectivity | Reflectivity (Ensemble Maximum); Reflectivity where MUCAPE > 50 J/kg (40 km NMEP > 40 dBZ) | one fold entry | fold-maxref |
| 24-h Max Reflectivity Paintball | Reflectivity where MUCAPE > 50 J/kg (Paintball > 40dBZ); Reflectivity where MUCAPE > 50 J/kg (40 km NMEP > 40 dBZ) | together | one product, maxref1km_mucape_24h_max_overlap12h_pb_t>040 |
| 4-h Paintball 2-5 km Updraft Helicity > 99.85 percentile | 2-5 km UH (Paintball > 99.85 percentile); 2-5 km UH (40 km NMEP > 99.85 percentile) | together | one product, pbl_uh25 |
| 24-h Paintball 2-5 km Updraft Helicity > 99.85 percentile | 2-5 km UH (Paintball > 99.85 percentile); 2-5 km UH (40 km NMEP > 99.85 percentile) | together | one product, pbl_uh25_24 |
| 4-h Paintball 2-5 km Updraft Helicity > 99.95 percentile | 2-5 km UH (Paintball > 99.95 percentile); 2-5 km UH (40 km NMEP > 99.95 percentile) | together | one product, pbl_uh25_p9995 |
| 24-h Paintball 2-5 km Updraft Helicity > 99.95 percentile | 2-5 km UH (Paintball > 99.95 percentile); 2-5 km UH (40 km NMEP > 99.95 percentile) | together | one product, pbl_uh25_24_p9995 |
| 4-h Max 2-5 km Updraft Helicity | 2-5 km UH (Ensemble Maximum); 2-5 km UH (40 km NMEP > 99.85 percentile); *2-5 km UH (40 km NMEP > 99.95 percentile)* | one fold entry | fold-uh25 |
| 24-h Max 2-5 km Updraft Helicity | 2-5 km UH (Ensemble Maximum); 2-5 km UH (40 km NMEP > 99.85 percentile); *2-5 km UH (40 km NMEP > 99.95 percentile)* | one fold entry | fold-uh25 |
| 4-h Min 2-5 km Updraft Helicity | 2-5 km UH (Ensemble Minimum); 2-5 km UH (40 km NMEP < -35 m²/s²); *2-5 km UH (40 km NMEP < -70 m²/s²)* | one fold entry | fold-uh25min |
| 24-h Min 2-5 km Updraft Helicity | 2-5 km UH (Ensemble Minimum); 2-5 km UH (40 km NMEP < -35 m²/s²); *2-5 km UH (40 km NMEP < -70 m²/s²)* | one fold entry | fold-uh25min |
| 4-h Min/Max 2-5 km Updraft Helicity | 2-5 km UH (Ensemble Minimum); 2-5 km UH (Ensemble Maximum) | layers over a fill | fold-uh25 + fold-uh25min |
| 4-h Min/Max 2-5 km Updraft Helicity | 2-5 km UH (Ensemble Minimum); 2-5 km UH (Ensemble Maximum) | layers over a fill | fold-uh25 + fold-uh25min |
| 4-h Max Updraft Speed | Updraft Speed (Ensemble Maximum); Updraft Speed (40 km NMEP > 20 m/s); *Updraft Speed (40 km NMEP > 30 m/s)* | one fold entry | fold-wmax |
| 4-h Paintball Updraft Speed > 20 m/s | Updraft Speed (Paintball > 20 m/s); Updraft Speed (40 km NMEP > 20 m/s) | together | one product, wmax_04h_max_overlap_pb_t020 |
| 24-h Max Updraft Speed | Updraft Speed (Ensemble Maximum); Updraft Speed (40 km NMEP > 20 m/s); *Updraft Speed (40 km NMEP > 30 m/s)* | one fold entry | fold-wmax |
| 24-h Paintball Updraft Speed > 20 m/s | Updraft Speed (Paintball > 20 m/s); Updraft Speed (40 km NMEP > 20 m/s) | together | one product, wmax_24h_max_overlap12h_pb_t020 |
| 4-h Max 10-m AGL Wind Speed Where Reflectivity > 20 dBZ | 10-m AGL Wind Speed (Ensemble Maximum); 10-m AGL Wind Speed (40 km NMEP > 30 kts); *10-m AGL Wind Speed (40 km NMEP > 50 kts)* | one fold entry | fold-s10m |
| 4-h Paintball 10-m AGL Wind Speed > 30 kts | 10-m AGL Wind Speed (Paintball > 30 kts); 10-m AGL Wind Speed (40 km NMEP > 30 kts) | together | one product, s10m_04h_max_overlap_pb_t030 |
| 24-h Max 10-m AGL Wind Speed Where Reflectivity > 20 dBZ | 10-m AGL Wind Speed (Ensemble Maximum); 10-m AGL Wind Speed (40 km NMEP > 30 kts); *10-m AGL Wind Speed (40 km NMEP > 50 kts)* | one fold entry | fold-s10m |
| 24-h Paintball 10-m AGL Wind Speed > 30 kts | 10-m AGL Wind Speed (Paintball > 30 kts); 10-m AGL Wind Speed (40 km NMEP > 30 kts) | together | one product, s10m_24h_max_overlap12h_pb_t030 |
| Min/Mean/Max Surface-Based CAPE, 0-6 km Shear | SBCAPE; *1-hr Max 2-5 km UH (Ensemble Max > 75 m²/s²)*; *SBCINH (Ensemble Mean)*; *0-6 km Shear Magnitude (Ensemble Mean)*; 0-6 km Shear (Ensemble Mean) | layers over a fill | fold-sbcape + sbcinh_mean + shrmag06_mean + fold-uh25 + ushr06_mean + vshr06_mean |
| Surface-Based CAPE Probability | SBCAPE (Ensemble Probability); *1-hr Max 2-5 km UH (Ensemble Max > 75 m²/s²)*; *SBCINH (Ensemble Mean)*; *0-6 km Shear Magnitude (Ensemble Mean)*; *0-6 km Shear (Ensemble Mean)* | layers over a fill | fold-sbcape + sbcinh_mean + shrmag06_mean + fold-uh25 + ushr06_mean + vshr06_mean |
| Mean Most-Unstable CAPE, 0-6 km Shear | MUCAPE (Ensemble Mean); 1-hr Max 2-5 km UH (Ensemble Max > 75 m²/s²); *0-6 km Shear Magnitude (Ensemble Mean)*; 0-6 km Shear (Ensemble Mean) | layers over a fill | mucape_mean + shrmag06_mean + fold-uh25 + ushr06_mean + vshr06_mean |
| Mean 0-3 km Storm-Relative Helicity | 0-3 km SRH (Ensemble Mean); *1-hr Max 2-5 km UH (Ensemble Max > 75 m²/s²)*; *SBCAPE (Ensemble Mean)* | layers over a fill | fold-sbcape + srh03_mean + fold-uh25 |
| Mean 0-1 km Storm-Relative Helicity | 0-1 km SRH (Ensemble Mean); *1-hr Max 2-5 km UH (Ensemble Max > 75 m²/s²)*; *SBCAPE (Ensemble Mean)* | layers over a fill | fold-sbcape + srh01_mean + fold-uh25 |
| Mean Fixed-Layer Significant Tornado Parameter | Fixed-Layer STP (Ensemble Mean); *1-hr Max 2-5 km UH (Ensemble Max > 75 m²/s²)*; *0-6 km Shear Magnitude (Ensemble Mean)*; *0-6 km Shear (Ensemble Mean)* | layers over a fill | shrmag06_mean + fold-stp + fold-uh25 + ushr06_mean + vshr06_mean |
| Fixed-Layer Significant Tornado Parameter Probability | Fixed-Layer STP (Ensemble Probability); *1-hr Max 2-5 km UH (Ensemble Max > 75 m²/s²)*; *0-6 km Shear Magnitude (Ensemble Mean)*; *0-6 km Shear (Ensemble Mean)* | layers over a fill | shrmag06_mean + fold-stp + fold-uh25 + ushr06_mean + vshr06_mean |
| 1-h QPF and Dominant Precipitation Type | 1-h QPF (Ensemble Mean); *2-m Temperature (Ensemble Mean 32 °F Contour)* | layers over a fill | fold-qpf-amount + t2m_mean |
| 1-h QPF Probability | 1-h QPF (Ensemble Probability) | one fold entry | fold-qpf-prob |
| PM Mean 3-h QPF | 3-h QPF (PM Mean); ?; *?* | layers over a fill | fold-qpf-prob + fold-qpf-amount |
| Mean 3-h QPF | 3-h QPF (Ensemble Mean); ?; *?* | layers over a fill | fold-qpf-amount + fold-qpf-prob |
| Max 3-h QPF | 3-h QPF (Ensemble Max); ?; *?* | layers over a fill | fold-qpf-amount + fold-qpf-prob |
| PM Mean 6-h QPF | 6-h QPF (PM Mean) | one array | fold entry fold-qpf-amount |
| Mean 6-h QPF | 6-h QPF (Ensemble Mean) | one array | fold entry fold-qpf-amount |
| Max 6-h QPF | 6-h QPF (Ensemble Max) | one array | fold entry fold-qpf-amount |
| 6-h QPF Probability | 6-h QPF (Ensemble Probability) | one fold entry | fold-qpf-prob |
| PM Mean 24-h QPF | 24-h QPF (PM Mean) | one array | fold entry fold-qpf-amount |
| Mean 24-h QPF | 24-h QPF (Mean) | one array | fold entry fold-qpf-amount |
| Max 24-h QPF | 24-h QPF (Ensemble Max) | one array | fold entry fold-qpf-amount |
| PM Mean 48-h QPF | 48-h QPF (PM Mean) | one array | fold entry fold-qpf-amount |
| Mean 48-h QPF | 48-h QPF (Ensemble Mean) | one array | fold entry fold-qpf-amount |
| Max 48-h QPF | 48-h QPF (Ensemble Max) | one array | fold entry fold-qpf-amount |
| Fosberg Index Min/Mean/Max | Fosberg Index; *2-m Temperature (Ensemble Mean 32 °F Contour)*; *2-m Temperature (Ensemble Mean 60 °F Contour)* | layers over a fill | fold-fosberg + t2m_mean |
| Fosberg Index Probability | Fosberg Index (Ensemble Probability); *2-m Temperature (Ensemble Mean 32 °F Contour)*; *2-m Temperature (Ensemble Mean 60 °F Contour)* | layers over a fill | fold-fosberg + t2m_mean |
| 2-m Relative Humidity Min/Mean/Max, 10-m Winds [mph] | 2-m RH (Ensemble Mean); 10-m Winds (Ensemble Mean) | layers over a fill | fold-rh + u10m_mean + v10m_mean |
| 10-m Gusts Min/Mean/Max, 10-m Winds [mph] | 10-m Gusts; *2-m Temperature (Ensemble Mean 32 °F Contour)*; *2-m Temperature (Ensemble Mean 60 °F Contour)*; 10-m Winds (Ensemble Mean) | layers over a fill | fold-gust + t2m_mean + u10m_mean + v10m_mean |
| 1-h Max 10-m Winds Min/Mean/Max, 10-m Winds [mph] | 10-m Gusts; *2-m Temperature (Ensemble Mean 32 °F Contour)*; *2-m Temperature (Ensemble Mean 60 °F Contour)*; 10-m Winds (Ensemble Mean) | layers over a fill | fold-s10m-1h + t2m_mean + u10m_mean + v10m_mean |
| Joint Wind/RH Probability | Wind/RH (Ensemble Probability); *2-m Temperature (Ensemble Mean 32 °F Contour)*; *2-m Temperature (Ensemble Mean 60 °F Contour)* | layers over a fill | fold-rhwind + t2m_mean |
| Mean, 40-km NMEP 6-h QPF | 6-h QPF (Ensemble Mean); ?; *?* | layers over a fill | fold-qpf-amount + fold-qpf-prob |
| 1-h Snowfall | 1-h Snowfall (Ensemble Mean) | one array | product |
| 1-h Snowfall Probability | 1-h Snowfall Probability | layers over a fill | snow_01h_acc_prob_t>001 + snow_01h_acc_prob_t>002 |
| Blizzard Probability | Blizzard Probability; *2-m Temperature (Ensemble Mean 32 °F Contour)* | layers over a fill | fold-bliz + t2m_mean |
| 12-h Snowfall PM Mean | 12-h Snowfall (Ensemble PM Mean) | one array | product |
| 12-h Snowfall Max | 12-h Snowfall (Ensemble Max) | one array | product |
| 12-h Snowfall Mean | 12-h Snowfall (Ensemble Mean) | one array | product |
| 12-h Snowfall Probability | 12-h Snowfall (Ensemble Probability) | layers over a fill | snow_12h_acc_prob_t>004 + snow_12h_acc_prob_t>008 + snow_12h_acc_prob_t>012 |
| 24-h Snowfall PM Mean | 24-h Snowfall (Ensemble PM Mean) | one array | product |
| 24-h Snowfall Max | 24-h Snowfall (Ensemble Max) | one array | product |
| 24-h Snowfall Mean | 24-h Snowfall (Ensemble Mean) | one array | product |
| 24-h Snowfall Probability | 24-h Snowfall (Ensemble Probability) | layers over a fill | snow_24h_acc_overlap12h_prob_t>004 + snow_24h_acc_overlap12h_prob_t>008 + snow_24h_acc_overlap12h_prob_t>012 |
| Mean 3-hr FRAM-Estimated Ice Accretion | 3-h FRAM Ice Accretion (Ensemble Mean) | layers over a fill | flat + frzr_fram_03h_acc_mean + radial |
| Mean 24-hr FRAM-Estimated Ice Accretion | 24-h FRAM Ice Accretion (Ensemble Mean) | layers over a fill | flat + frzr_fram_24h_acc_overlap12h_mean + radial |
| Mean 3-hr Freezing Rain QPF | 3-h Freezing Rain QPF (Ensemble Mean) | one array | product |
| Max 3-hr Freezing Rain QPF | 3-h Freezing Rain QPF (Ensemble Max) | one array | product |
| 3-hr Freezing Rain QPF Probability > 0.06 in | 3-h Freezing Rain QPF (Ensemble Probability > 0.06 in) | one array | product |
| Mean 24-hr Freezing Rain QPF | 24-h Freezing Rain QPF (Ensemble Mean) | one array | product |
| Max 24-hr Freezing Rain QPF | 24-h Freezing Rain QPF (Ensemble Max) | one array | product |
| 4-h Tornado Probability [%] | GREFS 4-h Tornado Probability; GREFS 4-h Tornado Probability-labels | one array | product |
| 4-h Wind Probability [%] | GREFS 4-h Wind Probability; GREFS 4-h Wind Probability-labels | one array | product |
| 4-h Hail Probability [%] | GREFS 4-h Hail Probability; GREFS 4-h Hail Probability-labels | one array | product |
| 24-h Tornado Probability [%] | GREFS 24-h Tornado Probability; GREFS 24-h Tornado Probability-labels | one array | product |
| 24-h Wind Probability [%] | GREFS 24-h Wind Probability; GREFS 24-h Wind Probability-labels | one array | product |
| 24-h Hail Probability [%] | GREFS 24-h Hail Probability; GREFS 24-h Hail Probability-labels | one array | product |
| 1-h Thunder Probability [%] | REFSCT 1-h Thunder Probability | one array | product |
| 4-h Thunder Probability [%] | REFSCT 4-h Thunder Probability | one array | product |
| Remainder of Convective Day Thunder Probability [%] | REFSCT Remainder of Convective Day Thunder Probability | one array | product |
| 4-h Tornado Probability [%] | REFS Nadocast 4-h Tornado Probability; REFS Nadocast 4-h Tornado Probability-labels | one array | product |
| 4-h Hail Probability [%] | REFS Nadocast 4-h Hail Probability; REFS Nadocast 4-h Hail Probability-labels | one array | product |
| 4-h Wind Probability [%] | REFS Nadocast 4-h Wind Probability; REFS Nadocast 4-h Wind Probability-labels | one array | product |
| 4-h Adjusted Wind Probability [%] | REFS Nadocast 4-h Adjusted Wind Probability; REFS Nadocast 4-h Adjusted Wind Probability-labels | one array | NOT IN STORE |
| 24-h Tornado Probability [%] | REFS Nadocast 24-h Tornado Probability; REFS Nadocast 24-h Tornado Probability-labels | one array | product |
| 24-h Hail Probability [%] | REFS Nadocast 24-h Hail Probability; REFS Nadocast 24-h Hail Probability-labels | one array | product |
| 24-h Wind Probability [%] | REFS Nadocast 24-h Wind Probability; REFS Nadocast 24-h Wind Probability-labels | one array | product |
| 24-h Adjusted Wind Probability [%] | REFS Nadocast 24-h Adjusted Wind Probability; REFS Nadocast 24-h Adjusted Wind Probability-labels | one array | NOT IN STORE |
| 24-h Tornado Probability [%] | REFS Vancil 24-h Tornado Probability; REFS Vancil 24-h Tornado Probability-labels | one array | product |
| 24-h Hail Probability [%] | REFS Vancil 24-h Hail Probability; REFS Vancil 24-h Hail Probability-labels | one array | product |
| 24-h Wind Probability [%] | REFS Vancil 24-h Wind Probability; REFS Vancil 24-h Wind Probability-labels | one array | product |
| Composite Reflectivity | Composite Reflectivity; *2-5 km UH (40 km NMEP > 99.85 percentile)*; *2-5 km UH (40 km NMEP > 99.95 percentile)*; *Updraft Speed (40 km NMEP > 20 m/s)*; *Updraft Speed (40 km NMEP > 30 m/s)* | layers over a fill | fold-cref + fold-uh25 + fold-wmax |
| 4-h Max 2-5 km Updraft Helicity | 2-5 km Updraft Helicity (4-h Min); 2-5 km Updraft Helicity (4-h Max); Composite Reflectivity > 40 dBZ; 0-3 km Updraft Helicity > 100 m²/s²; *2-5 km UH (40 km NMEP > 99.85 percentile)* | partly | pbl_uh25 reads 2 of 5; not drawn with it: cref, uh03_04h_max_overlap, uh25min_04h_min_overlap |

## Layers the viewer draws over a fill that the app does not draw as layers

Arrays named in a viewer layer that no app code reads beyond listing them (the fill arrays of each group excluded), with the groups that draw them. Another threshold in the same fold entry as the fill (a neighborhood line of the same field) is a chip of that entry in the app, so it is not listed; an array that is in another entry (the 1-h helicity maximum, smoothed SBCAPE) is listed because the app has it as a product but does not draw it over the fill.

| Array | Drawn in the viewer over | Layer |
|---|---|---|
| `cref_max` | Mean Precipitable Water, 700 mb Winds; Precipitable Water Probability > 0.5 in and < 0.8 in, 700 mb Winds | Composite Reflectivity (Ensemble Max > 40 dBZ) |
| `lr75_mean` | Mean 700 mb Heights and Winds | 700-500 mb Lapse Rate (Ensemble Mean) |
| `pmsl_mean` | Mean 2-m Dewpoint, 10-m Winds, MSLP; Mean 2-m Temperature, 10-m Winds, MSLP | MSLP (Ensemble Mean) |
| `qpf_03h_acc_nmep_r013_t>001` | Max 3-h QPF; Mean 3-h QPF; PM Mean 3-h QPF | ? |
| `qpf_03h_acc_nmep_r013_t>003` | Max 3-h QPF; Mean 3-h QPF; PM Mean 3-h QPF | ? |
| `qpf_06h_acc_nmep_r013_t>0p100` | Mean, 40-km NMEP 6-h QPF | ? |
| `qpf_06h_acc_nmep_r013_t>0p250` | Mean, 40-km NMEP 6-h QPF | ? |
| `sbcape_smooth_mean` | Mean 0-1 km Storm-Relative Helicity; Mean 0-3 km Storm-Relative Helicity | SBCAPE (Ensemble Mean) |
| `sbcinh_mean` | Min/Mean/Max Surface-Based CAPE, 0-6 km Shear; Surface-Based CAPE Probability | SBCINH (Ensemble Mean) |
| `shrmag06_mean` | Fixed-Layer Significant Tornado Parameter Probability; Mean Fixed-Layer Significant Tornado Parameter; Mean Most-Unstable CAPE, 0-6 km Shear; Min/Mean/Max Surface-Based CAPE, 0-6 km Shear; Surface-Based CAPE Probability | 0-6 km Shear Magnitude (Ensemble Mean) |
| `t500_mean` | Mean 500 mb Heights and Winds | 500 mb Temperature (Ensemble Mean) |
| `t700_mean` | Mean 700 mb Heights and Winds | 700 mb Temperature (Ensemble Mean) |
| `t850_mean` | Mean 850 mb Heights and Winds | 850 mb Temperature (Ensemble Mean) |
| `u10m_mean` | 1-h Max 10-m Winds Min/Mean/Max, 10-m Winds [mph]; 10-m Gusts Min/Mean/Max, 10-m Winds [mph]; 2-m Relative Humidity Min/Mean/Max, 10-m Winds [mph]; Mean 2-m Dewpoint, 10-m Winds, MSLP; Mean 2-m Temperature, 10-m Winds, MSLP | 10-m Wind (Ensemble Mean) |
| `uh03_04h_max_overlap` | 4-h Max 2-5 km Updraft Helicity | 0-3 km Updraft Helicity > 100 m²/s² |
| `uh25_01h_max_max` | Fixed-Layer Significant Tornado Parameter Probability; Mean 0-1 km Storm-Relative Helicity; Mean 0-3 km Storm-Relative Helicity; Mean Fixed-Layer Significant Tornado Parameter; Mean Most-Unstable CAPE, 0-6 km Shear; Min/Mean/Max Surface-Based CAPE, 0-6 km Shear; Surface-Based CAPE Probability | 1-hr Max 2-5 km UH (Ensemble Max > 75 m²/s²) |
| `ushr06_mean` | Fixed-Layer Significant Tornado Parameter Probability; Mean Fixed-Layer Significant Tornado Parameter; Mean Most-Unstable CAPE, 0-6 km Shear; Min/Mean/Max Surface-Based CAPE, 0-6 km Shear; Surface-Based CAPE Probability | 0-6 km Shear (Ensemble Mean) |
| `v10m_mean` | 1-h Max 10-m Winds Min/Mean/Max, 10-m Winds [mph]; 10-m Gusts Min/Mean/Max, 10-m Winds [mph]; 2-m Relative Humidity Min/Mean/Max, 10-m Winds [mph]; Mean 2-m Dewpoint, 10-m Winds, MSLP; Mean 2-m Temperature, 10-m Winds, MSLP | 10-m Wind (Ensemble Mean) |
| `vshr06_mean` | Fixed-Layer Significant Tornado Parameter Probability; Mean Fixed-Layer Significant Tornado Parameter; Mean Most-Unstable CAPE, 0-6 km Shear; Min/Mean/Max Surface-Based CAPE, 0-6 km Shear; Surface-Based CAPE Probability | 0-6 km Shear (Ensemble Mean) |
| `wmax_04h_max_overlap_nmep_r013_t030` | Composite Reflectivity | Updraft Speed (40 km NMEP > 30 m/s) |

## Where a group opens

The viewer has one menu entry per window or statistic; the app folds many of them into one entry with chips. "Differs" below means the app's entry opens on another chip than the viewer's entry does, which is the fold, not a missing product.

| Viewer group | Viewer opens | App entry opens | |
|---|---|---|---|
| Mean Cloud Cover | `cld_low_mean` | `cld_total_mean` | differs |
| Paintball Composite Reflectivity > 40 dBZ | `cref_pb_t040` | `pbl_cref` | differs |
| 4-h Max Reflectivity | `maxref1km_04h_max_overlap_max` | `maxref1km_04h_max_overlap_max` | same |
| 4-h Max Reflectivity Paintball | `maxref1km_mucape_04h_max_overlap_pb_t>040` | `maxref1km_04h_max_overlap_max` | differs |
| 24-h Max Reflectivity | `maxref1km_24h_max_overlap12h_max` | `maxref1km_04h_max_overlap_max` | differs |
| 24-h Max Reflectivity Paintball | `maxref1km_mucape_24h_max_overlap12h_pb_t>040` | `maxref1km_04h_max_overlap_max` | differs |
| 4-h Paintball 2-5 km Updraft Helicity > 99.85 percentile | `uh25_04h_max_overlap_pb_t>99.85p` | `uh25_04h_max_overlap_max` | differs |
| 24-h Paintball 2-5 km Updraft Helicity > 99.85 percentile | `uh25_24h_max_overlap12h_pb_t>99.85p` | `uh25_04h_max_overlap_max` | differs |
| 4-h Paintball 2-5 km Updraft Helicity > 99.95 percentile | `uh25_04h_max_overlap_pb_t>99.95p` | `uh25_04h_max_overlap_max` | differs |
| 24-h Paintball 2-5 km Updraft Helicity > 99.95 percentile | `uh25_24h_max_overlap12h_pb_t>99.95p` | `uh25_04h_max_overlap_max` | differs |
| 4-h Max 2-5 km Updraft Helicity | `uh25_04h_max_overlap_max` | `uh25_04h_max_overlap_max` | same |
| 24-h Max 2-5 km Updraft Helicity | `uh25_24h_max_overlap12h_max` | `uh25_04h_max_overlap_max` | differs |
| 4-h Min 2-5 km Updraft Helicity | `uh25min_04h_min_overlap_min` | `uh25min_04h_min_overlap_min` | same |
| 24-h Min 2-5 km Updraft Helicity | `uh25min_24h_min_overlap12h_min` | `uh25min_04h_min_overlap_min` | differs |
| 4-h Min/Max 2-5 km Updraft Helicity | `uh25min_04h_min_overlap_min` | `uh25min_04h_min_overlap_min` | same |
| 4-h Min/Max 2-5 km Updraft Helicity | `uh25min_24h_min_overlap12h_min` | `uh25min_04h_min_overlap_min` | differs |
| 4-h Max Updraft Speed | `wmax_04h_max_overlap_max` | `wmax_04h_max_overlap_max` | same |
| 4-h Paintball Updraft Speed > 20 m/s | `wmax_04h_max_overlap_pb_t020` | `wmax_04h_max_overlap_max` | differs |
| 24-h Max Updraft Speed | `wmax_24h_max_overlap12h_max` | `wmax_04h_max_overlap_max` | differs |
| 24-h Paintball Updraft Speed > 20 m/s | `wmax_24h_max_overlap12h_pb_t020` | `wmax_04h_max_overlap_max` | differs |
| 4-h Max 10-m AGL Wind Speed Where Reflectivity > 20 dBZ | `s10m_04h_max_overlap_max` | `s10m_04h_max_overlap_max` | same |
| 4-h Paintball 10-m AGL Wind Speed > 30 kts | `s10m_04h_max_overlap_pb_t030` | `s10m_04h_max_overlap_max` | differs |
| 24-h Max 10-m AGL Wind Speed Where Reflectivity > 20 dBZ | `s10m_24h_max_overlap12h_max` | `s10m_04h_max_overlap_max` | differs |
| 24-h Paintball 10-m AGL Wind Speed > 30 kts | `s10m_24h_max_overlap12h_pb_t030` | `s10m_04h_max_overlap_max` | differs |
| Min/Mean/Max Surface-Based CAPE, 0-6 km Shear | `sbcape_min` | `sbcape_mean` | differs |
| Surface-Based CAPE Probability | `sbcape_prob_t>500` | `sbcape_mean` | differs |
| Mean Fixed-Layer Significant Tornado Parameter | `stp_fixed_mean` | `stp_fixed_mean` | same |
| Fixed-Layer Significant Tornado Parameter Probability | `stp_fixed_prob_t>001` | `stp_fixed_mean` | differs |
| 1-h QPF and Dominant Precipitation Type | `qpf_01h_acc_mean` | `qpf_06h_acc_mean` | differs |
| 1-h QPF Probability | `qpf_01h_acc_prob_t>0p010` | `qpf_06h_acc_prob_t>0p010` | differs |
| PM Mean 3-h QPF | `qpf_03h_acc_pmmean` | `qpf_06h_acc_mean` | differs |
| Mean 3-h QPF | `qpf_03h_acc_mean` | `qpf_06h_acc_mean` | differs |
| Max 3-h QPF | `qpf_03h_acc_max` | `qpf_06h_acc_mean` | differs |
| PM Mean 6-h QPF | `qpf_06h_acc_pmmean` | `qpf_06h_acc_mean` | differs |
| Mean 6-h QPF | `qpf_06h_acc_mean` | `qpf_06h_acc_mean` | same |
| Max 6-h QPF | `qpf_06h_acc_max` | `qpf_06h_acc_mean` | differs |
| 6-h QPF Probability | `qpf_06h_acc_prob_t>0p010` | `qpf_06h_acc_prob_t>0p010` | same |
| PM Mean 24-h QPF | `qpf_24h_acc_overlap12h_pmmean` | `qpf_06h_acc_mean` | differs |
| Mean 24-h QPF | `qpf_24h_acc_overlap12h_mean` | `qpf_06h_acc_mean` | differs |
| Max 24-h QPF | `qpf_24h_acc_overlap12h_max` | `qpf_06h_acc_mean` | differs |
| PM Mean 48-h QPF | `qpf_48h_acc_overlap12h_pmmean` | `qpf_06h_acc_mean` | differs |
| Mean 48-h QPF | `qpf_48h_acc_overlap12h_mean` | `qpf_06h_acc_mean` | differs |
| Max 48-h QPF | `qpf_48h_acc_overlap12h_max` | `qpf_06h_acc_mean` | differs |
| Fosberg Index Min/Mean/Max | `fosberg_min` | `fosberg_max` | differs |
| Fosberg Index Probability | `fosberg_prob_t>050` | `fosberg_max` | differs |
| 2-m Relative Humidity Min/Mean/Max, 10-m Winds [mph] | `rh2m_min` | `rh2m_min` | same |
| 10-m Gusts Min/Mean/Max, 10-m Winds [mph] | `gust_min` | `gust_max` | differs |
| 1-h Max 10-m Winds Min/Mean/Max, 10-m Winds [mph] | `s10m_01h_max_min` | `s10m_01h_max_max` | differs |
| Joint Wind/RH Probability | `rh2m_s10m_prob_t<035_t>010` | `rh2m_s10m_prob_t<020_t>015` | differs |
| Mean, 40-km NMEP 6-h QPF | `qpf_06h_acc_mean` | `qpf_06h_acc_mean` | same |
| Blizzard Probability | `bliz_prob_t<0p250_t>035_t>0p010` | `bliz_prob_t<0p250_t>035_t>0p010` | same |
| Composite Reflectivity | `cref` | `cref_max` | differs |
| 4-h Max 2-5 km Updraft Helicity | `uh25min_04h_min_overlap` | `uh25min_04h_min_overlap_min` | differs |


## Not in SPC REFS

Products the app lists whose id is no array the viewer names (computed). They are the app's own: built from several store arrays, or a member-probability / single-member way of drawing a viewer array.

| Product id | Title |
|---|---|
| `wind500_mean` | 500 mb Wind Speed, Barbs and Height (ensemble mean) |
| `wind700_mean` | 700 mb Wind Speed, Barbs and Height (ensemble mean) |
| `wind850_mean` | 850 mb Wind Speed, Barbs and Height (ensemble mean) |
| `heightwind` | Heights and Winds: 500 / 700 / 850 mb over a color of your choice (ensemble mean) |
| `cld_total_mean` | Total Cloud Cover (approximate, from low, mid and high) |
| `wind500_rh2m_mean` | 500 mb Height and Wind Barbs over 2-m relative humidity |
| `wind500_t2m_mean` | 500 mb Height and Wind Barbs over 2-m temperature |
| `wind500_td2m_mean` | 500 mb Height and Wind Barbs over 2-m dewpoint |
| `wind500_tlev_mean` | 500 mb Height and Wind Barbs over Temperature at the level |
| `wind700_rh2m_mean` | 700 mb Height and Wind Barbs over 2-m relative humidity |
| `wind700_t2m_mean` | 700 mb Height and Wind Barbs over 2-m temperature |
| `wind700_td2m_mean` | 700 mb Height and Wind Barbs over 2-m dewpoint |
| `wind700_tlev_mean` | 700 mb Height and Wind Barbs over Temperature at the level |
| `wind850_rh2m_mean` | 850 mb Height and Wind Barbs over 2-m relative humidity |
| `wind850_t2m_mean` | 850 mb Height and Wind Barbs over 2-m temperature |
| `wind850_td2m_mean` | 850 mb Height and Wind Barbs over 2-m dewpoint |
| `wind850_tlev_mean` | 850 mb Height and Wind Barbs over Temperature at the level |
| `windstack_mean` | 500 mb Height with 850 / 700 / 500 mb Wind Barbs |
| `windstack_rh2m_mean` | 500 mb Height with 850 / 700 / 500 mb Wind Barbs over 2-m relative humidity |
| `windstack_t2m_mean` | 500 mb Height with 850 / 700 / 500 mb Wind Barbs over 2-m temperature |
| `windstack_td2m_mean` | 500 mb Height with 850 / 700 / 500 mb Wind Barbs over 2-m dewpoint |
| `windstack_tlev_mean` | 500 mb Height with 850 / 700 / 500 mb Wind Barbs over Temperature at the level |
| `stp_fixed_24h_max_overlap12h_mean` | stp fixed 24h max overlap12h mean |
| `frzr_qpf_24h_acc_overlap12h_prob_t>0p060` | 24-h Freezing Rain QPF > 0.06 in (ensemble probability) |
| `pbl_cref` | Composite Reflectivity > 40 dBZ, Member Probability Contours |
| `pbl_uh25` | 2-5 km UH > 99.85 percentile (4-h Max), Member Probability Contours |
| `pbl_uh25_24` | 2-5 km UH > 99.85 percentile (24-h Max), Member Probability Contours |
| `pbl_uh25_24_p9995` | 2-5 km UH > 99.95 percentile (24-h Max), Member Probability Contours |
| `pbl_uh25_p9995` | 2-5 km UH > 99.95 percentile (4-h Max), Member Probability Contours |
| `qpf_06h_acc` | 6-h QPF (one member) |
| `qpf_24h_acc_overlap12h` | qpf 24h acc overlap12h |
| `uh25_24h_max_overlap12h` | uh25 24h max overlap12h |
| `uh25min_24h_min_overlap12h` | uh25min 24h min overlap12h |

Not products, also not in the viewer: the member chooser's "All members" (REFS M04, MPAS-RN and MPAS-HT2 added to SPC's field), the member view chips (Both / REFS only / MPAS only / SPC only), the 24-h gap-fill and the Compare page.
