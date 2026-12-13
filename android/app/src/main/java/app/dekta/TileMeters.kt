package app.dekta

import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Base64
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp as lerpDp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
internal fun Clock(tile: Tile, palette: TilePalette, showLabels: Boolean) {
    val wide = tile.cols >= 2
    val tall = tile.rows >= 2
    val showSeconds = wide || tall
    val now by produceState(LocalDateTime.now(), showSeconds) {
        while (true) {
            val current = LocalDateTime.now()
            value = current
            if (showSeconds) {
                val intoSecond = current.nano / 1_000_000L
                delay((1_000L - intoSecond).coerceAtLeast(50L))
            } else {
                val intoMinute = current.second * 1000L + current.nano / 1_000_000L
                delay((60_000L - intoMinute).coerceAtLeast(1L))
            }
        }
    }
    // Localized short/medium time follows the phone's 12/24-hour setting.
    val timeFormat = remember(showSeconds) {
        DateTimeFormatter.ofLocalizedTime(if (showSeconds) FormatStyle.MEDIUM else FormatStyle.SHORT)
    }
    val dateFormat = remember(wide, tall) {
        DateTimeFormatter.ofPattern(if (wide || tall) "EEEE, d MMM" else "EEE d MMM")
    }
    val zoneCode = remember {
        ZoneId.systemDefault().getDisplayName(TextStyle.SHORT, Locale.getDefault())
    }
    val zoneFull = remember {
        ZoneId.systemDefault().getDisplayName(TextStyle.FULL, Locale.getDefault())
    }
    val bottomText = when {
        wide && tall -> if (showLabels && tile.label.isNotBlank() && !tile.label.equals("Clock", true)) {
            "${tile.label} · $zoneFull"
        } else zoneFull
        showLabels && tile.label.isNotBlank() && !tile.label.equals("Clock", true) -> "${tile.label} · $zoneCode"
        else -> zoneCode
    }
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = now.format(dateFormat).uppercase(),
            color = palette.accent,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = now.format(timeFormat),
            color = MaterialTheme.colorScheme.onSurface,
            style = (if (wide && tall) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall)
                .copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = bottomText,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun Meter(tile: Tile, palette: TilePalette, connection: Connection) {
    val tokens = LocalDektaColors.current
    val wide = tile.cols >= 2
    val tall = tile.rows >= 2
    val allStats by connection.stats.collectAsStateWithLifecycle()
    val stats = remember(allStats, tile.widget, wide, tall) {
        allStats.sliceFor(tile.widget, wide = wide, tall = tall)
    }
    val disk = if (tile.widget == Widget.Disk) resolveDisk(tile, stats) else null
    val value = if (disk != null) disk.usedFraction else meterValue(tile.widget, stats)
    val graph = wide && tall &&
        (tile.widget != Widget.Disk || tile.disk.isBlank() || stats.disks.size == 1 && value != null)
    val histories by connection.histories.collectAsStateWithLifecycle()
    val history = histories[tile.widget].orEmpty()
    val gpuVramHistory by connection.gpuVramHistory.collectAsStateWithLifecycle()
    val gpuVram = if (tile.widget == Widget.GPU) gpuVramFraction(stats) else null

    val headerLabel = when (tile.widget) {
        Widget.Disk -> if (wide) "${tile.label} · ${disk?.shortLabel}" else disk?.shortLabel.orEmpty()
        else -> tile.label
    }

    Column(
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = meterDescription(tile, stats) },
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = tile.widget.outlineIcon(),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = palette.accent,
                )
                Text(
                    text = headerLabel,
                    modifier = Modifier.weight(1f),
                    color = tokens.onSurfaceVariant,
                    style = DektaText.supporting,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            when (tile.widget) {
                Widget.Network -> {
                    if (wide) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                        ) {
                            NetworkRate(Icons.Rounded.ArrowDownward, stats.rxBps, palette.accent, Modifier.weight(1f))
                            NetworkRate(Icons.Rounded.ArrowUpward, stats.txBps, palette.accent, Modifier.weight(1f))
                        }
                        Text(
                            text = "Total ${formatBytes(stats.sessionRxBytes + stats.sessionTxBytes)}",
                            color = tokens.onSurfaceVariant,
                            style = DektaText.caption.copy(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Column {
                            NetworkRate(Icons.Rounded.ArrowDownward, stats.rxBps, palette.accent)
                            NetworkRate(Icons.Rounded.ArrowUpward, stats.txBps, palette.accent)
                        }
                    }
                }

                Widget.Uptime -> {
                    val bootLabel = if (stats.uptimeSecs > 0) bootTimeText(stats.uptimeSecs, includeDate = wide || tall) else null
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        Text(
                            text = if (wide || tall) detailedDuration(stats.uptimeSecs) else duration(stats.uptimeSecs),
                            color = tokens.onSurface,
                            style = DektaText.metric,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.alignByBaseline(),
                        )
                        if (bootLabel != null) {
                            Text(
                                text = "Boot $bootLabel",
                                color = tokens.onSurfaceVariant,
                                style = DektaText.metricUnit,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.alignByBaseline(),
                            )
                        }
                    }
                }

                Widget.Disk -> {
                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                        ) {
                            Text(
                                text = percentText(disk?.usedFraction),
                                color = tokens.onSurface,
                                style = DektaText.metric,
                                maxLines = 1,
                                modifier = Modifier.alignByBaseline(),
                            )
                            if (disk != null && disk.totalBytes > 0) {
                                Text(
                                    text = storagePairText(disk.usedBytes, disk.totalBytes),
                                    color = tokens.onSurfaceVariant,
                                    style = DektaText.metricUnit,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.alignByBaseline(),
                                )
                            }
                        }
                        if (disk != null && disk.totalBytes > 0) {
                            Text(
                                text = "${formatBytes(disk.freeBytes)} free",
                                color = tokens.onSurfaceVariant,
                                style = DektaText.caption,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                else -> {
                    val unitText = when (tile.widget) {
                        Widget.RAM -> if (stats.ramTotalBytes > 0) {
                            "${formatBytes((stats.ramTotalBytes - stats.ramUsedBytes).coerceAtLeast(0L))} free"
                        } else null
                        Widget.CPU -> temperatureText(stats.cpuTempC)
                        Widget.GPU -> temperatureText(stats.gpuTempC)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        Text(
                            text = percentText(value),
                            color = tokens.onSurface,
                            style = DektaText.metric,
                            maxLines = 1,
                            modifier = Modifier.alignByBaseline(),
                        )
                        if (unitText != null) {
                            Text(
                                text = unitText,
                                color = tokens.onSurfaceVariant,
                                style = DektaText.metricUnit,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.alignByBaseline(),
                            )
                        }
                    }
                    if (wide && tall && (tile.widget == Widget.CPU || tile.widget == Widget.GPU)) {
                        val detail = compactDetailFor(tile.widget, stats, history)
                        if (detail != null) {
                            Text(
                                text = detail,
                                style = DektaText.caption,
                                color = tokens.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        when {
            tile.widget == Widget.Network -> {
                if (graph && history.size >= 2) {
                    LineAreaChart(
                        series = history,
                        accent = palette.accent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .padding(top = Spacing.sm),
                    )
                } else if (history.size >= 2) {
                    MicroTrend(history, palette.accent, Modifier.fillMaxWidth().height(24.dp))
                }
            }
            tile.widget == Widget.Uptime -> Unit
            graph -> {
                val isGpu = tile.widget == Widget.GPU
                val vramColor = if (isGpu) {
                    (if (tile.tint == Tint.Aqua) Tint.Violet else Tint.Aqua).palette().accent
                } else null
                LineAreaChart(
                    series = history,
                    latestValueFraction = value,
                    accent = palette.accent,
                    secondarySeries = if (isGpu) gpuVramHistory else emptyList(),
                    secondaryColor = vramColor,
                    secondaryLabel = if (isGpu) gpuVram?.let { "VRAM ${percentText(it)}" } else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(top = Spacing.sm),
                )
            }
            else -> {
                ThinProgressBar(value = value ?: 0f, accent = palette.accent)
            }
        }
    }
}

@Composable
private fun NetworkRate(icon: ImageVector, bytesPerSecond: Long, accent: Color, modifier: Modifier = Modifier) {
    val tokens = LocalDektaColors.current
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(14.dp), tint = accent)
        Text(
            text = formatRate(bytesPerSecond),
            color = tokens.onSurface,
            style = DektaText.supporting.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MeterBar(level: Float, palette: TilePalette, history: List<Float>, modifier: Modifier) {
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    Column(modifier, verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(9.dp)
                .drawWithCache {
                    val corner = CornerRadius(size.height / 2f)
                    onDrawBehind {
                        drawRoundRect(trackColor, cornerRadius = corner)
                        if (level > 0.01f) {
                            val fillWidth = (size.width * level).coerceAtLeast(size.height)
                            drawRoundRect(palette.accent, size = Size(fillWidth, size.height), cornerRadius = corner)
                        }
                    }
                },
        ) {}
        // A small trend keeps the bottom of a tight tile informative instead of blank.
        MicroTrend(history, palette.accent, Modifier.fillMaxWidth().height(9.dp))
    }
}

@Composable
private fun MicroTrend(values: List<Float>, color: Color, modifier: Modifier) {
    val line = remember { Path() }
    val density = LocalDensity.current
    val stroke = remember(density) {
        Stroke(width = with(density) { 1.5.dp.toPx() }, cap = StrokeCap.Round)
    }
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val stepX = size.width / (values.size - 1)
        line.reset()
        for (index in values.indices) {
            val x = index * stepX
            val y = size.height * (0.15f + 0.7f * (1f - values[index].coerceIn(0f, 1f)))
            if (index == 0) line.moveTo(x, y) else line.lineTo(x, y)
        }
        drawPath(line, color.copy(alpha = 0.6f), style = stroke)
    }
}

@Composable
internal fun Sparkline(values: List<Float>, color: Color, modifier: Modifier) {
    val line = remember { Path() }
    val area = remember { Path() }
    val density = LocalDensity.current
    val stroke = remember(density) {
        Stroke(width = with(density) { 2.dp.toPx() }, cap = StrokeCap.Round)
    }
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val stepX = size.width / (values.size - 1)
        line.reset()
        for (index in values.indices) {
            val x = index * stepX
            val y = size.height * (1f - values[index].coerceIn(0f, 1f))
            if (index == 0) line.moveTo(x, y) else line.lineTo(x, y)
        }
        area.reset()
        area.addPath(line)
        area.lineTo(size.width, size.height)
        area.lineTo(0f, size.height)
        area.close()
        drawPath(area, color.copy(alpha = 0.18f))
        drawPath(line, color, style = stroke)
        drawCircle(
            color = color,
            radius = 2.5.dp.toPx(),
            center = Offset(size.width, size.height * (1f - values.last().coerceIn(0f, 1f))),
        )
    }
}

private fun Event.Stats.sliceFor(widget: Widget, wide: Boolean, tall: Boolean): Event.Stats = when (widget) {
    Widget.CPU -> Event.Stats(cpu = cpu, cpuCores = cpuCores, cpuMhz = cpuMhz, cpuTempC = cpuTempC)
    Widget.RAM -> Event.Stats(ram = ram, ramUsedBytes = ramUsedBytes, ramTotalBytes = ramTotalBytes)
    Widget.GPU -> Event.Stats(gpu = gpu, gpuEngine = gpuEngine, gpuTempC = gpuTempC, gpuAdapters = gpuAdapters)
    Widget.Disk -> Event.Stats(disks = disks, diskFreeBytes = diskFreeBytes, diskTotalBytes = diskTotalBytes)
    Widget.Network -> Event.Stats(
        rxBps = rxBps,
        txBps = txBps,
        sessionRxBytes = sessionRxBytes,
        sessionTxBytes = sessionTxBytes,
    )
    Widget.Uptime -> Event.Stats(
        uptimeSecs = uptimeSecs,
        cpu = if (wide && tall) cpu else null,
        ram = if (wide && tall) ram else null,
    )
}

internal data class DiskSummary(
    val shortLabel: String,
    val fullLabel: String,
    val subtitle: String?,
    val freeBytes: Long,
    val totalBytes: Long,
) {
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0L)
    val usedFraction: Float? get() = if (totalBytes > 0) (usedBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f) else null
}

internal fun resolveDisk(tile: Tile, stats: Event.Stats): DiskSummary {
    val disks = stats.disks
    val mount = tile.disk
    val selected = if (mount.isBlank()) disks.singleOrNull()
        else disks.firstOrNull { it.mount.equals(mount, ignoreCase = true) }
    if (mount.isNotBlank() && selected == null) {
        return DiskSummary(mount, mount, null, 0, 0)
    }
    if (disks.isEmpty()) {
        return DiskSummary(
            shortLabel = "All",
            fullLabel = "All disks",
            subtitle = null,
            freeBytes = stats.diskFreeBytes,
            totalBytes = stats.diskTotalBytes,
        )
    }
    if (selected != null) {
        val full = if (selected.name.isNotBlank()) "${selected.mount} ${selected.name}" else selected.mount
        val sub = listOf(selected.kind, selected.fileSystem).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { null }
        return DiskSummary(
            shortLabel = selected.mount,
            fullLabel = full,
            subtitle = sub,
            freeBytes = selected.freeBytes,
            totalBytes = selected.totalBytes,
        )
    }
    val mounts = disks.joinToString(", ") { it.mount }
    val short = if (disks.size <= 2) disks.joinToString("+") { it.mount } else "${disks.size} disks"
    return DiskSummary(
        shortLabel = short,
        fullLabel = "All ($mounts)",
        subtitle = "${disks.size} drives",
        freeBytes = disks.sumOf { it.freeBytes },
        totalBytes = disks.sumOf { it.totalBytes },
    )
}

internal fun detailFor(widget: Widget, stats: Event.Stats, history: List<Float> = emptyList()): String? = when (widget) {
    Widget.CPU -> stats.cpuMhz.takeIf { it > 0 }?.let { mhz ->
        if (mhz >= 1000) "%.2f GHz".format(mhz / 1000f) else "$mhz MHz"
    }
    Widget.RAM -> if (stats.ramTotalBytes > 0) {
        "%.1f / %.0f GB".format(stats.ramUsedBytes / GIB, stats.ramTotalBytes / GIB)
    } else null
    Widget.GPU -> buildList {
        stats.gpuEngine.takeIf { it.isNotBlank() }?.let { add(it) }
        history.maxOrNull()?.let { add("Peak ${percentText(it)}") }
    }.joinToString(" · ").ifBlank { null }
    Widget.Disk -> if (stats.diskTotalBytes > 0) {
        val used = (stats.diskTotalBytes - stats.diskFreeBytes).coerceAtLeast(0L)
        storagePairText(used, stats.diskTotalBytes)
    } else null
    else -> null
}

internal fun compactDetailFor(widget: Widget, stats: Event.Stats, history: List<Float>): String? = when (widget) {
    Widget.CPU -> stats.cpuMhz.takeIf { it > 0 }?.let { mhz ->
        if (mhz >= 1000) "%.1f GHz".format(mhz / 1000f) else "$mhz MHz"
    }
    Widget.RAM -> if (stats.ramTotalBytes > 0) {
        "%.1f / %.0f GB".format(stats.ramUsedBytes / GIB, stats.ramTotalBytes / GIB)
    } else null
    Widget.GPU -> stats.gpuEngine.takeIf { it.isNotBlank() }
        ?: history.maxOrNull()?.let { "Peak ${percentText(it)}" }
    else -> null
}

internal const val GIB = 1_073_741_824.0
internal const val TIB = 1_099_511_627_776.0

internal fun storageText(bytes: Long): String = when {
    bytes >= 1_099_511_627_776L -> "%.1f TB".format(bytes / TIB)
    bytes >= 1_073_741_824L -> "%.0f GB".format(bytes / GIB)
    bytes >= 1_048_576L -> "%.0f MB".format(bytes / 1_048_576.0)
    bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

internal fun storagePairText(usedBytes: Long, totalBytes: Long): String {
    if (totalBytes <= 0) return "—"
    return when {
        usedBytes >= 1_099_511_627_776L -> "%.1f / %.1f TB".format(usedBytes / TIB, totalBytes / TIB)
        totalBytes >= 1_099_511_627_776L -> "%.0f GB / %.1f TB".format(usedBytes / GIB, totalBytes / TIB)
        else -> "%.0f / %.0f GB".format(usedBytes / GIB, totalBytes / GIB)
    }
}

internal fun gpuVramFraction(stats: Event.Stats): Float? {
    val primary = stats.gpuAdapters.maxByOrNull { it.dedicatedTotalBytes } ?: return null
    val used = primary.dedicatedUsedBytes ?: return null
    if (primary.dedicatedTotalBytes <= 0L) return null
    return (used.toDouble() / primary.dedicatedTotalBytes).toFloat().coerceIn(0f, 1f)
}

internal fun meterValue(widget: Widget, stats: Event.Stats): Float? = when (widget) {
    Widget.CPU -> stats.cpu
    Widget.RAM -> stats.ram
    Widget.GPU -> stats.gpu
    Widget.Disk -> if (stats.diskTotalBytes > 0) {
        val used = (stats.diskTotalBytes - stats.diskFreeBytes).coerceAtLeast(0L)
        (used.toDouble() / stats.diskTotalBytes).toFloat().coerceIn(0f, 1f)
    } else null
    Widget.Network, Widget.Uptime -> null
}

internal fun percentText(value: Float?): String = when {
    value == null -> "—"
    value * 100f < 10f -> "%.1f%%".format(value * 100f)
    else -> (value * 100f).roundToInt().toString() + "%"
}

private fun temperatureText(value: Float?): String =
    value?.takeIf(Float::isFinite)?.let { "${it.roundToInt()} °C" } ?: "— °C"

private fun meterDescription(tile: Tile, stats: Event.Stats): String = when (tile.widget) {
    Widget.Uptime -> "Uptime " + duration(stats.uptimeSecs)
    Widget.Network -> "Network down " + rate(stats.rxBps) + ", up " + rate(stats.txBps)
    Widget.Disk -> {
        val disk = resolveDisk(tile, stats)
        if (disk.totalBytes > 0) {
            "Disk ${disk.fullLabel}, ${formatBytes(disk.usedBytes)} used, " +
                "${formatBytes(disk.freeBytes)} free, ${formatBytes(disk.totalBytes)} total"
        } else "Disk ${disk.fullLabel}, usage unavailable"
    }
    Widget.CPU, Widget.GPU -> {
        val value = if (tile.widget == Widget.CPU) stats.cpuTempC else stats.gpuTempC
        val temperature = if (value == null) "temperature unavailable" else temperatureText(value)
        "${tile.widget.label} ${percentText(meterValue(tile.widget, stats))}, $temperature"
    }
    else -> tile.widget.label + " " + percentText(meterValue(tile.widget, stats))
}

internal fun duration(seconds: Long): String = when {
    seconds <= 0 -> "—"
    seconds >= 86_400 -> "%dd %dh".format(seconds / 86_400, seconds % 86_400 / 3600)
    seconds >= 3_600 -> "%dh %dm".format(seconds / 3600, seconds % 3600 / 60)
    seconds >= 60 -> "${seconds / 60}m"
    else -> "${seconds}s"
}

internal fun detailedDuration(seconds: Long): String = when {
    seconds <= 0 -> "—"
    seconds >= 86_400 -> "%dd %dh %dm".format(seconds / 86_400, seconds % 86_400 / 3600, seconds % 3600 / 60)
    seconds >= 3_600 -> "%dh %dm".format(seconds / 3600, seconds % 3600 / 60)
    seconds >= 60 -> "${seconds / 60}m ${seconds % 60}s"
    else -> "${seconds}s"
}

internal fun bootTimeText(uptimeSecs: Long, includeDate: Boolean): String {
    val started = LocalDateTime.now().minusSeconds(uptimeSecs.coerceAtLeast(0))
    val pattern = if (includeDate) "EEE HH:mm" else "HH:mm"
    return started.format(DateTimeFormatter.ofPattern(pattern))
}

internal fun bytesText(bytes: Long): String = when {
    bytes >= 1_073_741_824 -> "%.1f GB".format(bytes / GIB)
    bytes >= 1_048_576 -> "%.0f MB".format(bytes / 1_048_576.0)
    bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

private fun compactRate(bytes: Long): String = when {
    bytes >= 1_048_576 -> "%.1fM/s".format(bytes / 1_048_576.0)
    bytes >= 1024 -> "%.0fK/s".format(bytes / 1024.0)
    else -> "${bytes}B/s"
}

internal fun rate(bytes: Long): String = when {
    bytes >= 1_048_576 -> "%.1f MB/s".format(bytes / 1_048_576.0)
    bytes >= 1024 -> "%.0f KB/s".format(bytes / 1024.0)
    else -> "$bytes B/s"
}

