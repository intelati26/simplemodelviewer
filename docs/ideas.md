# Ideas

A running list, so an idea survives a crash or a closed session. One or two lines each; a longer sketch gets its own file and a link.

## Combine pages

- **MRMS + Analysis** into one "now" page. Analysis has 12 surface fields (temperature, dewpoint, humidity, wind, gust, pressure, visibility, ceiling, cloud and more), the last 6 hours every 15 minutes, and hourly history; MRMS already draws some of the same analysis under the radar (temperature fill; temperature, dewpoint and humidity lines).
  - Step 1 (built): MRMS' surface fill can be any analysis field, not only temperature, and wind or gust barbs go over the radar. Not on the globe yet (the barbs).
  - Step 2 (built): the Analysis fields are a group in the MRMS product picker (an analysis field as the main picture, radar as an overlay), with history in the Loop menu (24 hours to 30 days, picked dates; radar from the AWS bucket). Radar older than late 2020 would need another source (IEM images); not wanted for now.
  - Step 3: retire the Analysis page once nothing is missing. Checked both ways on 2026-12-01 (code, and the emulator for the items marked tested).
    - On the radar page now (tested): the 12 fields as a group, hourly history from 2013 and the picked dates, the 6-hour loop (Loop menu), the source on the Valid line, the T / Td / RH buttons (colored: they are the line key), the time picker (wheels for year, month, day and hour; a time with no file says so and shows the closest), the arrows stepping among the 12 fields, the Analysis page's line and second-pane choices taken over once, compare of two fields, the globe, a shared picture with its key.
    - Still to do: **prefetch for analysis loops** (each frame is downloaded when drawn, so a loop stalls frame by frame); a missing analysis frame is a full error screen with Retry, where the Analysis page gave a notice and marked "(no file)" in its time list.
    - Small fix left: Loop > Pick dates allows dates back to 2013 for radar products (the archive starts 2020-10-14; the time picker limits it correctly). Done 2026-12-02: the download status line for analysis frames, the source named in the picture's header, the source moved off the crowded Valid line to the times line.
    - Not checked: the redraw of an analysis field zoomed in; a loop video of one; the main analysis picture's sharpness against the Analysis page's (about 2.1 km cells, nearest, against the native grid drawn smooth).
    - Differences to know about, not gaps: the radar page opens on radar and keeps 3 hours of frames by default (Analysis: 6); temperatures follow the unit setting; the Contours setting does not draw the field's own lines (the buttons do); the same 6 MB messages are shared through one disk cache, so a field and its lines are not downloaded twice.
  - **MRMS time picker** (built: tap "Valid at ..." under the title), like the NSSL viewer's (not a list): UTC year, month, day, hour and minute fields, the minutes snapping to the product's scan interval, step buttons beside them (2 min, 4 min, 10 min, 30 min, 1 hr, 6 hr, 1 dy), "Current Time" and an auto-update tick. In the app: opens the scan nearest the time picked (archive back to 2020-10-14; analysis fields every 15 min, hourly further back), and the steps move by that size.
  - Cheaper alternative: keep both pages and add "same time" hop buttons, as between GFS and REFS.
- **Overview + Outlook**, the same way (sketched in conversation: they repeat each other).

## Overlays

- **A general REFS overlay** (floated 2026-12-03). First version built: the radar page, Overlays > REFS guidance (thunder 1 h / 4 h / rest of the convective day; GREFS tornado, wind and hail 4 h / 24 h), labeled contours from the newest run with the scan's time, in exports and on the globe. Still open: the REFS neighborhood probabilities (reflectivity, updraft helicity and the like), the other pages, more than one at a time.

## Now / location page

- **A "ladder" of decision cards for one place** (floated 2026-12-03). Built: a "Now" card on top of Today, closed to one summary from a decision tree (warning, lightning within 20 km, clearing within 30 minutes, 1-hour thunder 10%, watch or rest-of-day 40%), opening to the steps and evidence. Still open: arrival time, flood clearing from observed water, a held all-clear after a warning expires, overnight wake (the drafts are kept outside this repository).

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
