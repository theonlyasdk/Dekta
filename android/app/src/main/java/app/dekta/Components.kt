package app.dekta

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

fun Widget.outlineIcon(): ImageVector = when (this) {
    Widget.CPU -> Icons.Outlined.Memory
    Widget.RAM -> Icons.Outlined.DeveloperBoard
    Widget.GPU -> Icons.Outlined.DisplaySettings
    Widget.Disk -> Icons.Outlined.Storage
    Widget.Network -> Icons.Outlined.Wifi
    Widget.Uptime -> Icons.Outlined.Schedule
}

@Composable
fun SectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    topPadding: Dp = Spacing.xl,
) {
    val tokens = LocalDektaColors.current
    Text(
        text = text,
        style = DektaText.sectionLabel,
        color = tokens.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(
            start = Spacing.lg,
            top = topPadding,
            bottom = Spacing.sm,
        ),
    )
}

class SettingsGroupScope internal constructor() {
    internal val entries = mutableListOf<@Composable (RoundedCornerShape) -> Unit>()

    fun item(content: @Composable (RoundedCornerShape) -> Unit) {
        entries += content
    }

    fun row(
        title: String,
        supporting: String? = null,
        icon: ImageVector? = null,
        trailing: (@Composable () -> Unit)? = null,
        onClick: (() -> Unit)? = null,
    ) {
        entries += { shape ->
            SettingsRow(
                title = title,
                supporting = supporting,
                icon = icon,
                trailing = trailing,
                onClick = onClick,
                shape = shape,
            )
        }
    }

    fun switchRow(
        title: String,
        checked: Boolean,
        onCheckedChange: (Boolean) -> Unit,
        supporting: String? = null,
        icon: ImageVector? = null,
    ) {
        entries += { shape ->
            val tokens = LocalDektaColors.current
            SettingsRow(
                title = title,
                supporting = supporting,
                icon = icon,
                shape = shape,
                role = Role.Switch,
                onClick = { onCheckedChange(!checked) },
                trailing = {
                    Switch(
                        checked = checked,
                        onCheckedChange = null,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = tokens.onAccent,
                            checkedTrackColor = tokens.accent,
                            checkedBorderColor = Color.Transparent,
                            uncheckedBorderColor = Color.Transparent,
                            uncheckedTrackColor = tokens.outline,
                            uncheckedThumbColor = tokens.surface,
                        ),
                    )
                },
            )
        }
    }

    fun keyValue(
        label: String,
        value: String,
        icon: ImageVector? = null,
    ) {
        entries += { shape ->
            KeyValueRow(label = label, value = value, icon = icon, shape = shape)
        }
    }
}

@Composable
fun SettingsGroup(
    modifier: Modifier = Modifier,
    content: SettingsGroupScope.() -> Unit,
) {
    val scope = SettingsGroupScope().apply(content)
    val count = scope.entries.size
    if (count == 0) return
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.groupGap),
    ) {
        scope.entries.forEachIndexed { index, entry ->
            entry(groupShape(index, count))
        }
    }
}

@Composable
fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    icon: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    role: Role? = null,
    shape: RoundedCornerShape = RoundedCornerShape(DektaRadii.groupOuter),
) {
    val tokens = LocalDektaColors.current
    val minHeight = if (supporting != null) Spacing.rowMinHeightWithSupporting else Spacing.rowMinHeight
    Surface(
        shape = shape,
        color = tokens.surface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minHeight)
                .then(
                    if (onClick != null) {
                        Modifier.clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = ripple(),
                            role = role,
                            onClick = onClick,
                        )
                    } else Modifier,
                )
                .padding(horizontal = Spacing.lg, vertical = Spacing.md),
            horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier.width(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tokens.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = DektaText.rowTitle,
                    color = tokens.onSurface,
                )
                if (supporting != null) {
                    Text(
                        text = supporting,
                        style = DektaText.supporting,
                        color = tokens.onSurfaceVariant,
                    )
                }
            }
            if (trailing != null) {
                trailing()
            }
        }
    }
}

@Composable
fun KeyValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    shape: RoundedCornerShape = RoundedCornerShape(DektaRadii.groupOuter),
) {
    val tokens = LocalDektaColors.current
    Surface(
        shape = shape,
        color = tokens.surface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = Spacing.rowMinHeight)
                .padding(horizontal = Spacing.lg, vertical = Spacing.md),
            horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier.width(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tokens.onSurfaceVariant,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            Text(
                text = label,
                style = DektaText.supporting,
                color = tokens.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = DektaText.rowTitle.copy(fontFeatureSettings = "tnum"),
                color = tokens.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun StatusIndicator(
    link: Link,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val tokens = LocalDektaColors.current
    val (dotColor, textColor, label) = when (link.status) {
        LinkStatus.Online -> Triple(tokens.accent, tokens.onSurfaceVariant, "Online")
        LinkStatus.Connecting -> Triple(tokens.warning, tokens.onSurfaceVariant, "Linking")
        LinkStatus.Waiting -> Triple(tokens.warning, tokens.onSurfaceVariant, "Approve on PC")
        LinkStatus.Offline -> Triple(tokens.danger, tokens.danger, "Offline")
    }
    Row(
        modifier = modifier
            .then(
                if (onClick != null) {
                    Modifier
                        .heightIn(min = Spacing.minTouchTarget)
                        .clip(RoundedCornerShape(DektaRadii.control))
                        .clickable(onClick = onClick)
                        .padding(horizontal = Spacing.sm)
                } else Modifier,
            ),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Text(
            text = label,
            style = DektaText.supporting,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun IconAction(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalDektaColors.current.onSurfaceVariant,
) {
    Box(
        modifier = modifier
            .size(Spacing.minTouchTarget)
            .clip(RoundedCornerShape(DektaRadii.control))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
    }
}

@Composable
fun MetricCard(
    icon: ImageVector,
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    unit: String? = null,
    secondary: String? = null,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val tokens = LocalDektaColors.current
    Surface(
        shape = RoundedCornerShape(DektaRadii.card),
        color = tokens.surface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (onClick != null) {
                        Modifier.clickable(onClick = onClick)
                    } else Modifier,
                )
                .padding(Spacing.cardPadding),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tokens.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = label,
                        style = DektaText.supporting,
                        color = tokens.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    Text(
                        text = value,
                        style = DektaText.metric,
                        color = tokens.onSurface,
                        maxLines = 1,
                        modifier = Modifier.alignByBaseline(),
                    )
                    if (unit != null) {
                        Text(
                            text = unit,
                            style = DektaText.metricUnit,
                            color = tokens.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.alignByBaseline(),
                        )
                    }
                    if (secondary != null) {
                        Text(
                            text = secondary,
                            style = DektaText.supporting,
                            color = tokens.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.alignByBaseline(),
                        )
                    }
                }
            }
            content()
        }
    }
}

@Composable
fun ThinProgressBar(
    value: Float,
    modifier: Modifier = Modifier,
    accent: Color? = null,
) {
    val tokens = LocalDektaColors.current
    val clamped = value.coerceIn(0f, 1f)
    val fillColor = utilizationColor(clamped, tokens, accent ?: tokens.accent)
    val trackColor = tokens.outline.copy(alpha = 0.45f)
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(6.dp),
    ) {
        val corner = CornerRadius(size.height / 2f)
        drawRoundRect(color = trackColor, cornerRadius = corner)
        if (clamped > 0f) {
            val minFill = size.height * 1.5f
            val fillWidth = (size.width * clamped).coerceAtLeast(minFill).coerceAtMost(size.width)
            drawRoundRect(
                color = fillColor,
                size = Size(fillWidth, size.height),
                cornerRadius = corner,
            )
        }
    }
}

private fun buildSeriesPaths(
    values: List<Float>,
    width: Float,
    height: Float,
    linePath: Path,
    areaPath: Path,
) {
    val stepX = width / (values.size - 1)
    linePath.reset()
    for (index in values.indices) {
        val x = index * stepX
        val norm = values[index].coerceIn(0f, 1f)
        val y = height * (1f - norm)
        if (index == 0) linePath.moveTo(x, y) else linePath.lineTo(x, y)
    }
    areaPath.reset()
    areaPath.addPath(linePath)
    areaPath.lineTo(width, height)
    areaPath.lineTo(0f, height)
    areaPath.close()
}

@Composable
fun LineAreaChart(
    series: List<Float>,
    modifier: Modifier = Modifier,
    min: Float = 0f,
    max: Float = 100f,
    timeSpanLabel: String? = null,
    showSummary: Boolean = true,
    latestValueFraction: Float? = series.lastOrNull(),
    accent: Color? = null,
    secondarySeries: List<Float> = emptyList(),
    secondaryColor: Color? = null,
    secondaryLabel: String? = null,
) {
    val tokens = LocalDektaColors.current
    val lineColor = utilizationColor((latestValueFraction ?: 0f).coerceIn(0f, 1f), tokens, accent ?: tokens.accent)
    val fillColor = lineColor.copy(alpha = 0.12f)
    val secondaryLineColor = (secondaryColor ?: tokens.accent).copy(alpha = 0.85f)
    val secondaryFillColor = (secondaryColor ?: tokens.accent).copy(alpha = 0.06f)
    val gridColor = tokens.outline.copy(alpha = 0.40f)
    val linePath = remember { Path() }
    val areaPath = remember { Path() }
    val secondaryLinePath = remember { Path() }
    val secondaryAreaPath = remember { Path() }
    val density = LocalDensity.current
    val stroke = remember(density) {
        Stroke(width = with(density) { 2.dp.toPx() }, cap = StrokeCap.Round)
    }
    val secondaryStroke = remember(density) {
        Stroke(width = with(density) { 1.5.dp.toPx() }, cap = StrokeCap.Round)
    }
    val gridStrokePx = remember(density) { with(density) { 1.dp.toPx() } }
    val dotRadiusPx = remember(density) { with(density) { 3.dp.toPx() } }
    val secondaryDotRadiusPx = remember(density) { with(density) { 2.5.dp.toPx() } }

    val peakAndAvg by remember(series) {
        derivedStateOf {
            if (series.isEmpty()) null
            else series.maxOrNull() to series.average().toFloat()
        }
    }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = true),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Column(
                modifier = Modifier.fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                Text(max.roundToInt().toString(), style = DektaText.caption, color = tokens.onSurfaceVariant)
                Text(((min + max) / 2f).roundToInt().toString(), style = DektaText.caption, color = tokens.onSurfaceVariant)
                Text(min.roundToInt().toString(), style = DektaText.caption, color = tokens.onSurfaceVariant)
            }
            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            ) {
                val h = size.height
                val w = size.width
                drawLine(gridColor, Offset(0f, 0f), Offset(w, 0f), strokeWidth = gridStrokePx)
                drawLine(gridColor, Offset(0f, h / 2f), Offset(w, h / 2f), strokeWidth = gridStrokePx)
                drawLine(gridColor, Offset(0f, h), Offset(w, h), strokeWidth = gridStrokePx)

                if (series.size >= 2) {
                    buildSeriesPaths(series, w, h, linePath, areaPath)
                    drawPath(areaPath, fillColor)
                }
                if (secondarySeries.size >= 2) {
                    buildSeriesPaths(secondarySeries, w, h, secondaryLinePath, secondaryAreaPath)
                    drawPath(secondaryAreaPath, secondaryFillColor)
                    drawPath(secondaryLinePath, secondaryLineColor, style = secondaryStroke)
                    val lastSecondaryY = h * (1f - secondarySeries.last().coerceIn(0f, 1f))
                    drawCircle(color = secondaryLineColor, radius = secondaryDotRadiusPx, center = Offset(w, lastSecondaryY))
                }
                if (series.size >= 2) {
                    drawPath(linePath, lineColor, style = stroke)
                    val lastY = h * (1f - series.last().coerceIn(0f, 1f))
                    drawCircle(color = lineColor, radius = dotRadiusPx, center = Offset(w, lastY))
                }
            }
        }
        if (showSummary && (peakAndAvg != null || timeSpanLabel != null || secondaryLabel != null)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val summary = peakAndAvg?.let { (peak, avg) ->
                    "Peak ${percentText(peak)} · Avg ${percentText(avg)}"
                } ?: ""
                Text(
                    text = summary,
                    style = DektaText.caption.copy(fontFeatureSettings = "tnum"),
                    color = tokens.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (secondaryLabel != null || timeSpanLabel != null) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (secondaryLabel != null) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .size(6.dp)
                                        .background(secondaryLineColor, CircleShape),
                                )
                                Text(
                                    text = secondaryLabel,
                                    style = DektaText.caption.copy(fontFeatureSettings = "tnum"),
                                    color = tokens.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                        if (timeSpanLabel != null) {
                            Text(
                                text = timeSpanLabel,
                                style = DektaText.caption,
                                color = tokens.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

fun formatRate(bytes: Long): String = when {
    bytes >= 1_073_741_824L -> "%.1f GB/s".format(bytes / GIB)
    bytes >= 1_048_576L -> "%.1f MB/s".format(bytes / 1_048_576.0)
    bytes >= 1024L -> "%.1f KB/s".format(bytes / 1024.0)
    else -> "$bytes B/s"
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1_099_511_627_776L -> "%.1f TB".format(bytes / TIB)
    bytes >= 1_073_741_824L -> "%.1f GB".format(bytes / GIB)
    bytes >= 1_048_576L -> "%.0f MB".format(bytes / 1_048_576.0)
    bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}
