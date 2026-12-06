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

@Composable
internal fun Fader(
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
    val mutedOutput = when (tile.action) {
        is Action.Volume -> audio.muted == true
        is Action.AppVolume -> audio.apps.firstOrNull { it.app.equals(tile.action.app, true) }?.muted == true
        else -> false
    }
    val faderSubtitle = (tile.action as? Action.AppVolume)?.app
        ?.takeUnless { it.equals(tile.label, ignoreCase = true) }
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
                Box(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .widthIn(max = 82.dp)
                        .aspectRatio(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Dial(
                        level = animatedProgress,
                        palette = palette,
                        capColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        thumbScale = thumbScale,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(input),
                    )
                    Text(
                        text = if (mutedOutput) "Mute" else "$displayPercent%",
                        color = if (mutedOutput) palette.accent else MaterialTheme.colorScheme.onSurface,
                        style = (if (tile.cols == 1 && tile.rows == 1) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium)
                            .copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (showLabels && tile.label.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    TileLabel(tile.label, MaterialTheme.colorScheme.onSurfaceVariant, small = true)
                    if (faderSubtitle != null && (tile.cols >= 2 || tile.rows >= 2)) {
                        Text(
                            text = faderSubtitle,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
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
                        text = if (mutedOutput) "Muted" else "$displayPercent%",
                        color = if (mutedOutput) palette.accent else MaterialTheme.colorScheme.onSurface,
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
internal fun Dial(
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
