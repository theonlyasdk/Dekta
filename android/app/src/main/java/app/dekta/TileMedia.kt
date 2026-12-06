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
internal fun Media(
    tile: Tile,
    palette: TilePalette,
    connection: Connection,
    onInspect: (() -> Unit)? = null,
) {
    val media by connection.media.collectAsStateWithLifecycle()
    val motion = rememberMotionEnabled()
    val wide = tile.cols >= 2
    val tall = tile.rows >= 2
    val artSize = when {
        tall -> 56.dp
        wide -> 46.dp
        else -> 32.dp
    }

    @Composable
    fun ArtBox(modifier: Modifier = Modifier) {
        if (media.art != null) {
            DecodedImage(media.art, modifier.size(artSize))
        } else {
            Surface(
                modifier = modifier.size(artSize),
                shape = RoundedCornerShape(if (wide || tall) 14.dp else 10.dp),
                color = palette.container,
                contentColor = palette.onContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    DeckIcon(tile.icon, palette.onContainer, size = if (wide || tall) 24.dp else 18.dp)
                }
            }
        }
    }

    if (!wide && !tall) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ArtBox()
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (media.title.isNotBlank()) {
                        Surface(
                            shape = CircleShape,
                            color = palette.container,
                            contentColor = palette.onContainer,
                            modifier = Modifier.size(26.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (media.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (media.playing) "Playing" else "Paused",
                                    modifier = Modifier.size(15.dp),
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
                            modifier = Modifier.size(24.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.OpenInFull,
                                    contentDescription = "Open Now Playing details",
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                TileLabel(media.title.ifBlank { tile.label }, MaterialTheme.colorScheme.onSurface)
                Text(
                    text = when {
                        media.artist.isNotBlank() -> media.artist
                        media.title.isNotBlank() -> if (media.playing) "Playing" else "Paused"
                        else -> "Nothing playing"
                    },
                    color = if (media.playing) palette.accent else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        return
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = if (tall) Arrangement.SpaceBetween else Arrangement.Center,
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ArtBox()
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
                    TileLabel(
                        label = title.ifBlank { tile.label },
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = if (tall) 2 else 1,
                    )
                    val subtitle = when {
                        artist.isNotBlank() -> if (title.isNotBlank() && wide) {
                            "$artist · ${if (media.playing) "Playing" else "Paused"}"
                        } else artist
                        title.isNotBlank() -> if (media.playing) "Playing" else "Paused"
                        else -> "Nothing playing"
                    }
                    Text(
                        text = subtitle,
                        color = if (media.playing && artist.isBlank()) palette.accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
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
            if (!tall && media.title.isNotBlank()) {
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
        if (tall) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf(
                    Triple(Icons.Rounded.SkipPrevious, "Previous", MediaOperation.Previous),
                    Triple(if (media.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (media.playing) "Pause" else "Play", MediaOperation.PlayPause),
                    Triple(Icons.Rounded.SkipNext, "Next", MediaOperation.Next),
                ).forEachIndexed { idx, (iconVec, desc, op) ->
                    val primary = idx == 1
                    Surface(
                        onClick = { connection.press(tile.id, Action.Media(op)) },
                        shape = CircleShape,
                        color = if (primary) palette.container else MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = if (primary) palette.onContainer else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .weight(if (primary) 1.3f else 1f)
                            .height(34.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(iconVec, desc, Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}

