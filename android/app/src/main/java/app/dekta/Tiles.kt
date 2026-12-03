package app.dekta

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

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
private fun DecodedImage(data: String?, modifier: Modifier, description: String? = null) {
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
    bitmap?.let { Image(it, description, modifier.clip(RoundedCornerShape(9.dp)), contentScale = ContentScale.Crop) }
}

@Composable
fun DeckIcon(icon: TileIcon, tint: Color, modifier: Modifier = Modifier) {
    when (icon.glyph) {
        Glyph.Emoji -> Text(icon.emoji, modifier, fontSize = 25.sp, maxLines = 1)
        Glyph.Image -> DecodedImage(icon.image, modifier.size(32.dp), "Image")
        else -> Icon(icon.glyph.vector, null, modifier.size(26.dp), tint = lerp(Ink, tint, .55f))
    }
}

@Composable
private fun TileLabel(label: String, modifier: Modifier = Modifier, small: Boolean = false) {
    if (label.isNotBlank()) Text(label, modifier, color = Ink, fontSize = if (small) 11.sp else 13.sp,
        style = MaterialTheme.typography.labelLarge, letterSpacing = 0.sp,
        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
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

private fun Event.State.faderValue(action: Action?): Float? = when (action) {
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
    click: () -> Unit,
    longClick: () -> Unit,
    feedback: () -> Unit,
) {
    val interactiveFader = !editing && (tile.kind == TileKind.Fader || tile.kind == TileKind.Knob)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var adjusting by remember { mutableStateOf(false) }
    val pressure = animateFloatAsState(if (pressed || adjusting) 1f else 0f,
        spring(dampingRatio = .78f, stiffness = 520f), label = "Tile press")
    val flash = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val pulse = {
        scope.launch {
            flash.snapTo(1f)
            flash.animateTo(0f, tween(160))
        }
        Unit
    }
    val remoteToggle = if (tile.kind == TileKind.Toggle && tile.action.hasToggleFeedback()) {
        val flow = remember(connection, tile.action) { connection.audio.map { it.toggleState(tile.action) } }
        flow.collectAsStateWithLifecycle(connection.audio.value.toggleState(tile.action)).value ?: false
    } else localToggle
    val tint = tile.tint.color
    val instrument = !editing && tile.kind in setOf(TileKind.Fader, TileKind.Knob, TileKind.Meter, TileKind.Clock, TileKind.NowPlaying)
    val shell = if (instrument) {
        Modifier.clip(RoundedCornerShape(17.dp)).background(
            Brush.linearGradient(listOf(lerp(Midnight, tint, .135f), Color(0x7210192D), Color(0x35453960))),
        ).pressLight(tint) { maxOf(pressure.value, flash.value) }
    } else Modifier.gel(tint, dim = tile.kind == TileKind.Toggle && !remoteToggle, lit = tile.kind == TileKind.Toggle && remoteToggle,
        press = { maxOf(pressure.value, flash.value) })

    Box(modifier.graphicsLayer {
        val scale = 1f - .04f * pressure.value
        scaleX = scale
        scaleY = scale
    }.then(shell).then(
        if (interactiveFader) Modifier else Modifier.combinedClickable(
            interactionSource = interaction, indication = null, onLongClick = longClick, onClick = { pulse(); click() },
            onLongClickLabel = if (editing) "Edit tile" else "Edit deck",
            role = if (tile.kind == TileKind.Toggle) Role.Switch else Role.Button,
        )
    ).padding(horizontal = 10.dp, vertical = 7.dp), contentAlignment = Alignment.Center) {
        if (tile.kind == TileKind.Toggle) {
            Box(Modifier.align(Alignment.TopEnd).padding(3.dp).size(6.dp)
                .background(if (remoteToggle) tint else tint.copy(alpha = .24f), RoundedCornerShape(50)))
        }
        when {
            interactiveFader -> Fader(tile, connection, { pulse(); feedback() }, { adjusting = it }, longClick)
            !editing && tile.kind == TileKind.Meter -> Meter(tile, connection)
            !editing && tile.kind == TileKind.Clock -> Clock(tile)
            !editing && tile.kind == TileKind.NowPlaying -> Media(tile, connection)
            else -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                DeckIcon(tile.icon, tint)
                TileLabel(tile.label)
            }
        }
    }
}

@Composable
private fun Clock(tile: Tile) {
    val time by produceState(LocalTime.now()) {
        while (true) {
            val current = LocalTime.now()
            value = current
            delay(((60 - current.second) * 1000L - current.nano / 1_000_000L).coerceAtLeast(1L))
        }
    }
    val format = remember { DateTimeFormatter.ofPattern("h:mm") }
    val period = remember { DateTimeFormatter.ofPattern("a") }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(time.format(format), Modifier.alignByBaseline(), color = Ink, style = MaterialTheme.typography.headlineSmall,
                fontSize = 27.sp, letterSpacing = (-.8).sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(time.format(period), Modifier.alignByBaseline(), color = tile.tint.color, fontSize = 10.sp,
                letterSpacing = 0.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        Text(tile.label, color = SoftInk, fontSize = 11.sp, letterSpacing = 0.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Meter(tile: Tile, connection: Connection) {
    val stats by connection.stats.collectAsStateWithLifecycle()
    val value = when (tile.widget) {
        Widget.CPU -> stats.cpu
        Widget.RAM -> stats.ram
        Widget.GPU -> stats.gpu
        Widget.Network -> null
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 3.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(tile.icon.glyph.vector, null, Modifier.size(14.dp), tint = tile.tint.color)
            Text(tile.label, color = SoftInk, fontSize = 11.sp, letterSpacing = 0.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (tile.widget == Widget.Network) {
            TileLabel("↓ " + rate(stats.rxBps))
            TileLabel("↑ " + rate(stats.txBps), small = true)
        } else {
            Text(value?.let { (it * 100).roundToInt().toString() + "%" } ?: "—", color = Ink, fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold, letterSpacing = (-.4).sp, maxLines = 1)
            MeterTrack(value ?: 0f, tile.tint.color)
        }
    }
}

private fun rate(bytes: Long): String = when {
    bytes >= 1_048_576 -> "%.1f MB/s".format(bytes / 1_048_576.0)
    bytes >= 1024 -> "%.0f KB/s".format(bytes / 1024.0)
    else -> "$bytes B/s"
}

@Composable
private fun MeterTrack(level: Float, tint: Color) {
    Canvas(Modifier.fillMaxWidth().height(4.dp).drawWithCache {
        val brush = Brush.horizontalGradient(listOf(tint.copy(alpha = .55f), tint))
        val corners = CornerRadius(size.height / 2)
        onDrawBehind {
            drawRoundRect(Midnight.copy(alpha = .8f), cornerRadius = corners)
            drawRoundRect(brush, size = Size(size.width * level.coerceIn(0f, 1f), size.height), cornerRadius = corners)
        }
    }) {}
}

@Composable
private fun Media(tile: Tile, connection: Connection) {
    val media by connection.media.collectAsStateWithLifecycle()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (media.art != null) DecodedImage(media.art, Modifier.size(42.dp))
        else DeckIcon(tile.icon, tile.tint.color)
        Column(Modifier.weight(1f, fill = false)) {
            TileLabel(media.title.ifBlank { tile.label })
            if (media.artist.isNotBlank()) TileLabel(media.artist, small = true)
        }
    }
}

@Composable
private fun Fader(tile: Tile, connection: Connection, feedback: () -> Unit, onAdjusting: (Boolean) -> Unit, longClick: () -> Unit) {
    val action = tile.action ?: return
    val remote = remember(connection, action) { connection.audio.map { it.faderValue(action) } }
    val level by remote.collectAsStateWithLifecycle(connection.audio.value.faderValue(action))
    var dragging by remember { mutableStateOf(false) }
    var local by remember { mutableFloatStateOf(0f) }
    var lastSent by remember { mutableStateOf<Long?>(null) }
    val isKnob = tile.kind == TileKind.Knob
    val currentAdjusting by rememberUpdatedState(onAdjusting)
    val currentFeedback by rememberUpdatedState(feedback)
    val currentLongClick by rememberUpdatedState(longClick)
    val currentLevel by rememberUpdatedState(level)
    val progress = if (dragging || lastSent != null) local else level ?: 0f
    LaunchedEffect(lastSent, level) {
        if (lastSent != null) {
            if (level != null && abs(level!! - local) < .008f) lastSent = null
            else { delay(650); lastSent = null }
        }
    }
    val input = Modifier.progressSemantics(progress)
        .semantics {
            contentDescription = tile.label.ifBlank { "Volume" }
            setProgress { value ->
                local = value.coerceIn(0f, 1f)
                lastSent = android.os.SystemClock.elapsedRealtime()
                connection.slider(tile.id, action, local, final = true)
                true
            }
        }
        .pointerInput(tile.id, action, isKnob) {
            awaitEachGesture {
                val down = awaitFirstDown()
                var changed = false
                val xInset = 9.dp.toPx()
                val center = Offset(size.width / 2f, size.height / 2f)
                fun update(position: Offset) {
                    local = if (isKnob) {
                        val angle = Math.toDegrees(atan2((position.y - center.y).toDouble(), (position.x - center.x).toDouble()))
                        ((angle + 225.0).mod(360.0) / 270.0).toFloat().let { if (it > 1f) if (local >= .5f) 1f else 0f else it }
                    } else ((position.x - xInset) / (size.width - xInset * 2f).coerceAtLeast(1f)).coerceIn(0f, 1f)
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
                                lastSent = android.os.SystemClock.elapsedRealtime()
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
                        lastSent = android.os.SystemClock.elapsedRealtime()
                        connection.slider(tile.id, action, local, final = true)
                    }
                }
            }
        }
    val tint = tile.tint.color
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        if (isKnob) {
            Dial(progress, tint, Modifier.weight(1f, fill = false).widthIn(max = 80.dp).aspectRatio(1f).then(input))
            TileLabel(tile.label, small = true)
        } else {
            Row(Modifier.fillMaxWidth().padding(horizontal = 3.dp), horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (tile.icon.glyph != Glyph.Image && tile.icon.glyph != Glyph.Emoji) {
                    Icon(tile.icon.glyph.vector, null, Modifier.size(16.dp), tint = tint)
                }
                Text(tile.label, Modifier.weight(1f), color = SoftInk, fontSize = 12.sp,
                    letterSpacing = 0.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text((progress * 100).roundToInt().toString(), Modifier.alignByBaseline(),
                        color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, letterSpacing = (-.5).sp)
                    Text("%", Modifier.alignByBaseline(), color = tint, fontSize = 10.sp, letterSpacing = 0.sp)
                }
            }
            SliderTrack(progress, tint, Modifier.fillMaxWidth().height(38.dp).then(input))
        }
    }
}

@Composable
private fun SliderTrack(level: Float, tint: Color, modifier: Modifier) {
    Canvas(modifier.drawWithCache {
        val radius = 9.dp.toPx()
        val track = 6.dp.toPx()
        val y = size.height / 2
        val x = radius + (size.width - radius * 2) * level
        val gripHeight = 23.dp.toPx()
        val gripWidth = 15.dp.toPx()
        val fill = Brush.verticalGradient(listOf(lerp(tint, Color.White, .78f), tint, lerp(tint, Midnight, .52f)),
            y - gripHeight / 2, y + gripHeight / 2)
        val groove = Brush.horizontalGradient(listOf(tint.copy(alpha = .4f), tint.copy(alpha = .92f)))
        val grip = Offset(x - gripWidth / 2, y - gripHeight / 2)
        val gripSize = Size(gripWidth, gripHeight)
        val rim = CornerRadius(5.dp.toPx())
        onDrawBehind {
            drawRoundRect(Midnight, Offset(radius, y - track / 2), Size(size.width - radius * 2, track), CornerRadius(track))
            drawRoundRect(groove, Offset(radius, y - track / 2), Size((x - radius).coerceAtLeast(0f), track), CornerRadius(track))
            repeat(11) { index ->
                val mark = radius + (size.width - radius * 2) * index / 10f
                val start = y + 8.dp.toPx()
                val end = start + if (index % 5 == 0) 4.dp.toPx() else 2.dp.toPx()
                drawLine(tint.copy(alpha = if (mark <= x) .65f else .24f), Offset(mark, start), Offset(mark, end), 1.dp.toPx())
            }
            drawCircle(tint.copy(alpha = .16f), radius * 1.75f, Offset(x, y))
            drawRoundRect(fill, grip, gripSize, rim)
            drawRoundRect(Color.White.copy(alpha = .6f), grip, gripSize, rim, style = Stroke(1.dp.toPx()))
            drawLine(Midnight.copy(alpha = .64f), Offset(x - gripWidth * .27f, y + 1.dp.toPx()), Offset(x + gripWidth * .27f, y + 1.dp.toPx()), 1.dp.toPx(), StrokeCap.Round)
        }
    }) {}
}

@Composable
private fun Dial(level: Float, tint: Color, modifier: Modifier) {
    Canvas(modifier.drawWithCache {
        val stroke = 4.dp.toPx()
        val radius = size.minDimension / 2 - stroke
        val start = Offset(size.width / 2 - radius, size.height / 2 - radius)
        val bounds = Size(radius * 2, radius * 2)
        val cap = Stroke(stroke, cap = StrokeCap.Round)
        val brush = Brush.verticalGradient(listOf(lerp(tint, Ink, .36f), lerp(tint, Midnight, .78f)))
        val angle = Math.toRadians((135f + 270f * level).toDouble())
        val unit = Offset(kotlin.math.cos(angle).toFloat(), kotlin.math.sin(angle).toFloat())
        onDrawBehind {
            if (radius > 0f) {
                drawArc(Midnight, 135f, 270f, false, start, bounds, style = cap)
                drawArc(tint, 135f, 270f * level, false, start, bounds, style = cap)
                drawCircle(brush, radius * .76f, center)
                drawLine(Ink, center + unit * (radius * .35f), center + unit * (radius * .63f), stroke * .65f, StrokeCap.Round)
            }
        }
    }) {}
}
