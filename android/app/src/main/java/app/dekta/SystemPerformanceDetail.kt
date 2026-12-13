package app.dekta

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun SystemPerformanceDetail(tile: Tile, stats: Event.Stats, history: List<Float>) {
    val widget = tile.widget
    val accent = tile.tint.palette().accent
    val value = meterValue(widget, stats)
    val facts = when (widget) {
        Widget.CPU -> cpuFacts(stats)
        Widget.RAM -> ramFacts(stats)
        Widget.GPU -> gpuFacts(stats)
        else -> emptyList()
    }
    val model = when (widget) {
        Widget.CPU -> stats.cpuBrand
        Widget.GPU -> stats.gpuAdapters.singleOrNull()?.name.orEmpty()
        else -> ""
    }
    val detailsTitle = "${widget.label} details"
    val primaryGpu = stats.gpuAdapters.indices.maxByOrNull { stats.gpuAdapters[it].dedicatedTotalBytes }

    @Composable
    fun Details(modifier: Modifier = Modifier) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            if (widget == Widget.GPU) {
                if (primaryGpu != null) {
                    GpuAdapterDetail(stats.gpuAdapters[primaryGpu], accent)
                } else {
                    DetailCard {
                        Text("GPU memory", style = DektaText.rowTitle)
                        Text("Memory counters are unavailable from this host.", style = DektaText.supporting)
                    }
                }
            }
            PerformanceFacts(detailsTitle, facts)
        }
    }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 620.dp) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                PerformanceChart(widget, value, model, history, accent, Modifier.weight(1.2f))
                Details(Modifier.weight(1f))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                PerformanceChart(widget, value, model, history, accent)
                Details()
            }
        }
    }

    when (widget) {
        Widget.CPU -> stats.cpuDetail?.logicalUsage?.takeIf { it.isNotEmpty() }?.let { CoreUsage(it, accent) }
        Widget.GPU -> stats.gpuAdapters.forEachIndexed { index, adapter ->
            if (index != primaryGpu) {
                GpuAdapterDetail(adapter, accent)
            }
        }
        else -> Unit
    }
}

@Composable
private fun PerformanceChart(
    widget: Widget,
    value: Float?,
    model: String,
    history: List<Float>,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val colors = LocalDektaColors.current
    DetailCard(modifier) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text("${widget.label} utilization", style = DektaText.rowTitle)
                if (model.isNotBlank()) {
                    Text(model, style = DektaText.caption, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Text(percentText(value), style = DektaText.metricLarge)
        }
        if (history.size >= 2) {
            LineAreaChart(
                series = history,
                latestValueFraction = value,
                accent = accent,
                modifier = Modifier.fillMaxWidth().height(176.dp),
            )
        } else {
            ThinProgressBar(value ?: 0f, accent = accent)
            Text("Collecting usage history…", style = DektaText.caption, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun PerformanceFacts(
    title: String,
    facts: List<Pair<String, String>>,
    modifier: Modifier = Modifier,
) {
    val colors = LocalDektaColors.current
    DetailCard(modifier) {
        Text(title, style = DektaText.rowTitle)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth >= 335.dp) 3 else 2
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                facts.chunked(columns).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        row.forEach { (label, value) ->
                            Column(
                                Modifier.weight(1f)
                                    .background(colors.surfacePressed, MaterialTheme.shapes.small)
                                    .padding(Spacing.sm),
                                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                            ) {
                                Text(label, style = DektaText.caption, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(value, style = DektaText.supporting.copy(fontFeatureSettings = "tnum"), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CoreUsage(logicalUsage: List<Float>, accent: Color) {
    val colors = LocalDektaColors.current
    DetailCard {
        Text("Logical processors", style = DektaText.rowTitle)
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            logicalUsage.forEachIndexed { index, usage ->
                Column(
                    Modifier.width(72.dp)
                        .background(colors.surfacePressed, MaterialTheme.shapes.small)
                        .padding(Spacing.sm),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    Text("CPU ${index + 1}", style = DektaText.caption, color = colors.onSurfaceVariant)
                    Text(percentText(usage), style = DektaText.supporting)
                    ThinProgressBar(usage, accent = accent)
                }
            }
        }
    }
}

@Composable
private fun GpuAdapterDetail(adapter: Event.GpuAdapterStats, accent: Color) {
    DetailCard {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(adapter.name, Modifier.weight(1f), style = DektaText.rowTitle)
            if (adapter.usage != null) Text(percentText(adapter.usage), style = DektaText.metricUnit)
        }
        MemoryUsage("Dedicated VRAM", adapter.dedicatedUsedBytes, adapter.dedicatedTotalBytes, accent)
        MemoryUsage("Shared GPU memory", adapter.sharedUsedBytes, adapter.sharedTotalBytes, accent)
        if (adapter.engines.isNotEmpty()) {
            Text("GPU engines", style = DektaText.sectionLabel)
            adapter.engines.forEach { engine ->
                PerformanceBar(engineLabel(engine.name), percentText(engine.usage), engine.usage, accent)
            }
        }
    }
}

@Composable
private fun MemoryUsage(label: String, used: Long?, total: Long, accent: Color) {
    val value = when {
        used != null && total > 0 -> "${formatBytes(used)} / ${formatBytes(total)}"
        used != null -> formatBytes(used)
        total > 0 -> "${formatBytes(total)} capacity"
        else -> "—"
    }
    val fraction = used?.takeIf { total > 0 }?.let { (it.toDouble() / total).toFloat() }
    PerformanceBar(label, value, fraction, accent)
}

@Composable
private fun PerformanceBar(label: String, value: String, fraction: Float?, accent: Color) {
    val colors = LocalDektaColors.current
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(label, Modifier.weight(1f), style = DektaText.supporting)
            Text(value, style = DektaText.supporting, color = colors.onSurfaceVariant)
        }
        if (fraction != null) ThinProgressBar(fraction, accent = accent)
    }
}

private fun engineLabel(name: String): String = when (name) {
    "VideoDecode" -> "Video decode"
    "VideoEncode" -> "Video encode"
    "VideoProcessing" -> "Video processing"
    else -> name.replace('_', ' ')
}

private fun cpuFacts(stats: Event.Stats) = listOf(
    "Current clock" to if (stats.cpuMhz > 0) "%.2f GHz".format(stats.cpuMhz / 1000.0) else "—",
    "Temperature" to temperatureValue(stats.cpuTempC),
    "Physical cores" to (stats.cpuDetail?.physicalCores?.toString() ?: "—"),
    "Logical processors" to (stats.cpuCores.takeIf { it > 0 }?.toString() ?: "—"),
    "Processes" to (stats.cpuDetail?.processes?.toString() ?: "—"),
    "Threads" to (stats.cpuDetail?.threads?.toString() ?: "—"),
    "Handles" to (stats.cpuDetail?.handles?.toString() ?: "—"),
    "Uptime" to detailedDuration(stats.uptimeSecs),
)

private fun ramFacts(stats: Event.Stats): List<Pair<String, String>> {
    val detail = stats.ramDetail
    val available = detail?.availableBytes ?: (stats.ramTotalBytes - stats.ramUsedBytes).coerceAtLeast(0)
        .takeIf { stats.ramTotalBytes > 0 }
    return listOf(
        "In use" to bytesOrDash(stats.ramUsedBytes.takeIf { stats.ramTotalBytes > 0 }),
        "Available" to bytesOrDash(available),
        "Total" to bytesOrDash(stats.ramTotalBytes.takeIf { it > 0 }),
        "System cache" to bytesOrDash(detail?.systemCacheBytes),
        "Commit charge" to bytesOrDash(detail?.commitUsedBytes),
        "Commit limit" to bytesOrDash(detail?.commitLimitBytes),
        "Commit peak" to bytesOrDash(detail?.commitPeakBytes),
        "Paged pool" to bytesOrDash(detail?.pagedPoolBytes),
        "Nonpaged pool" to bytesOrDash(detail?.nonpagedPoolBytes),
    ) + if (stats.swapTotalBytes > 0) listOf(
        "Swap used" to formatBytes(stats.swapUsedBytes),
        "Swap total" to formatBytes(stats.swapTotalBytes),
    ) else emptyList()
}

private fun gpuFacts(stats: Event.Stats) = listOf(
    "Active engine" to stats.gpuEngine.takeIf { it.isNotBlank() }?.let(::engineLabel).orEmpty().ifBlank { "—" },
    "Temperature" to temperatureValue(stats.gpuTempC),
    "Adapters" to (stats.gpuAdapters.size.takeIf { it > 0 }?.toString() ?: "—"),
)

private fun temperatureValue(value: Float?): String =
    value?.takeIf(Float::isFinite)?.let { "${it.roundToInt()} °C" } ?: "—"

private fun bytesOrDash(bytes: Long?): String = bytes?.let(::formatBytes) ?: "—"
