package simplemodelview

import java.io.File
import kotlin.test.Test

/**
 * Writes what the app's catalog makes of a store's metadata (every product, its fold, and the arrays each built product reads) as JSON, for `scripts/viewer-audit.py`.
 * It runs only when VIEWER_AUDIT_DIR (a folder with each store's .zmetadata saved as `<store>.json`: refs-spc, grefs-4hr, grefs-24hr, refsct-1hr, refsct-4hr, refsct-full;
 * a missing file is skipped) and VIEWER_AUDIT_OUT are set; otherwise it does nothing.
 */
class ViewerAuditDump {
    private fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    @Test fun dump() {
        val dir = System.getenv("VIEWER_AUDIT_DIR") ?: return
        val out = System.getenv("VIEWER_AUDIT_OUT") ?: return
        val arrays = StoreKind.values().flatMap { kind ->
            val f = File(dir, kind.filePrefix + ".json")
            if (f.exists()) parseZMetadata(f.readText(), kind).values else emptyList()
        }
        val products = Catalog.build(arrays)
        val sb = StringBuilder("{\"products\":[")
        sb.append(products.joinToString(",") { p ->
            val f = Folds.parse(p.id)
            "{\"id\":${q(p.id)},\"title\":${q(p.title)},\"group\":${q(p.group)},\"fold\":${if (f == null) "null" else q(f.entry.id)},\"foldDefault\":${if (f == null) "null" else q(f.entry.defaults.first())},\"foldValues\":[${(f?.values ?: emptyList()).joinToString(",") { q(it) }}]}"
        })
        sb.append("],\"arrays\":[").append(arrays.joinToString(",") { a ->
            val f = Folds.parse(a.name)
            "{\"name\":${q(a.name)},\"dims\":${a.dims.size},\"fold\":${if (f == null) "null" else q(f.entry.id)},\"foldDefault\":${if (f == null) "null" else q(f.entry.defaults.first())}}"
        })
        sb.append("],\"reads\":{")
        val reads = LinkedHashMap<String, List<String>>()
        for (level in WindProducts.levels) reads[WindProducts.id(level)] = WindProducts.sources(level).toList()
        reads[WindProducts.id(WindProducts.STACK)] = WindProducts.stackSources()
        reads[CloudTotal.ID] = CloudTotal.sources
        for (s in PaintballLines.specs) reads[s.id] = listOfNotNull(s.mask, s.field, s.source.takeIf { it.isNotEmpty() })
        sb.append(reads.entries.joinToString(",") { (k, v) -> "${q(k)}:[${v.joinToString(",") { q(it) }}]" }).append("}}")
        File(out).writeText(sb.toString())
    }
}
