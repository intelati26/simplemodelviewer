# Forecast graph: settings for the card and the widget, edited separately

Status: sketch, nothing built. Written before any code so the shape can be argued with first.

## The problem

The forecast graph (the Today card, the home-screen widget) is one drawing with a growing pile of switches: a length, "classic colors", a background and opacity (widget only), the strips under it, a temperature overlay in the top panel. Each new thing is a chip in the card or a row in the widget's setup screen, and the two have drifted apart:

- the card keeps its choices in the Today page's preferences (`today_meteo_hours`, `today_meteo_classic`);
- each widget keeps its own (`meteogram_place_<id>`, `meteogram_hours_<id>`, `meteogram_style_<id>`, `meteogram_opacity_<id>`);
- what the card should show (the day buttons drive its window, the strips appear under a day) is nothing the widget can choose.

The graphs in the screenshot that started this (the wX-style page: Temperature, Wind, Pressure, Humidity, each its own bar with its own header and its own options) show where this goes: every bar has options, so there will be many. Putting them all on the card as chips, and again in the widget's setup, does not scale.

## The idea: a graph profile

A **profile** is the whole description of one graph: which bars it has, in what order, and the options of each bar. There are two kinds of owner:

| Owner | Where it lives | Default |
| --- | --- | --- |
| The Today card | the app's preferences, one profile | what the card shows now (sky, temperature, strips under a day) |
| Each widget | the preferences, one profile per widget id | sky and temperature, no strips |

They are edited in the same editor, but each owner has its own copy: changing the card never moves a widget, and the other way round. A widget's editor has a "copy from the card" button, and the card's has "reset".

### What a profile holds

```
Profile
  length        Day (follows the day buttons) | 24 h | 2 d | 3 d | 5 d | 7 d | 10 d
  look          Auto (follows the app) | Classic | Dark | Light | Black
  background    opacity 0-100 (widget only; the card has the card's own)
  bars          ordered list of Bar
Bar
  kind          sky | temperature | pressure | humidity | strips
  on            true / false
  weight        relative height (1 to 3)
  options       by kind, below
```

### The bars and their options

| Bar | What it draws | Options |
| --- | --- | --- |
| Sky | cloud cover band, rain bars, wind and gusts | which of the four layers (clouds, rain, wind, gusts); the temperature line over it (on/off); rain bar width (auto, 1, 3, 6, 12 h) |
| Temperature | temperature, dewpoint, the change from a day earlier | dewpoint (on/off); the day-earlier fill (on/off); the freezing line (on/off); the scale (auto, fixed range) |
| Humidity | relative humidity line | the line only; a band at 30% (dry) |
| Pressure | sea-level pressure line | units (hPa, inHg); shown only where the data reaches (see below) |
| Strips | thunder, gusts, rain, one cell an hour | which of the three rows; the gust ladder (the line it is colored against) |

Things that are not bars, and stay profile-wide: the day labels along the bottom, the "now" line, the tap-to-read cursor.

Fewer options per bar than it sounds: most of them are on/off. The editor shows a bar as one row (name, on/off, drag handle), and an options list opens under a row only when it is tapped.

## What the data can give each bar

This decides which bars exist at all in a given place and length.

| Bar | Source | Reach |
| --- | --- | --- |
| Sky | NWS grid (cloud cover, rain amount, wind, gust); the NBM bulletins past the grid | grid hourly to about 6.5 days, then 12-hourly to 10 days |
| Temperature | same | same |
| Humidity | NWS grid `relativeHumidity` (hourly); the bulletins have no humidity, so it can be worked from temperature and dewpoint | hourly to about 6.5 days; later from temperature and dewpoint |
| Strips | NWS grid thunder, gust and precipitation chance | hourly, the grid's reach only (so Days 1 to 3, as now) |
| Pressure | **no source on the NWS grid.** The Extended page gets it from the GFS (one small NOMADS box per column, 100 or more requests) | too heavy for a widget's background refresh |

So pressure is the one real cost. Options, cheapest first:

1. Leave pressure out of the widget, offer it on the card only (the card already pays for the GFS columns on the Extended page, and could share that cache).
2. Offer it on both, but the widget reads at most every 3 hours and only 3-hourly columns.
3. Leave it out until a cheap source turns up.

The sketch assumes option 1.

## The editor

One composable, `GraphProfileEditor(profile, owner)`, used in two places:

- **Card:** a "Customize" button at the bottom of the card opens it as a bottom sheet. The length chips and the "Classic colors" chip that are on the card today move into it (the length chips can stay on the card as the quick choice; only the less used things move).
- **Widget:** the setup screen (and the reconfigure option) shows the same editor with the widget-only rows added on top: the place, the background and its opacity.

Rows, top to bottom:

```
Length          [Day] [24 h] [2 d] [3 d] [5 d] [7 d] [10 d]
Look            [Auto] [Classic] [Dark] [Light] [Black]
Background      (widget) opacity ----o-----  preview swatch

Bars            drag to reorder
  [x] Sky            >
  [x] Temperature    >
  [ ] Humidity       >
  [ ] Pressure       >      (card only)
  [x] Strips         >      (a day length only)

[Copy from the card]   [Reset]
```

A preview of the graph at the top of the editor, drawn with the same code, updates as things change (it is the widget's real bitmap for a widget).

## Storage

One JSON string per profile (kotlinx serialization is already in the app), under `graph_profile_card` and `graph_profile_widget_<id>`, with a `version` field so a later change can read an older one.

Migration on first read: if the new key is absent, build the profile from the old keys (`today_meteo_hours`, `today_meteo_classic`; for a widget `meteogram_hours_<id>`, `meteogram_style_<id>`, `meteogram_opacity_<id>`), save it, leave the old keys alone for one release. The settings backup carries the new keys (`SettingsBackup`), and a widget id is not portable, so a restored widget profile is offered as "the last widget's" rather than matched by id.

## Drawing

`drawMeteogram` takes the profile instead of its pile of flags (`classic`, `strips`, `legend`, `window`). It lays the bars out top to bottom by weight, the strips band and the day-label band have fixed heights. Short heights drop bars in a fixed order of priority (strips, pressure, humidity, then the temperature overlay and the labels on the others) so a one-row widget still reads, which is what the compact rules do now.

Each bar is its own small function that gets a rectangle and the profile's options, so a new bar is one function and one row in the editor.

## What the card and the widget still share

The data (`Meteogram`, one read per place), the colors, the drawing. Only the profile differs. A widget and the card for the same place read the data once if they refresh together; they do not today and do not need to.

## Not in the first version

- Per-bar colors (only the looks).
- More than the five bars.
- Per-bar scales other than auto and a fixed range.
- Sharing a profile by link or in the backup between devices beyond the backup file.

## Open questions

1. **Pressure on the widget** (the options above): card only, or both with a slower read?
2. **Day length on a widget.** The card's Day follows the day buttons. A widget has none: "Day" there could mean "today's convective day", or be left out of its length choice. Leaning to "today's, then tomorrow's after 6 a.m. local when the day ends".
3. **Humidity past the grid.** Worked from temperature and dewpoint of the bulletins (a dewpoint spread gives a decent figure), or stop the bar where the grid stops?
4. **Where "Customize" sits** on the card: at the bottom (out of the way) or as an icon at the card's top right (found sooner).
5. **One editor or two**: the card's sheet and the widget's screen are the same composable here; if the widget's needs differ more than the three extra rows, split them.

## Build order, if this goes ahead

1. `GraphProfile` and its JSON, with the migration from the old keys, and tests (shared module, no Android).
2. `drawMeteogram` reads a profile; the card and the widget build the default profile of today's look. Nothing changes on screen.
3. The editor and the "Customize" sheet on the card.
4. The widget's setup screen on the same editor; per-widget profiles.
5. New bars one at a time: humidity, then pressure (card only).
