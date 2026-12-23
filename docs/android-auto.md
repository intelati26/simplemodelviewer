# Android Auto (weather category)

The phone app also contains a car app, `WeatherCarService`, built with the Car App Library (`androidx.car.app:app`). It is declared in the **weather**
category, in which an app may draw its own map (radar, temperature, wind) on the car display and show a short content pane beside it.

## Status

**Tabled (owner, 2026-12-23).** A real car needs the Google Play route (see "Trying it"), and the owner does not want the developer account cost for now. The owner also tried the F-Droid build of RoadTripRadar, another Car App Library app, and it did not work in the car, as that rule predicts. The code stays in; nothing more is planned until the owner brings it up.

This is an **initial sketch**. It compiles in CI but has not been run on a car or on the Desktop Head Unit, so the host may reject a template
or a button that the library accepts at build time.

Google's weather category left beta on 2025-05-21: apps in it can be published to production ([What's new](https://developer.android.com/training/cars/whats-new), checked 2026-12-23).
Before a launch, read the current [car app quality rules](https://developer.android.com/docs/quality-guidelines/car-app-quality?category=weather): a May 2026 rule (TH-1) wants light and dark themes
from apps that theme Car App Library 1.9+ components, and there are August 2026 changes we have not read.

## What it does now

- One screen (`RadarCarScreen`): the newest MRMS scan fills the map surface (drawn by the same `MapRenderer` as the phone's MRMS page, through
  `CarRadar`), with a pane beside it (product, scan time and age, sector, a "not for safety decisions" line).
- Buttons: previous / next product (composite reflectivity, 60-minute rotation track, hail size, VIL), next sector (CONUS and the meso sectors),
  Refresh. The scan is looked for again every two minutes while the screen is showing.
- Still pictures only: no loop. A moving picture does not belong on a driver's display, and the car app quality rules for weather apps are strict
  about distraction.

## Not done yet

- Overlays (warnings and watches, the SPC outlook, LightningCast) and contours on the car map.
- A sector around the car's location (needs the location permission and the library's location API).
- Pan and zoom (`SurfaceCallback.onScroll` / `onScale` and a `MapController` action strip).
- A release host allowlist review (`createHostValidator` allows any host in debug builds and the library's sample list in release builds).
- The Play Console side: declaring the app as a car app in the weather category and the car app quality review.

## Trying it

**A side-loaded build does not show in a real car.** Android Auto's "Unknown sources" developer setting does not cover Car App Library apps: for a car it has to
come from Google Play (internal app sharing or an internal test track is enough). See [Test Android apps for cars](https://developer.android.com/training/cars/testing).
Without Play, use the Desktop Head Unit:

1. Install a debug build on a phone with Android Auto, enable developer mode in Android Auto's settings, and start the head unit server from its menu.
2. On a computer, `adb forward tcp:5277 tcp:5277` and run the Desktop Head Unit (from the Android SDK's `extras/google/auto`).
3. Open "simplemodelview" from the launcher on the head unit.

## Files

`WeatherCarService.kt` (service and host validator), `RadarCarScreen.kt` (template and surface drawing), `CarRadar.kt` (loading and drawing the scan),
`res/xml/automotive_app_desc.xml`, and the service, permission (`androidx.car.app.MAP_TEMPLATES`) and meta-data in `AndroidManifest.xml`.
