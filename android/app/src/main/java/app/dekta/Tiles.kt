package app.dekta

import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Base64
import android.util.LruCache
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
import androidx.compose.foundation.gestures.waitForUpOrCancellation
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

private val decodedImageCache = object : LruCache<String, androidx.compose.ui.graphics.ImageBitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: String, value: androidx.compose.ui.graphics.ImageBitmap): Int =
        value.width * value.height * 4
}

@Composable
internal fun DecodedImage(data: String?, modifier: Modifier, description: String? = null) {
    val cached = remember(data) { data?.let { decodedImageCache.get(it) } }
    val bitmap by produceState<androidx.compose.ui.graphics.ImageBitmap?>(cached, data) {
        if (data == null) {
            value = null
            return@produceState
        }
        val hit = decodedImageCache.get(data)
        if (hit != null) {
            value = hit
            return@produceState
        }
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = Base64.decode(data, Base64.DEFAULT)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 384 || bounds.outHeight / sample > 384) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                    ?.asImageBitmap()
            }.getOrNull()?.also { decoded ->
                decodedImageCache.put(data, decoded)
            }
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
internal fun TileLabel(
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
    is Action.MicMute -> micMuted
    is Action.Volume -> if (action.operation == VolumeOperation.Mute) muted else null
    is Action.MicVolume -> if (action.operation == VolumeOperation.Mute) micMuted else null
    is Action.AppVolume -> if (action.operation == VolumeOperation.Mute) application(action.app)?.muted else null
    is Action.Output -> outputId?.let { it == action.device }
    is Action.Input -> inputId?.let { it == action.device }
    else -> null
}

fun Action?.hasToggleFeedback(): Boolean = when (this) {
    is Action.MicMute, is Action.Output, is Action.Input -> true
    is Action.Volume -> operation == VolumeOperation.Mute
    is Action.MicVolume -> operation == VolumeOperation.Mute
    is Action.AppVolume -> operation == VolumeOperation.Mute
    else -> false
}

internal fun Event.State.faderValue(action: Action?): Float? = when (action) {
    is Action.AppVolume -> application(action.app)?.volume
    is Action.Volume -> volume
    is Action.MicVolume -> micVolume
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
    pageNames: Map<String, String> = emptyMap(),
    click: () -> Unit,
    longClick: (() -> Unit)? = null,
    onInspect: (() -> Unit)? = null,
    preview: Boolean = false,
    feedback: () -> Unit,
) {
    val isAddTile = tile.id == ADD_TILE
    val isBackTile = tile.id == BACK_TILE
    val isInstrumentKind = tile.kind in setOf(TileKind.Fader, TileKind.Knob, TileKind.Meter, TileKind.Clock, TileKind.NowPlaying)
    val interactiveFader = !editing && !preview && (tile.kind == TileKind.Fader || tile.kind == TileKind.Knob)
    val motion = rememberMotionEnabled()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var heldPressed by remember { mutableStateOf(false) }
    var adjusting by remember { mutableStateOf(false) }

    val editT by rememberParallelFloat(
        target = if (editing) 1f else 0f,
        spec = if (motion) spring(dampingRatio = 0.84f, stiffness = 440f) else snap(),
    )
    val pressT by rememberParallelFloat(
        target = if (pressed || heldPressed) 1f else 0f,
        spec = if (motion) {
            if (pressed || heldPressed) spring(dampingRatio = 0.70f, stiffness = 680f)
            else spring(dampingRatio = 0.62f, stiffness = 440f)
        } else snap(),
    )
    val dragT by rememberParallelFloat(
        target = if (dragging) 1f else 0f,
        spec = if (motion) spring(dampingRatio = 0.68f, stiffness = 560f) else snap(),
    )

    val remoteToggle = if (tile.kind == TileKind.Toggle && tile.action.hasToggleFeedback()) {
        val toggleFlow = remember(connection, tile.action) {
            connection.audio.map { it.toggleState(tile.action) ?: false }.distinctUntilChanged()
        }
        val state by toggleFlow.collectAsStateWithLifecycle(
            initialValue = connection.audio.value.toggleState(tile.action) ?: false,
        )
        state
    } else localToggle
    val toggleT by rememberParallelFloat(
        target = if (remoteToggle) 1f else 0f,
        spec = if (motion) spring(dampingRatio = 0.78f, stiffness = 500f) else snap(),
    )

    val tokens = LocalDektaColors.current
    val palette = tile.tint.palette()
    val offContainer = lerp(tokens.surface, palette.container, 0.34f)
    val instrumentContainer = lerp(tokens.surface, palette.container, 0.66f)
    val offContent = tokens.onSurfaceVariant

    val containerColor = when {
        isAddTile -> offContainer
        isBackTile -> tokens.accentContainer
        isInstrumentKind -> instrumentContainer
        tile.kind == TileKind.Toggle -> lerp(offContainer, palette.container, toggleT.coerceIn(0f, 1f))
        else -> palette.container
    }
    val contentColor = when {
        isAddTile -> tokens.accent
        isBackTile -> tokens.accent
        isInstrumentKind -> tokens.onSurface
        tile.kind == TileKind.Toggle -> lerp(offContent, palette.onContainer, toggleT.coerceIn(0f, 1f))
        else -> palette.onContainer
    }
    val baseCorner = if (isInstrumentKind) DektaRadii.card else cornerRadiusDp.coerceIn(6, 24).dp
    val pressedCorner = (baseCorner.value * 0.75f).coerceAtLeast(6f).dp
    val animatedCorner = lerpDp(baseCorner, pressedCorner, pressT.coerceIn(0f, 1f))
    val scale = (1f - 0.015f * pressT - (if (adjusting) 0.015f else 0f)) * (1f + 0.04f * dragT)
    val contentScale = 1f - 0.04f * pressT
    val pressDimAlpha = 0.08f * pressT.coerceIn(0f, 1f)
    val tileShape = RoundedCornerShape(animatedCorner)

    Surface(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            },
        shape = tileShape,
        color = containerColor,
        contentColor = contentColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        val holdableAction = if (!editing && !preview && tile.kind == TileKind.Button) tile.action?.takeIf { it.isHoldable() } else null
        val clickableModifier = if (interactiveFader) {
            Modifier
        } else if (holdableAction != null) {
            Modifier.pointerInput(tile.id, holdableAction) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    heldPressed = true
                    feedback()
                    connection.sendPress(tile.id, holdableAction)
                    try {
                        waitForUpOrCancellation()
                    } finally {
                        heldPressed = false
                        connection.sendRelease(tile.id)
                    }
                }
            }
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
                                    interactive = !editing && !preview,
                                )
                                TileKind.Meter -> Meter(tile, palette, connection)
                                TileKind.Clock -> Clock(tile, palette, showLabels)
                                TileKind.NowPlaying -> Media(tile, palette, connection, onInspect = if (!editing && !preview) onInspect else null)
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
                    val wide = tile.cols >= 2
                    val tall = tile.rows >= 2
                    val needAudio = !isAddTile && !isBackTile &&
                        (tile.kind == TileKind.Toggle || tile.action is Action.Output)
                    val detailText = if (!isAddTile && !isBackTile) {
                        if (needAudio) {
                            val audioState by connection.audio.collectAsStateWithLifecycle()
                            tileDetailSubtitle(tile, audioState, localToggle, pageNames, wide = wide, tall = tall)
                        } else {
                            tileDetailSubtitle(tile, null, localToggle, pageNames, wide = wide, tall = tall)
                        }
                    } else null
                    val showDetail = showLabels &&
                        detailText != null &&
                        !detailText.equals(tile.label, ignoreCase = true)

                    if (wide && !tall && !isAddTile && !isBackTile) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            DeckIcon(tile.icon, contentColor, size = 28.dp)
                            if (showLabels || editT > 0.01f) {
                                val labelAlpha = if (showLabels) 1f else editT.coerceIn(0f, 1f)
                                Column(
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .graphicsLayer { alpha = labelAlpha },
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    TileLabel(tile.label, contentColor, maxLines = 1)
                                    if (showDetail) {
                                        Text(
                                            text = detailText,
                                            color = contentColor.copy(alpha = 0.74f),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(if (compact) 3.dp else 6.dp),
                        ) {
                            DeckIcon(
                                tile.icon,
                                contentColor,
                                size = when {
                                    tall -> 30.dp
                                    compact -> 22.dp
                                    else -> 26.dp
                                },
                            )
                            if (showLabels || isAddTile || isBackTile || editT > 0.01f) {
                                val labelAlpha = if (showLabels || isAddTile || isBackTile) 1f else editT.coerceIn(0f, 1f)
                                Column(
                                    modifier = Modifier.graphicsLayer { alpha = labelAlpha },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    TileLabel(tile.label, contentColor, maxLines = if (wide) 2 else 1)
                                    if (showDetail) {
                                        Text(
                                            text = detailText,
                                            color = contentColor.copy(alpha = 0.74f),
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = if (tall) 2 else 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun tileDetailSubtitle(
    tile: Tile,
    audio: Event.State?,
    localToggle: Boolean,
    pageNames: Map<String, String>,
    wide: Boolean,
    tall: Boolean,
): String? = when (tile.kind) {
    TileKind.Folder -> {
        val count = tile.children.sumOf { it.tiles.size }
        val pages = tile.children.size
        if (wide || tall) {
            "$pages ${if (pages == 1) "page" else "pages"} · $count ${if (count == 1) "tile" else "tiles"}"
        } else {
            "$count ${if (count == 1) "tile" else "tiles"}"
        }
    }
    TileKind.Page -> {
        val dest = tile.destination?.let { pageNames[it] }
        if (dest != null) "→ $dest" else "Page link"
    }
    TileKind.Toggle -> {
        val active = if (tile.action.hasToggleFeedback()) audio?.toggleState(tile.action) == true else localToggle
        val stateLabel = when (tile.action) {
            is Action.MicMute -> if (active) "Muted" else "Live"
            is Action.Volume -> if (tile.action.operation == VolumeOperation.Mute) {
                if (active) "Muted" else "Active"
            } else if (active) "On" else "Off"
            is Action.MicVolume -> if (tile.action.operation == VolumeOperation.Mute) {
                if (active) "Muted" else "Live"
            } else if (active) "On" else "Off"
            is Action.AppVolume -> if (tile.action.operation == VolumeOperation.Mute) {
                if (active) "Muted" else "Active"
            } else if (active) "On" else "Off"
            is Action.Output, is Action.Input -> if (active) "Selected" else actionSummary(tile.action, audio)
            else -> if (active) "On" else "Off"
        }
        if (wide || tall) {
            val summary = actionSummary(tile.action, audio)
            if (summary != null && summary != stateLabel) "$stateLabel · $summary" else stateLabel
        } else stateLabel
    }
    TileKind.Button -> actionSummary(tile.action, audio)
    else -> null
}

private val keyDisplayNames = mapOf(
    0x11 to "Ctrl", 0x10 to "Shift", 0x12 to "Alt", 0x5B to "Win", 0x0D to "Enter",
    0x1B to "Esc", 0x09 to "Tab", 0x20 to "Space", 0x08 to "Bksp", 0x2E to "Del",
) + (1..24).associate { (0x6F + it) to "F$it" }

private fun actionSummary(action: Action?, audio: Event.State?): String? = when (action) {
    is Action.Hotkey -> action.keys.joinToString("+") { code ->
        keyDisplayNames[code]
            ?: if (code in 0x30..0x39 || code in 0x41..0x5A) code.toChar().toString() else "0x${code.toString(16)}"
    }
    is Action.Text -> "“${action.text.trim().take(16)}”"
    is Action.Launch -> action.target.trim().substringAfterLast('\\').substringAfterLast('/')
    is Action.Media -> when (action.operation) {
        MediaOperation.PlayPause -> "Play / Pause"
        MediaOperation.Next -> "Next track"
        MediaOperation.Previous -> "Previous"
        MediaOperation.Stop -> "Stop"
        MediaOperation.SeekForward -> "Seek +10s"
        MediaOperation.SeekBackward -> "Seek −10s"
    }
    is Action.Volume -> when (action.operation) {
        VolumeOperation.Up -> "Vol +${((action.value ?: 0.05f) * 100).roundToInt()}%"
        VolumeOperation.Down -> "Vol −${((action.value ?: 0.05f) * 100).roundToInt()}%"
        VolumeOperation.Mute -> "Master mute"
        VolumeOperation.Set -> "Set ${((action.value ?: 0f) * 100).roundToInt()}%"
    }
    is Action.MicVolume -> when (action.operation) {
        VolumeOperation.Up -> "Mic +${((action.value ?: 0.05f) * 100).roundToInt()}%"
        VolumeOperation.Down -> "Mic −${((action.value ?: 0.05f) * 100).roundToInt()}%"
        VolumeOperation.Mute -> "Mic mute"
        VolumeOperation.Set -> "Mic ${((action.value ?: 0f) * 100).roundToInt()}%"
    }
    is Action.AppVolume -> action.app
    is Action.MicMute -> if (action.pushToTalk) "Push-to-talk" else "Mic mute"
    is Action.Output -> audio?.outputs?.firstOrNull { it.id == action.device }?.name ?: "Audio output"
    is Action.Input -> audio?.inputs?.firstOrNull { it.id == action.device }?.name ?: "Audio input"
    is Action.Command -> action.program.trim().substringAfterLast('\\').substringAfterLast('/')
    is Action.Window -> "${action.operation.name} window"
    is Action.Focus -> "Focus ${action.app}"
    is Action.Desktop -> "${action.operation.name} desktop"
    is Action.Clipboard -> "Copy “${action.text.trim().take(16)}”"
    is Action.Brightness -> when (action.operation) {
        VolumeOperation.Up -> "Bright +${((action.value ?: 0.05f) * 100).roundToInt()}%"
        VolumeOperation.Down -> "Bright −${((action.value ?: 0.05f) * 100).roundToInt()}%"
        else -> "Brightness"
    }
    is Action.Webhook -> "${action.method.name} webhook"
    is Action.Power -> "${action.operation.name} PC"
    is Action.Sequence -> "${action.steps.size} ${if (action.steps.size == 1) "step" else "steps"}"
    is Action.Delay -> "${action.ms} ms"
    null -> null
}
