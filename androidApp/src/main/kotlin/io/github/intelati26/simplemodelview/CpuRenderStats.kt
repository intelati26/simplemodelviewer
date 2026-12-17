package io.github.intelati26.simplemodelview

/**
 * How often the old CPU picture ([MapRenderer.render]) was drawn since the app started, by part, product and calling line: what is left to move to the GPU before that path can
 * go. Shown under Settings → Developer ("CPU pictures"), where it can be copied; every draw is also in Logcat (tag CpuRender).
 */
object CpuRenderStats {
    private val counts = LinkedHashMap<String, Int>()

    @Synchronized
    fun record(part: String, product: String, gpuTried: Boolean, caller: String?) {
        val key = "$part $product${if (gpuTried) " (GPU tried)" else ""} <- ${caller ?: "?"}"
        counts[key] = (counts[key] ?: 0) + 1
        android.util.Log.d("CpuRender", key)
    }

    /** The lines, most often first ("12 x All td2m <- RefsViewModel.render:797"). */
    @Synchronized
    fun lines(): List<String> = counts.entries.sortedByDescending { it.value }.map { "${it.value} x ${it.key}" }

    @Synchronized
    fun reset() = counts.clear()
}
