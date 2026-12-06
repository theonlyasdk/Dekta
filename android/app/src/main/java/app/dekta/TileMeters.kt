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
    val stats by connection.stats.collectAsStateWithLifecycle()
    val disk = if (tile.widget == Widget.Disk) resolveDisk(tile, stats) else null
    val value = if (disk != null) disk.usedFraction else meterValue(tile.widget, stats)
    val wide = tile.cols >= 2
    val tall = tile.rows >= 2
    val motion = rememberMotionEnabled()
    val animatedLevel by animateFloatAsState(
        targetValue = (value ?: 0f).coerceIn(0f, 1f),
        animationSpec = if (motion) LiquidSpatialSpring else tween(0),
        label = "Meter level",
    )
    val graph = wide && tall
    val history = connection.history(tile.widget)
    val headerBadge = when (tile.widget) {
        Widget.Disk -> if (wide) disk?.fullLabel else disk?.shortLabel
        Widget.CPU -> if (wide && stats.cpuCores > 0) "${stats.cpuCores}T" else null
        Widget.RAM -> if (wide && stats.ramTotalBytes > 0) {
            "${storageText((stats.ramTotalBytes - stats.ramUsedBytes).coerceAtLeast(0L))} free"
        } else null
        Widget.GPU -> stats.gpuEngine.takeIf { it.isNotBlank() }
        Widget.Network -> if (wide && (stats.sessionRxBytes + stats.sessionTxBytes) > 0) {
            "Σ ${bytesText(stats.sessionRxBytes + stats.sessionTxBytes)}"
        } else null
        Widget.Uptime -> null
    }
    Column(
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = meterDescription(tile, stats) },
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(tile.icon.glyph.vector, null, Modifier.size(15.dp), tint = palette.accent)
            Text(
                text = tile.label,
                modifier = Modifier.weight(1f),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!headerBadge.isNullOrBlank()) {
                Surface(
                    shape = CircleShape,
                    color = palette.container.copy(alpha = 0.72f),
                    contentColor = palette.onContainer,
                ) {
                    Text(
                        text = headerBadge,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .widthIn(max = if (wide) 140.dp else 58.dp)
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    )
                }
            }
        }
        if (tile.widget == Widget.Network) {
            Column(verticalArrangement = Arrangement.spacedBy(if (tall) 3.dp else 2.dp)) {
                if (wide && !tall) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "↓ " + rate(stats.rxBps),
                            color = MaterialTheme.colorScheme.onSurface,
                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "↑ " + rate(stats.txBps),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Text(
                        text = "↓ " + if (tall) rate(stats.rxBps) else compactRate(stats.rxBps),
                        color = MaterialTheme.colorScheme.onSurface,
                        style = (if (tall) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium)
                            .copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "↑ " + if (tall) rate(stats.txBps) else compactRate(stats.txBps),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = (if (tall) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall)
                            .copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!wide) {
                    Text(
                        text = "Σ " + bytesText(stats.sessionRxBytes + stats.sessionTxBytes),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else if (tall) {
                    Text(
                        text = "Σ ${bytesText(stats.sessionRxBytes)} down · ${bytesText(stats.sessionTxBytes)} up",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (graph && history.size >= 2) {
                Sparkline(
                    values = history,
                    color = palette.accent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 24.dp, max = 48.dp),
                )
            } else if (history.size >= 2) {
                MicroTrend(history, palette.accent, Modifier.fillMaxWidth().height(9.dp))
            }
        } else if (tile.widget == Widget.Uptime) {
            val bootLabel = if (stats.uptimeSecs > 0) bootTimeText(stats.uptimeSecs, includeDate = wide || tall) else null
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (wide || tall) detailedDuration(stats.uptimeSecs) else duration(stats.uptimeSecs),
                    color = MaterialTheme.colorScheme.onSurface,
                    style = (if (wide) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge)
                        .copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (bootLabel != null) {
                        if (wide || tall) "Started $bootLabel" else "Boot $bootLabel"
                    } else "since the PC started",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (wide && tall && (stats.cpu != null || stats.ram != null)) {
                    Text(
                        text = listOfNotNull(
                            stats.cpu?.let { "CPU ${percentText(it)}" },
                            stats.ram?.let { "RAM ${percentText(it)}" },
                        ).joinToString(" · "),
                        color = palette.accent,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else if (tile.widget == Widget.Disk && disk != null) {
            val pair = storagePairText(disk.usedBytes, disk.totalBytes)
            val freeText = if (disk.totalBytes > 0) "${storageText(disk.freeBytes)} free" else null
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(
                        text = percentText(value),
                        color = MaterialTheme.colorScheme.onSurface,
                        style = (if (wide) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall)
                            .copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    Text(
                        text = if (wide) {
                            buildString {
                                append(pair)
                                if (freeText != null) append(" · $freeText")
                            }
                        } else "used",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = (if (wide) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelSmall)
                            .copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(bottom = 3.dp),
                    )
                }
                if (!wide) {
                    Text(
                        text = pair,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (tall && freeText != null) {
                        Text(
                            text = freeText,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else if (tall) {
                    val subInfo = listOfNotNull(disk.subtitle, freeText).joinToString(" · ")
                    if (subInfo.isNotBlank()) {
                        Text(
                            text = subInfo,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (wide && tall && tile.disk.isBlank() && stats.disks.size > 1) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    stats.disks.take(3).forEach { entry ->
                        val entryUsed = (entry.totalBytes - entry.freeBytes).coerceAtLeast(0L)
                        val entryFrac = if (entry.totalBytes > 0) {
                            (entryUsed.toDouble() / entry.totalBytes).toFloat().coerceIn(0f, 1f)
                        } else 0f
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = entry.mount,
                                color = MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = storagePairText(entryUsed, entry.totalBytes),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = percentText(entryFrac),
                                color = palette.accent,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            } else if (graph) {
                Sparkline(
                    values = history,
                    color = palette.accent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .heightIn(min = 24.dp),
                )
            } else {
                MeterBar(level = animatedLevel, palette = palette, history = history, modifier = Modifier.fillMaxWidth())
            }
        } else {
            val inlineDetail = detailFor(tile.widget, stats, history)
            val compactDetail = compactDetailFor(tile.widget, stats, history)
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(
                        text = percentText(value),
                        color = MaterialTheme.colorScheme.onSurface,
                        style = (if (wide) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall)
                            .copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    if (wide && inlineDetail != null) {
                        Text(
                            text = inlineDetail,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(bottom = 3.dp),
                        )
                    }
                }
                if (!wide && compactDetail != null) {
                    Text(
                        text = compactDetail,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (graph) {
                Sparkline(
                    values = history,
                    color = palette.accent,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .heightIn(min = 26.dp),
                )
                if (history.isNotEmpty()) {
                    val peak = history.maxOrNull()
                    val avg = history.average().toFloat()
                    Text(
                        text = "Peak ${percentText(peak)} · Avg ${percentText(avg)}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                MeterBar(level = animatedLevel, palette = palette, history = history, modifier = Modifier.fillMaxWidth())
            }
        }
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
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val stepX = size.width / (values.size - 1)
        val line = Path()
        values.forEachIndexed { index, raw ->
            val x = index * stepX
            val y = size.height * (0.15f + 0.7f * (1f - raw.coerceIn(0f, 1f)))
            if (index == 0) line.moveTo(x, y) else line.lineTo(x, y)
        }
        drawPath(line, color.copy(alpha = 0.6f), style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round))
    }
}

@Composable
internal fun Sparkline(values: List<Float>, color: Color, modifier: Modifier) {
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val stepX = size.width / (values.size - 1)
        val line = Path()
        values.forEachIndexed { index, raw ->
            val x = index * stepX
            val y = size.height * (1f - raw.coerceIn(0f, 1f))
            if (index == 0) line.moveTo(x, y) else line.lineTo(x, y)
        }
        val area = Path().apply {
            addPath(line)
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }
        drawPath(area, color.copy(alpha = 0.18f))
        drawPath(line, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(
            color = color,
            radius = 2.5.dp.toPx(),
            center = Offset(size.width, size.height * (1f - values.last().coerceIn(0f, 1f))),
        )
    }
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
    if (disks.isEmpty()) {
        val label = tile.disk.ifBlank { "All disks" }
        return DiskSummary(
            shortLabel = tile.disk.ifBlank { "All" },
            fullLabel = label,
            subtitle = null,
            freeBytes = stats.diskFreeBytes,
            totalBytes = stats.diskTotalBytes,
        )
    }
    val selected = tile.disk.takeIf { it.isNotBlank() }?.let { target ->
        disks.firstOrNull { it.mount.equals(target, ignoreCase = true) }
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
    if (disks.size == 1) {
        val only = disks.first()
        val full = if (only.name.isNotBlank()) "${only.mount} ${only.name}" else only.mount
        val sub = listOf(only.kind, only.fileSystem).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { null }
        return DiskSummary(
            shortLabel = only.mount,
            fullLabel = full,
            subtitle = sub,
            freeBytes = only.freeBytes,
            totalBytes = only.totalBytes,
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

private fun meterDescription(tile: Tile, stats: Event.Stats): String = when (tile.widget) {
    Widget.Uptime -> "Uptime " + duration(stats.uptimeSecs)
    Widget.Network -> "Network down " + rate(stats.rxBps) + ", up " + rate(stats.txBps)
    Widget.Disk -> {
        val disk = resolveDisk(tile, stats)
        "Disk ${disk.fullLabel} ${percentText(disk.usedFraction)} used, ${storagePairText(disk.usedBytes, disk.totalBytes)}"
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

