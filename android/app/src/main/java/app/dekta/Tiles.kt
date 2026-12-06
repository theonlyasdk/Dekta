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
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

const val BACK_TILE = "folder-back"
const val ADD_TILE = "deck-add"

val Glyph.vector: ImageVector get() = when (this) {
    Glyph.Bolt -> Icons.Rounded.Bolt
    Glyph.Keyboard -> Icons.Rounded.Keyboard
    Glyph.Text -> Icons.Rounded.TextFields
    Glyph.Launch -> Icons.AutoMirrored.Rounded.OpenInNew
    Glyph.Play -> Icons.Rounded.PlayArrow
    Glyph.Previous -> Icons.Rounded.SkipPrevious
    Glyph.Next -> Icons.Rounded.SkipNext
    Glyph.Audio -> Icons.AutoMirrored.Rounded.VolumeUp
    Glyph.Mute -> Icons.AutoMirrored.Rounded.VolumeOff
    Glyph.Mic -> Icons.Rounded.Mic
    Glyph.Monitor -> Icons.Rounded.Monitor
    Glyph.Chip -> Icons.Rounded.Memory
    Glyph.Network -> Icons.Rounded.Lan
    Glyph.Clock -> Icons.Rounded.Schedule
    Glyph.Folder -> Icons.Rounded.Folder
    Glyph.Back -> Icons.AutoMirrored.Rounded.ArrowBack
    Glyph.Page -> Icons.Rounded.Dashboard
    Glyph.Power -> Icons.Rounded.PowerSettingsNew
    Glyph.Lock -> Icons.Rounded.Lock
    Glyph.Terminal -> Icons.Rounded.Terminal
    Glyph.Window -> Icons.Rounded.Window
    Glyph.Music -> Icons.Rounded.MusicNote
    Glyph.Plus -> Icons.Rounded.Add
    Glyph.Emoji -> Icons.Rounded.EmojiEmotions
    Glyph.Image -> Icons.Rounded.Image
}

@Composable
internal fun DecodedImage(data: String?, modifier: Modifier, description: String? = null) {
    val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, data) {
        value = null
        if (data != null) value = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = Base64.decode(data, Base64.DEFAULT)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 384 || bounds.outHeight / sample > 384) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?.asImageBitmap()
            }.getOrNull()
        }
    }
    bitmap?.let { Image(it, description, modifier.clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop) }
}

@Composable
fun DeckIcon(icon: TileIcon, color: Color, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 26.dp) {
    when (icon.glyph) {
        Glyph.Emoji -> Text(icon.emoji, modifier, fontSize = (size.value * 0.96f).sp, maxLines = 1)
        Glyph.Image -> DecodedImage(icon.image, modifier.size(size * 1.3f), "Image")
        else -> Icon(icon.glyph.vector, null, modifier.size(size), tint = color)
    }
}

@Composable
private fun TileLabel(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
    small: Boolean = false,
    maxLines: Int = 1,
) {
    if (label.isNotBlank()) {
        Text(
            text = label,
            modifier = modifier,
            color = color,
            style = if (small) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun Event.State.application(name: String) = apps.firstOrNull { it.app.equals(name, true) }

fun Event.State.toggleState(action: Action?): Boolean? = when (action) {
    Action.MicMute -> micMuted
    is Action.Volume -> if (action.operation == VolumeOperation.Mute) muted else null
    is Action.AppVolume -> if (action.operation == VolumeOperation.Mute) application(action.app)?.muted else null
    is Action.Output -> outputId?.let { it == action.device }
    else -> null
}

fun Action?.hasToggleFeedback(): Boolean = when (this) {
    Action.MicMute, is Action.Output -> true
    is Action.Volume -> operation == VolumeOperation.Mute
    is Action.AppVolume -> operation == VolumeOperation.Mute
    else -> false
}

internal fun Event.State.faderValue(action: Action?): Float? = when (action) {
    is Action.AppVolume -> application(action.app)?.volume
    is Action.Volume -> volume
    else -> null
}

@Composable
fun DeckTile(
    tile: Tile,
    connection: Connection,
    localToggle: Boolean,
    modifier: Modifier,
    editing: Boolean,
    dragging: Boolean = false,
    showLabels: Boolean = true,
    cornerRadiusDp: Int = 24,
    click: () -> Unit,
    longClick: (() -> Unit)? = null,
    onInspect: (() -> Unit)? = null,
    feedback: () -> Unit,
) {
    val isAddTile = tile.id == ADD_TILE
    val isBackTile = tile.id == BACK_TILE
    val isInstrumentKind = tile.kind in setOf(TileKind.Fader, TileKind.Knob, TileKind.Meter, TileKind.Clock, TileKind.NowPlaying)
    val interactiveFader = !editing && (tile.kind == TileKind.Fader || tile.kind == TileKind.Knob)
    val motion = rememberMotionEnabled()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var adjusting by remember { mutableStateOf(false) }

    val editT by rememberParallelFloat(
        target = if (editing) 1f else 0f,
        spec = if (motion) spring(dampingRatio = 0.84f, stiffness = 440f) else snap(),
    )
    val pressT by rememberParallelFloat(
        target = if (pressed) 1f else 0f,
        spec = if (motion) {
            if (pressed) spring(dampingRatio = 0.70f, stiffness = 680f)
            else spring(dampingRatio = 0.62f, stiffness = 440f)
        } else snap(),
    )
    val dragT by rememberParallelFloat(
        target = if (dragging) 1f else 0f,
        spec = if (motion) spring(dampingRatio = 0.68f, stiffness = 560f) else snap(),
    )

    val remoteToggle = if (tile.kind == TileKind.Toggle && tile.action.hasToggleFeedback()) {
        val audio by connection.audio.collectAsStateWithLifecycle()
        audio.toggleState(tile.action) ?: false
    } else localToggle
    val toggleT by rememberParallelFloat(
        target = if (remoteToggle) 1f else 0f,
        spec = if (motion) spring(dampingRatio = 0.78f, stiffness = 500f) else snap(),
    )

    val palette = tile.tint.palette()
    val offContainer = MaterialTheme.colorScheme.surfaceContainer
    val offContent = MaterialTheme.colorScheme.onSurfaceVariant

    val normalContainer = when {
        isAddTile -> offContainer
        isBackTile -> MaterialTheme.colorScheme.secondaryContainer
        isInstrumentKind -> offContainer
        tile.kind == TileKind.Toggle -> lerp(offContainer, palette.container, toggleT.coerceIn(0f, 1f))
        else -> palette.container
    }
    val normalContent = when {
        isAddTile -> MaterialTheme.colorScheme.primary
        isBackTile -> MaterialTheme.colorScheme.onSecondaryContainer
        isInstrumentKind -> MaterialTheme.colorScheme.onSurface
        tile.kind == TileKind.Toggle -> lerp(offContent, palette.onContainer, toggleT.coerceIn(0f, 1f))
        else -> palette.onContainer
    }
    val editContainer = when {
        isAddTile -> offContainer
        isBackTile -> MaterialTheme.colorScheme.secondaryContainer
        tile.kind == TileKind.Toggle -> lerp(offContainer, palette.container, toggleT.coerceIn(0f, 1f))
        else -> palette.container
    }
    val editContent = when {
        isAddTile -> MaterialTheme.colorScheme.primary
        isBackTile -> MaterialTheme.colorScheme.onSecondaryContainer
        tile.kind == TileKind.Toggle -> lerp(offContent, palette.onContainer, toggleT.coerceIn(0f, 1f))
        else -> palette.onContainer
    }

    // Color morphs at the exact same spring fraction as handles and widget crossfade
    val containerColor = lerp(normalContainer, editContainer, editT.coerceIn(0f, 1f))
    val contentColor = lerp(normalContent, editContent, editT.coerceIn(0f, 1f))

    val baseCorner = cornerRadiusDp.coerceIn(6, 36).dp
    val pressedCorner = (cornerRadiusDp * 0.56f).coerceAtLeast(6f).dp
    val animatedCorner = lerpDp(
        lerpDp(baseCorner, pressedCorner, pressT.coerceIn(0f, 1f)),
        baseCorner + 2.dp,
        dragT.coerceIn(0f, 1f),
    )
    val scale = (1f - 0.015f * pressT - (if (adjusting) 0.015f else 0f)) * (1f + 0.09f * dragT)
    val contentScale = 1f - 0.09f * pressT
    val pressDimAlpha = 0.20f * pressT.coerceIn(0f, 1f)
    val dragElevation = lerpDp(if (isAddTile) 0.dp else 2.dp, 24.dp, dragT.coerceIn(0f, 1f))
    val tileShape = RoundedCornerShape(animatedCorner)

    Surface(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(
                if (dragT > 0.01f) {
                    Modifier.shadow(
                        elevation = dragElevation,
                        shape = tileShape,
                        ambientColor = palette.accent.copy(alpha = 0.55f * dragT.coerceIn(0f, 1f)),
                        spotColor = palette.accent.copy(alpha = 0.72f * dragT.coerceIn(0f, 1f)),
                    )
                } else {
                    Modifier
                }
            ),
        shape = tileShape,
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = lerpDp(0.dp, 8.dp, dragT.coerceIn(0f, 1f)),
        shadowElevation = dragElevation,
    ) {
        val clickableModifier = if (interactiveFader) {
            Modifier
        } else {
            Modifier.combinedClickable(
                interactionSource = interaction,
                indication = null,
                onLongClick = longClick,
                onClick = click,
                onLongClickLabel = if (longClick != null) { if (editing) "Edit tile" else "Edit deck" } else null,
                role = if (tile.kind == TileKind.Toggle) Role.Switch else Role.Button,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    drawContent()
                    if (pressDimAlpha > 0.001f) {
                        drawRect(Color.Black.copy(alpha = pressDimAlpha))
                    }
                }
                .then(clickableModifier)
                // Tight tiles keep their content close to the edges instead of wasting the height.
                .padding(
                    horizontal = when {
                        isInstrumentKind && editT < 0.5f -> if (tile.cols == 1) 10.dp else 14.dp
                        tile.cols == 1 -> 10.dp
                        else -> 12.dp
                    },
                    vertical = if (tile.rows == 1) 8.dp else 12.dp,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (tile.kind == TileKind.Toggle) {
                val pillWidth = lerpDp(7.dp, 18.dp, toggleT.coerceIn(0f, 1f))
                val pillColor = lerp(
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                    palette.accent,
                    toggleT.coerceIn(0f, 1f),
                )
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 2.dp, end = 2.dp)
                        .width(pillWidth)
                        .height(7.dp)
                        .clip(CircleShape)
                        .background(pillColor),
                )
            }
            if (!isAddTile && !isBackTile && editT > 0.01f) {
                val handleScale = 0.65f + 0.35f * editT
                Icon(
                    imageVector = Icons.Rounded.DragIndicator,
                    contentDescription = null,
                    tint = contentColor.copy(alpha = 0.55f),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .graphicsLayer {
                            alpha = editT.coerceIn(0f, 1f)
                            scaleX = handleScale
                            scaleY = handleScale
                        }
                        .size(16.dp),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = contentScale
                        scaleY = contentScale
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (isInstrumentKind) {
                    // Kept mounted so graphs fade with the tile instead of popping back, and keep their history.
                    run {
                        val liveAlpha = (1f - editT * 1.45f).coerceIn(0f, 1f)
                        val liveScale = 1f - 0.06f * editT
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    alpha = liveAlpha
                                    scaleX = liveScale
                                    scaleY = liveScale
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            when (tile.kind) {
                                TileKind.Fader, TileKind.Knob -> Fader(
                                    tile,
                                    palette,
                                    connection,
                                    showLabels,
                                    feedback,
                                    { adjusting = it },
                                    longClick ?: {},
                                    interactive = !editing,
                                )
                                TileKind.Meter -> Meter(tile, palette, connection)
                                TileKind.Clock -> Clock(tile, palette, showLabels)
                                TileKind.NowPlaying -> Media(tile, palette, connection, onInspect = if (!editing) onInspect else null)
                                else -> Unit
                            }
                        }
                    }
                    // Edit preview icon+label smoothly blooms in parallel
                    if (editT > 0.01f) {
                        val editAlpha = ((editT - 0.12f) / 0.88f).coerceIn(0f, 1f)
                        val editScale = 0.92f + 0.08f * editT
                        Column(
                            modifier = Modifier.graphicsLayer {
                                alpha = editAlpha
                                scaleX = editScale
                                scaleY = editScale
                            },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            DeckIcon(tile.icon, contentColor)
                            TileLabel(tile.label, contentColor)
                        }
                    }
                } else {
                    val compact = tile.cols == 1 && tile.rows == 1
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 8.dp),
                    ) {
                        DeckIcon(tile.icon, contentColor, size = if (compact) 23.dp else 26.dp)
                        if (showLabels || isAddTile || isBackTile || editT > 0.01f) {
                            val labelAlpha = if (showLabels || isAddTile || isBackTile) 1f else editT.coerceIn(0f, 1f)
                            Box(Modifier.graphicsLayer { alpha = labelAlpha }) {
                                TileLabel(tile.label, contentColor, maxLines = if (tile.cols >= 2) 2 else 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Clock(tile: Tile, palette: TilePalette, showLabels: Boolean) {
    val now by produceState(LocalDateTime.now()) {
        while (true) {
            val current = LocalDateTime.now()
            value = current
            val intoMinute = current.second * 1000L + current.nano / 1_000_000L
            delay((60_000L - intoMinute).coerceAtLeast(1L))
        }
    }
    // Localized short time follows the phone's 12/24-hour setting.
    val timeFormat = remember { DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT) }
    val dateFormat = remember { DateTimeFormatter.ofPattern("EEE d MMM") }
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
            style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
        if (showLabels && tile.label.isNotBlank()) {
            Text(
                text = tile.label,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Spacer(Modifier.height(14.dp))
        }
    }
}

@Composable
private fun Meter(tile: Tile, palette: TilePalette, connection: Connection) {
    val stats by connection.stats.collectAsStateWithLifecycle()
    val value = meterValue(tile.widget, stats)
    val wide = tile.cols >= 2
    val tall = tile.rows >= 2
    val motion = rememberMotionEnabled()
    val animatedLevel by animateFloatAsState(
        targetValue = (value ?: 0f).coerceIn(0f, 1f),
        animationSpec = if (motion) LiquidSpatialSpring else tween(0),
        label = "Meter level",
    )
    val detailed = wide
    val graph = wide && tall
    val history = connection.history(tile.widget)
    Column(
        Modifier
            .fillMaxSize()
            .semantics { contentDescription = meterDescription(tile, stats) },
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(tile.icon.glyph.vector, null, Modifier.size(16.dp), tint = palette.accent)
            Text(
                text = tile.label,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (tile.widget == Widget.Network) {
            Column(verticalArrangement = Arrangement.spacedBy(if (tall) 2.dp else 3.dp)) {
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
                    style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (tall) {
                    Text(
                        text = "Σ " + bytesText(stats.sessionRxBytes + stats.sessionTxBytes) + " this session",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else if (tile.widget == Widget.Uptime) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = duration(stats.uptimeSecs),
                    color = MaterialTheme.colorScheme.onSurface,
                    style = (if (wide) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge)
                        .copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Text(
                    text = "since the PC started",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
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
                // Wider tiles get the real numbers next to the percentage.
                val detail = if (detailed) detailFor(tile.widget, stats) else null
                if (detail != null) {
                    Text(
                        text = detail,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                        modifier = Modifier.padding(bottom = 3.dp),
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

internal fun detailFor(widget: Widget, stats: Event.Stats): String? = when (widget) {
    Widget.CPU -> stats.cpuMhz.takeIf { it > 0 }?.let { mhz ->
        if (mhz >= 1000) "%.2f GHz".format(mhz / 1000f) else "$mhz MHz"
    }
    Widget.RAM -> if (stats.ramTotalBytes > 0) {
        "%.1f / %.0f GB".format(stats.ramUsedBytes / GIB, stats.ramTotalBytes / GIB)
    } else null
    Widget.Disk -> if (stats.diskTotalBytes > 0) {
        "%.0f GB free".format(stats.diskFreeBytes / GIB)
    } else null
    else -> null
}

internal const val GIB = 1_073_741_824.0

internal fun meterValue(widget: Widget, stats: Event.Stats): Float? = when (widget) {
    Widget.CPU -> stats.cpu
    Widget.RAM -> stats.ram
    Widget.GPU -> stats.gpu
    Widget.Disk -> if (stats.diskTotalBytes > 0) {
        (stats.diskFreeBytes.toDouble() / stats.diskTotalBytes).toFloat().coerceIn(0f, 1f)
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
    Widget.Disk -> "Disk " + percentText(meterValue(Widget.Disk, stats)) + " free"
    else -> tile.widget.label + " " + percentText(meterValue(tile.widget, stats))
}

internal fun duration(seconds: Long): String = when {
    seconds <= 0 -> "—"
    seconds >= 86_400 -> "%dd %dh".format(seconds / 86_400, seconds % 86_400 / 3600)
    seconds >= 3_600 -> "%dh %dm".format(seconds / 3600, seconds % 3600 / 60)
    seconds >= 60 -> "${seconds / 60}m"
    else -> "${seconds}s"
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

@Composable
private fun Media(
    tile: Tile,
    palette: TilePalette,
    connection: Connection,
    onInspect: (() -> Unit)? = null,
) {
    val media by connection.media.collectAsStateWithLifecycle()
    val motion = rememberMotionEnabled()
    val artSize = if (tile.rows >= 2) 58.dp else 46.dp
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (media.art != null) {
            DecodedImage(media.art, Modifier.size(artSize))
        } else {
            Surface(
                modifier = Modifier.size(artSize),
                shape = RoundedCornerShape(14.dp),
                color = palette.container,
                contentColor = palette.onContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    DeckIcon(tile.icon, palette.onContainer)
                }
            }
        }
        AnimatedContent(
            targetState = media.title to media.artist,
            modifier = Modifier.weight(1f),
            transitionSpec = {
                if (motion) {
                    (fadeIn(tween(220)) + slideInVertically { it / 3 }) togetherWith
                        (fadeOut(tween(150)) + slideOutVertically { -it / 3 })
                } else {
                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                }
            },
            label = "Media text",
        ) { (title, artist) ->
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                TileLabel(title.ifBlank { tile.label }, MaterialTheme.colorScheme.onSurface)
                if (artist.isNotBlank()) {
                    TileLabel(artist, MaterialTheme.colorScheme.onSurfaceVariant, small = true)
                }
            }
        }
        if (media.playing) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(palette.accent),
            )
        }
        if (media.title.isNotBlank()) {
            Surface(
                shape = CircleShape,
                color = palette.container,
                contentColor = palette.onContainer,
                modifier = Modifier.size(32.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (media.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (media.playing) "Playing" else "Paused",
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
        if (onInspect != null) {
            Surface(
                onClick = onInspect,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(28.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.OpenInFull,
                        contentDescription = "Open Now Playing details",
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Fader(
    tile: Tile,
    palette: TilePalette,
    connection: Connection,
    showLabels: Boolean,
    feedback: () -> Unit,
    onAdjusting: (Boolean) -> Unit,
    longClick: () -> Unit,
    interactive: Boolean = true,
) {
    val action = tile.action ?: return
    val audio by connection.audio.collectAsStateWithLifecycle()
    val level = audio.faderValue(action)
    var dragging by remember { mutableStateOf(false) }
    var local by remember { mutableFloatStateOf(0f) }
    var lastSent by remember { mutableStateOf<Long?>(null) }
    val isKnob = tile.kind == TileKind.Knob
    val isVertical = tile.kind == TileKind.Fader && tile.vertical
    val currentAdjusting by rememberUpdatedState(onAdjusting)
    val currentFeedback by rememberUpdatedState(feedback)
    val currentLongClick by rememberUpdatedState(longClick)
    val currentLevel by rememberUpdatedState(level)
    val targetProgress = (if (dragging || lastSent != null) local else level ?: 0f).coerceIn(0f, 1f)
    val motion = rememberMotionEnabled()
    val animatedProgress by animateFloatAsState(
        targetValue = targetProgress,
        animationSpec = if (!motion || dragging) tween(0) else spring(dampingRatio = 0.86f, stiffness = 420f),
        label = "Fader level",
    )
    val displayPercent = (animatedProgress.coerceIn(0f, 1f) * 100).roundToInt()
    val mutedOutput = tile.action is Action.Volume && audio.muted == true
    val thumbScale by animateFloatAsState(
        targetValue = if (dragging) 1.14f else 1f,
        animationSpec = if (motion) LiquidSpring else tween(0),
        label = "Thumb bounce",
    )

    LaunchedEffect(lastSent, level) {
        if (lastSent != null) {
            val current = level
            if (current != null && abs(current - local) < 0.008f) lastSent = null
            else {
                delay(650)
                lastSent = null
            }
        }
    }

    val input = Modifier
        .progressSemantics(targetProgress)
        .semantics {
            contentDescription = tile.label.ifBlank { "Volume" }
            setProgress { value ->
                local = value.coerceIn(0f, 1f)
                lastSent = SystemClock.elapsedRealtime()
                connection.slider(tile.id, action, local, final = true)
                true
            }
        }
        .pointerInput(tile.id, action, isKnob, isVertical, interactive) {
            if (!interactive) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                var changed = false
                val center = Offset(size.width / 2f, size.height / 2f)
                val edgePad = when {
                    isKnob -> 0f
                    isVertical -> size.width / 2f
                    else -> size.height / 2f
                }
                fun update(position: Offset) {
                    local = when {
                        isKnob -> {
                            val angle = Math.toDegrees(atan2((position.y - center.y).toDouble(), (position.x - center.x).toDouble()))
                            ((angle + 225.0).mod(360.0) / 270.0).toFloat()
                                .let { if (it > 1f) if (local >= 0.5f) 1f else 0f else it }
                        }
                        isVertical -> {
                            (1f - (position.y - edgePad) / (size.height - edgePad * 2f).coerceAtLeast(1f)).coerceIn(0f, 1f)
                        }
                        else -> {
                            ((position.x - edgePad) / (size.width - edgePad * 2f).coerceAtLeast(1f)).coerceIn(0f, 1f)
                        }
                    }
                }
                local = currentLevel ?: local
                val gesture = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                    var event: androidx.compose.ui.input.pointer.PointerInputChange
                    do {
                        event = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull false
                        if (event.isConsumed) return@withTimeoutOrNull false
                        if (!event.pressed || (event.position - down.position).getDistance() >= viewConfiguration.touchSlop) {
                            event.consume()
                            if (!event.pressed) {
                                currentFeedback()
                                update(event.position)
                                lastSent = SystemClock.elapsedRealtime()
                                connection.slider(tile.id, action, local, final = true)
                                return@withTimeoutOrNull false
                            }
                            currentFeedback()
                            update(event.position)
                            connection.slider(tile.id, action, local, final = false)
                            return@withTimeoutOrNull true
                        }
                    } while (event.pressed)
                    false
                }
                if (gesture == null) currentLongClick()
                if (gesture != true) return@awaitEachGesture
                dragging = true
                currentAdjusting(true)
                try {
                    do {
                        val step = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        step.consume()
                        if (step.pressed) {
                            changed = true
                            update(step.position)
                            connection.slider(tile.id, action, local, final = false)
                        }
                    } while (step.pressed)
                } finally {
                    dragging = false
                    currentAdjusting(false)
                    if (changed || local != currentLevel) {
                        lastSent = SystemClock.elapsedRealtime()
                        connection.slider(tile.id, action, local, final = true)
                    }
                }
            }
        }

    when {
        isKnob -> {
            Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Dial(
                    level = animatedProgress,
                    palette = palette,
                    capColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    thumbScale = thumbScale,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .widthIn(max = 82.dp)
                        .aspectRatio(1f)
                        .then(input),
                )
                if (showLabels && tile.label.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    TileLabel(tile.label, MaterialTheme.colorScheme.onSurfaceVariant, small = true)
                }
            }
        }
        isVertical -> {
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onLongClick = longClick,
                        onClick = {},
                    ),
            ) {
                val wideSplit = maxWidth >= maxHeight * 1.25f
                if (wideSplit) {
                    Row(
                        Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            Modifier
                                .weight(1f)
                                .padding(end = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterVertically),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (tile.icon.glyph != Glyph.Image && tile.icon.glyph != Glyph.Emoji) {
                                    Icon(tile.icon.glyph.vector, null, Modifier.size(18.dp), tint = palette.accent)
                                }
                                if (showLabels && tile.label.isNotBlank()) {
                                    Text(
                                        text = tile.label,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Text(
                                text = if (mutedOutput) "Muted" else "$displayPercent%",
                                color = if (mutedOutput) palette.accent else MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.headlineSmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                        VerticalLiquidCapsuleSlider(
                            progress = animatedProgress,
                            thumbScale = thumbScale,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            fillColor = palette.accent,
                            tickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f),
                            activeTickColor = Color.White.copy(alpha = 0.45f),
                            modifier = Modifier
                                .width(44.dp)
                                .fillMaxHeight()
                                .then(input),
                        )
                    }
                } else {
                    Column(
                        Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (tile.icon.glyph != Glyph.Image && tile.icon.glyph != Glyph.Emoji) {
                                Icon(tile.icon.glyph.vector, null, Modifier.size(15.dp), tint = palette.accent)
                            }
                            Text(
                                text = if (mutedOutput) "Muted" else "$displayPercent%",
                                color = if (mutedOutput) palette.accent else MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                        VerticalLiquidCapsuleSlider(
                            progress = animatedProgress,
                            thumbScale = thumbScale,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            fillColor = palette.accent,
                            tickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f),
                            activeTickColor = Color.White.copy(alpha = 0.45f),
                            modifier = Modifier
                                .weight(1f)
                                .width(48.dp)
                                .then(input),
                        )
                        val showVerticalLabel = showLabels &&
                            tile.label.isNotBlank() &&
                            tile.action !is Action.Volume &&
                            !tile.label.equals("Volume", ignoreCase = true)
                        if (showVerticalLabel) {
                            TileLabel(tile.label, MaterialTheme.colorScheme.onSurfaceVariant, small = true)
                        }
                    }
                }
            }
        }
        else -> {
            Column(
                Modifier
                    .fillMaxSize()
                    .combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onLongClick = longClick,
                        onClick = {},
                    ),
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (tile.icon.glyph != Glyph.Image && tile.icon.glyph != Glyph.Emoji) {
                        Icon(tile.icon.glyph.vector, null, Modifier.size(18.dp), tint = palette.accent)
                    }
                    if (showLabels) {
                        Text(
                            text = tile.label,
                            modifier = Modifier.weight(1f),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    Text(
                        text = "$displayPercent%",
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
                LiquidCapsuleSlider(
                    progress = animatedProgress,
                    thumbScale = thumbScale,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    fillColor = palette.accent,
                    tickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f),
                    activeTickColor = Color.White.copy(alpha = 0.45f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .then(input),
                )
            }
        }
    }
}

@Composable
private fun LiquidCapsuleSlider(
    progress: Float,
    thumbScale: Float,
    trackColor: Color,
    fillColor: Color,
    tickColor: Color,
    activeTickColor: Color,
    modifier: Modifier,
) {
    Canvas(modifier) {
        val h = size.height
        val r = h / 2f
        val corner = CornerRadius(r)
        val thumbCenterX = r + (size.width - h) * progress.coerceIn(0f, 1f)
        val fillWidth = (thumbCenterX + r).coerceIn(h, size.width)
        val tickRadius = 2.2.dp.toPx()

        drawRoundRect(trackColor, cornerRadius = corner)
        drawRoundRect(fillColor, size = Size(fillWidth, h), cornerRadius = corner)

        for (i in 0..4) {
            val tickX = r + (size.width - h) * (i / 4f)
            if (abs(tickX - thumbCenterX) > h * 0.42f) {
                drawCircle(
                    color = if (tickX < thumbCenterX) activeTickColor else tickColor,
                    radius = tickRadius,
                    center = Offset(tickX, r),
                )
            }
        }

        val thumbRadius = (h * 0.34f) * thumbScale
        drawCircle(
            color = Color.White,
            radius = thumbRadius,
            center = Offset(thumbCenterX, r),
        )
    }
}

@Composable
private fun VerticalLiquidCapsuleSlider(
    progress: Float,
    thumbScale: Float,
    trackColor: Color,
    fillColor: Color,
    tickColor: Color,
    activeTickColor: Color,
    modifier: Modifier,
) {
    Canvas(modifier) {
        val w = size.width
        val r = w / 2f
        val corner = CornerRadius(r)
        val travel = (size.height - w).coerceAtLeast(0f)
        val thumbCenterY = (size.height - r) - travel * progress.coerceIn(0f, 1f)
        val fillTop = (thumbCenterY - r).coerceIn(0f, size.height - w)
        val fillHeight = (size.height - fillTop).coerceIn(w, size.height)
        val tickRadius = 2.2.dp.toPx()

        drawRoundRect(trackColor, cornerRadius = corner)
        drawRoundRect(
            color = fillColor,
            topLeft = Offset(0f, fillTop),
            size = Size(w, fillHeight),
            cornerRadius = corner,
        )

        for (i in 0..4) {
            val tickY = (size.height - r) - travel * (i / 4f)
            if (abs(tickY - thumbCenterY) > w * 0.42f) {
                drawCircle(
                    color = if (tickY > thumbCenterY) activeTickColor else tickColor,
                    radius = tickRadius,
                    center = Offset(r, tickY),
                )
            }
        }

        val thumbRadius = (w * 0.34f) * thumbScale
        drawCircle(
            color = Color.White,
            radius = thumbRadius,
            center = Offset(r, thumbCenterY),
        )
    }
}

@Composable
private fun Dial(
    level: Float,
    palette: TilePalette,
    capColor: Color,
    thumbScale: Float,
    modifier: Modifier,
) {
    Canvas(
        modifier.drawWithCache {
            val stroke = 6.dp.toPx()
            val radius = size.minDimension / 2 - stroke
            val start = Offset(size.width / 2 - radius, size.height / 2 - radius)
            val bounds = Size(radius * 2, radius * 2)
            val cap = Stroke(stroke, cap = StrokeCap.Round)
            onDrawBehind {
                if (radius > 0f) {
                    val angle = Math.toRadians((135f + 270f * level).toDouble())
                    val unit = Offset(cos(angle).toFloat(), sin(angle).toFloat())
                    drawArc(palette.container, 135f, 270f, false, start, bounds, style = cap)
                    drawArc(palette.accent, 135f, 270f * level, false, start, bounds, style = cap)
                    drawCircle(capColor, radius * 0.68f * (0.98f + 0.04f * thumbScale), center)
                    drawCircle(
                        color = Color.White,
                        radius = stroke * 0.42f * thumbScale,
                        center = center + unit * radius,
                    )
                    drawLine(
                        color = palette.accent,
                        start = center + unit * (radius * 0.25f),
                        end = center + unit * (radius * 0.52f),
                        strokeWidth = stroke * 0.55f,
                        cap = StrokeCap.Round,
                    )
                }
            }
        },
    ) {}
}
