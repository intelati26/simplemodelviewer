# Ideas

A running list, so an idea survives a crash or a closed session. One or two lines each; a longer sketch gets its own file and a link.

## Combine pages

- **MRMS + Analysis** into one "now" page. Analysis has 12 surface fields (temperature, dewpoint, humidity, wind, gust, pressure, visibility, ceiling, cloud and more), the last 6 hours every 15 minutes, and hourly history; MRMS already draws some of the same analysis under the radar (temperature fill; temperature, dewpoint and humidity lines).
  - Step 1 (built): MRMS' surface fill can be any analysis field, not only temperature, and wind or gust barbs go over the radar. Not on the globe yet (the barbs).
  - Step 2 (built): the Analysis fields are a group in the MRMS product picker (an analysis field as the main picture, radar as an overlay), with history in the Loop menu (24 hours to 30 days, picked dates; radar from the AWS bucket). Radar older than late 2020 would need another source (IEM images); not wanted for now.
  - Step 3: retire the Analysis page once nothing is missing. Audit of 2026-12-01: everything on it is now on the radar page (6-hour loop from the Loop menu, the source on the Valid line, the T / Td / RH buttons, the time picker, stepping within the 12 fields, its saved choices taken over) except **prefetch for analysis loops** (each analysis frame is downloaded when it is drawn, so a loop stalls frame by frame), and a missing frame is an error rather than marked in a list.
  - **MRMS time picker** (built: tap "Valid at ..." under the title), like the NSSL viewer's (not a list): UTC year, month, day, hour and minute fields, the minutes snapping to the product's scan interval, step buttons beside them (2 min, 4 min, 10 min, 30 min, 1 hr, 6 hr, 1 dy), "Current Time" and an auto-update tick. In the app: opens the scan nearest the time picked (archive back to 2020-10-14; analysis fields every 15 min, hourly further back), and the steps move by that size.
  - Cheaper alternative: keep both pages and add "same time" hop buttons, as between GFS and REFS.
- **Overview + Outlook**, the same way (sketched in conversation: they repeat each other).

## Open from earlier work

- Compare panes: numbered 1 and 2, and the product pickers choose which pane the product goes into (built).
- Forecast graph: the card and the widget set up separately ([sketch](forecast-graph-settings.md)).
- MRMS temperature bar: range lines for dewpoint and relative humidity too.
- Settings: shorter explanations in Display.
- Model pages: the one-line time bar of the MRMS page.

## Parked

- GLM total lightning (a new file format to read; the MRMS strikes are cloud-to-ground only).
- mPING reports (waiting on a key).
- [NOMADS SPC products](nomads-spc-post.md).
- A [stable release channel](update-channels.md).
