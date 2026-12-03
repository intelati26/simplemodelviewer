package simplemodelview

/** The Alerts list: its items sorted into collapsing groups by hazard or by region, the most severe first both among the groups and inside each. */
object AlertGroups {
    enum class By { Hazard, Region }
    enum class Kind { Alert, Discussion, Statement }
    class Item(val alert: DangerAlert, val kind: Kind = Kind.Alert)

    /** A group: [items] in order, its [counts] in words, and whether it starts [open] (it holds an emergency or a dangerous warning). */
    class Group(val title: String, val counts: String, val items: List<Item>, val open: Boolean)

    const val NO_AREA = "No area given"

    /** 0 emergency, 1 dangerous warning, 2 other warning, 3 watch, 4 discussion, 5 statement. */
    fun level(i: Item): Int = when {
        i.kind == Kind.Discussion -> 4
        i.kind == Kind.Statement -> 5
        i.alert.isWarning && i.alert.tier >= 3 -> 0
        i.alert.isWarning && i.alert.tier >= 1 -> 1
        i.alert.isWarning -> 2
        else -> 3
    }

    /** The hazard of an item: from the event of a warning or watch; of a discussion or statement from its words, and "Other" where they do not say. */
    fun hazard(i: Item): String {
        val a = i.alert
        val words = (if (i.kind == Kind.Alert) a.event else "${a.event} ${a.note} ${a.headline}" + if (i.kind == Kind.Statement) " ${a.description}" else "").lowercase()
        fun has(vararg w: String) = w.any { it in words }
        return when {
            has("tornado") -> "Tornado"
            has("flood", "excessive rain", "heavy rain", "wpc", "precipitation discussion", "mpd") -> "Flooding"
            has("winter", "snow", "blizzard", "ice storm", "freezing") -> "Winter"
            has("fire", "red flag") -> "Fire"
            has("severe", "thunderstorm") -> "Severe thunderstorm"
            else -> "Other"
        }
    }

    fun group(items: List<Item>, by: By, region: (DangerAlert) -> String?): List<Group> {
        val order = compareBy<Item> { level(it) }.thenByDescending { Danger.rank(it.alert) }
        return items.groupBy { if (by == By.Hazard) hazard(it) else region(it.alert) ?: NO_AREA }
            .map { (title, list) -> val sorted = list.sortedWith(order); Group(title, counts(sorted), sorted, level(sorted.first()) <= 1) }
            .sortedWith(Comparator { a, b -> order.compare(a.items.first(), b.items.first()).takeIf { it != 0 } ?: a.title.compareTo(b.title) })
    }

    /** "2 warnings, 1 watch, 3 discussions". */
    private fun counts(items: List<Item>): String {
        fun of(n: Int, one: String, many: String) = if (n == 0) null else "$n ${if (n == 1) one else many}"
        return listOfNotNull(
            of(items.count { level(it) <= 2 }, "warning", "warnings"),
            of(items.count { level(it) == 3 && it.alert.isWatch }, "watch", "watches"),
            of(items.count { level(it) == 3 && !it.alert.isWatch }, "other", "others"),
            of(items.count { it.kind == Kind.Discussion }, "discussion", "discussions"),
            of(items.count { it.kind == Kind.Statement }, "statement", "statements"),
        ).joinToString(", ")
    }
}
