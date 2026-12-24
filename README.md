# simplemodelview

Radar, severe weather outlooks and forecast models on one Android phone, straight from NOAA and other public data. No account, no ads.

**[Download the latest beta](https://github.com/intelati26/simplemodelview/releases)** · Android 8 or newer · the app updates itself

> Unofficial and experimental. It can be late, incomplete or wrong. For warnings, use [weather.gov](https://www.weather.gov).

## Screens

| Today | Extended | Radar (MRMS) |
|:---:|:---:|:---:|
| <img src="docs/screenshots/today.webp" width="240" alt="Today: the risk and forecast graph for a place"> | <img src="docs/screenshots/extended.webp" width="240" alt="Extended: an 11-day table and graphs"> | <img src="docs/screenshots/mrms.webp" width="240" alt="Radar with rotation tracks and warnings"> |
| Risk and forecast for your place | 11 days in graphs and a table | Live radar, rotation, hail, warnings |

| Overview | REFS | HRRR / RRFS |
|:---:|:---:|:---:|
| <img src="docs/screenshots/overview.webp" width="240" alt="Overview: a national map over a list of alerts"> | <img src="docs/screenshots/refs.webp" width="240" alt="REFS: ensemble reflectivity with hail chances"> | <img src="docs/screenshots/hourly.webp" width="240" alt="HRRR: 500 mb heights and winds"> |
| Alerts and outlooks, Days 1 to 8 | SPC's storm ensemble, to 60 hours | Hourly high-resolution models |

| Compare | NBM | GFS / AIFS |
|:---:|:---:|:---:|
| <img src="docs/screenshots/compare.webp" width="240" alt="Compare: radar beside a model"> | <img src="docs/screenshots/nbm.webp" width="240" alt="NBM: temperature across the country"> | <img src="docs/screenshots/gfs.webp" width="240" alt="GFS: sea level pressure on a globe"> |
| Which model matches the radar | National Blend, to 11 days | Global models, to 16 days |

New here? Choose **Simple** for five pages: Today, Extended, Radar, Overview and REFS.

**On every map:** tap for a value, loop, save places, share a picture or video, flat map or globe.
**Also:** home-screen widgets.

## Privacy

The app has no server and collects nothing. It asks the data sources directly:

- A place's location goes to NOAA's weather services for its forecast.
- A place search goes to Wikipedia and OpenStreetMap.
- An email address is optional. If you set one, it goes with every request the app makes, so a provider can reach you.

## Build

Needs the Android SDK and NDK, with `ANDROID_HOME` set.

```bash
./gradlew :androidApp:assembleDebug
```

```bash
./gradlew :shared:jvmTest :androidApp:testDebugUnitTest
```

| Folder | What |
|---|---|
| `androidApp/` | The app (Kotlin, Compose, OpenGL ES) |
| `shared/` | Data sources, products and colors (Kotlin) |
| `core/` | Decoding and drawing (C++) |

More: [technical notes](docs/technical-notes.md) · [ideas](docs/ideas.md) · [Android Auto](docs/android-auto.md)

## License

GPLv3 ([COPYING](COPYING)). Data and code credits: [NOTICE](NOTICE).
