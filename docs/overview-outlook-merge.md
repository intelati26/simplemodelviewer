# Overview + Outlook: merge sketch

2026-12-03. A sketch, nothing built. The page keeps the name Overview; the Outlook page goes away.

## Layout

```
Overview            CONUS v   Reload   ...
[ Alerts ] [ Day 1 ] [ Day 2 ] [ Day 3 ] [ Days 4-8 ]

Alerts tab                    Day 1-3 tab
  map                           [Categorical][Tornado][Wind][Hail][Rain]
  summary lines                 issued ... valid ...
  [ Hazard | Region ]           map (tap: read the point)
  > Tornado  2 warn, 1 watch    legend (tap a name: open its region)
  > Flooding 12                 Your places: ...
  heights & winds               NWS products by hazard, gusts, fire weather
                                forecasters' discussion

Days 4-8 tab
  five small severe-chance maps with dates (tap one: large, tap to read)
  [Severe chance][Excessive rain (days 4-5)]
  Your places: only the days that put a place in an area
  the Days 4-8 discussion
```

## Rules

- "Now" tab becomes "Alerts", so that "Now" means your place only.
- A map tap reads the point; zooming stays on the legend names.
- "Your places" and the maps work with a region picked as well as nationwide.
- Today's links open the Day tab they were about.
- A map that could not be read says so; it is never drawn as empty.

## Order of work

1. Alerts list grouped by hazard or region, severity inside, collapsing (works on today's Overview).
2. Day 1-3: outlook kind chips, tap reading, issued/valid, places line, discussion.
3. Days 4-8 tab.
4. Point the page menu, Today's links and the saved start page at Overview; remove Outlook.

The Outlook page stays until 2 and 3 have been tried on the phone.

## To settle

- Does the discussion sit above or below the NWS products on a day tab?
- Heights & winds: Alerts tab only, or on every day tab (as now)?
