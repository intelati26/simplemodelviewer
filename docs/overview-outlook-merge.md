# Overview + Outlook: merge sketch

2026-12-03. A sketch; steps 1 to 3 are built (2026-12-04), 4 too (2026-12-09). The page keeps the name Overview; the Outlook page goes away.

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
                                (the discussion: Day 1 only, see below)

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

## Settled 2026-12-04

- Mesoscale discussions: Day 1 tab only, below the outlooks and maps. In the list there only emergency and tagged warnings stand above them, as on the Alerts list.
- Days 4-8 keeps its tab.

- The forecasters' outlook text is always available somewhere.
- A discussion shows its graphic as well as the outline on our map: SPC's mesoscale discussions and WPC's precipitation discussions alike. The radar page's reader already loads it (`AlertShape.imageUrl`): reuse that.

## To settle

- Where the outlook text sits: proposed for every day, at the bottom of each tab, collapsed to headline and summary.
- With excessive rain picked: fetch WPC's own forecast text (new), or keep the fixed explanation?
- Heights & winds: Alerts tab only, or on every day tab (as now)?

## Step 2 as built (2026-12-04)

- Day tabs have the chips All (everything together, as before), then that day's outlooks. The sketch started at Categorical; All was added so nothing on the old map is lost.
- Outlook text is at the foot of every day tab. WPC's rainfall text is not fetched: Rain shows the explainer.
- Heights & winds are unchanged, under the map.

## Step 3 as built (2026-12-04)

- Days 4-8: five small severe-chance maps with dates and the highest level in words; a tap puts that day on the large map, where a tap reads a point.
- Severe chance / Rain chips on Days 4 and 5. Your places lists only days that put one in an area. SPC's Days 4-8 text is at the foot. No heights & winds bar here.
- Not yet seen with a risk area drawn (every day was empty when built).


## Settled 2026-12-09

- Rain shows WPC's own Excessive Rainfall Discussion (AFOS QPFERD from the Iowa Mesonet, one product with sections for Day 1, Day 2, Day 3 and Days 4 and 5), the section of the day shown; the fixed explainer stays only while it loads or if it fails.
- Heights & winds is an Advanced-mode button; in Simple mode the time bar stays and the page shows the watches and warnings only.
- Days 1 to 5 have a "Map:" dropdown: Both (the default: SPC's outlook with WPC's rain as solid risk color plus dotted blue), Convective, Rainfall. On Days 1 to 3 the chips beside it (All, Categorical, Tornado, Wind, Hail) choose the convective map; the Rain chip is gone. The choice is remembered. Days 6 to 8 have no rain, so no dropdown.
