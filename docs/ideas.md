# Ideas

A running list, so an idea survives a crash or a closed session. One or two lines each; a longer sketch gets its own file and a link.

## Combine pages

- **MRMS + Analysis** into one "now" page. Analysis has 12 surface fields (temperature, dewpoint, humidity, wind, gust, pressure, visibility, ceiling, cloud and more), the last 6 hours every 15 minutes, and hourly history; MRMS already draws some of the same analysis under the radar (temperature fill; temperature, dewpoint and humidity lines).
  - Step 1 (built): MRMS' surface fill can be any analysis field, not only temperature, and wind or gust barbs go over the radar. Not on the globe yet (the barbs).
  - Step 2 (built): the Analysis fields are a group in the MRMS product picker (an analysis field as the main picture, radar as an overlay), with history in the Loop menu (24 hours to 30 days, picked dates; radar from the AWS bucket). Radar older than late 2020 would need another source (IEM images); not wanted for now.
  - Step 3: retire the Analysis page once nothing is missing.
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
