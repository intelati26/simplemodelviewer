package io.github.intelati26.simplemodelview

import android.content.Context
import android.content.res.Configuration
import simplemodelview.Core
import simplemodelview.View
import simplemodelview.Sector

/** The theme the bare map is drawn for (it can be wanted before the page has said which one it shows). */
internal fun systemDark(context: Context): Boolean =
    context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

/** A view of [sector] about 1100 pixels wide, for a page that does not know its picture's grid before the data is in. */
internal fun plannedView(core: Core, sector: Sector): View {
    val middle = Math.toRadians((sector.south + sector.north) / 2)
    val cell = (sector.east - sector.west) * 111_000.0 * kotlin.math.cos(middle) / 1100
    val grid = core.planLambertBox(sector.west, sector.south, sector.east, sector.north, cell)
    return View(sector.name, 0, 0, grid.columns, grid.rows, 1, 1, grid)
}
