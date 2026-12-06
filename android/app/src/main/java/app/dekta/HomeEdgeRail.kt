@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package app.dekta

import android.view.SoundEffectConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateBounds
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.NoteAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue
import kotlin.math.roundToInt

private data class LinkPresentation(
    val dot: Color,
    val container: Color,
    val content: Color,
    val label: String,
)

@Composable
internal fun LeftEdgeRail(
    cutoutLeft: Dp,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    pages: List<Page>,
    currentPage: Int,
    onSelectPage: (Int) -> Unit,
    link: Link,
    connection: Connection,
    onOpenPairing: () -> Unit,
    motion: Boolean,
) {
    val railWidth = (cutoutLeft + 14.dp).coerceAtLeast(36.dp)
    Box(
        modifier = Modifier
            .width(railWidth)
            .fillMaxHeight()
            .padding(vertical = 12.dp),
    ) {
        // Top-left compact Fullscreen exit button behind the notch margin when in fullscreen
        AnimatedVisibility(
            visible = fullscreen,
            enter = if (motion) scaleIn(LiquidFastSpring) + fadeIn(tween(150)) else fadeIn(tween(0)),
            exit = if (motion) scaleOut(tween(120)) + fadeOut(tween(120)) else fadeOut(tween(0)),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(start = 8.dp),
        ) {
            val (interaction, scale) = rememberLiquidPress()
            Surface(
                onClick = onToggleFullscreen,
                interactionSource = interaction,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.88f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                shadowElevation = 3.dp,
                modifier = Modifier
                    .size(34.dp)
                    .graphicsLayer {
                        scaleX = scale.value
                        scaleY = scale.value
                    }
                    .semantics { contentDescription = "Exit full screen" },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.FullscreenExit, "Exit full screen", Modifier.size(18.dp))
                }
            }
        }

        // Center-right of rail (clears camera hole): vertical page dots indicator
        if (pages.size > 1) {
            val (pillInteraction, pillScale) = rememberLiquidPress()
            Surface(
                onClick = { onSelectPage((currentPage + 1) % pages.size) },
                interactionSource = pillInteraction,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .padding(end = 2.dp)
                    .graphicsLayer {
                        scaleX = pillScale.value
                        scaleY = pillScale.value
                    }
                    .semantics { contentDescription = "Next page" },
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    pages.forEachIndexed { index, item ->
                        val selected = index == currentPage
                        val dotHeight by animateDpAsState(
                            targetValue = if (selected) 22.dp else 7.dp,
                            animationSpec = if (motion) spring(dampingRatio = 0.60f, stiffness = 460f) else tween(0),
                            label = "Vertical page dot height",
                        )
                        val color by animateColorAsState(
                            targetValue = if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                            animationSpec = tween(180),
                            label = "Vertical page dot color",
                        )
                        Box(
                            modifier = Modifier
                                .width(7.dp)
                                .height(dotHeight)
                                .clip(CircleShape)
                                .background(color)
                                .semantics { contentDescription = item.name },
                        )
                    }
                }
            }
        }

        // Bottom-left compact status badge behind notch margin when in fullscreen
        AnimatedVisibility(
            visible = fullscreen,
            enter = if (motion) scaleIn(LiquidFastSpring) + fadeIn(tween(150)) else fadeIn(tween(0)),
            exit = if (motion) scaleOut(tween(120)) + fadeOut(tween(120)) else fadeOut(tween(0)),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 8.dp),
        ) {
            LinkStatusBadge(link = link, connection = connection, click = onOpenPairing)
        }
    }
}

@Composable
private fun LinkStatusBadge(link: Link, connection: Connection, click: () -> Unit) {
    val audio by connection.audio.collectAsStateWithLifecycle()
    val lime = Tint.Lime.palette()
    val amber = Tint.Amber.palette()
    val violet = Tint.Violet.palette()
    val red = Tint.Red.palette()
    val presentation = when (link.status) {
        LinkStatus.Offline -> LinkPresentation(
            red.accent,
            MaterialTheme.colorScheme.surfaceContainer,
            MaterialTheme.colorScheme.onSurfaceVariant,
            "Offline",
        )
        LinkStatus.Connecting -> LinkPresentation(violet.accent, violet.container, violet.onContainer, "Linking")
        LinkStatus.Waiting -> LinkPresentation(amber.accent, amber.container, amber.onContainer, "Approve")
        LinkStatus.Online -> if (audio.paused) {
            LinkPresentation(amber.accent, amber.container, amber.onContainer, "Paused")
        } else {
            LinkPresentation(lime.accent, lime.container, lime.onContainer, "Online")
        }
    }
    val dot by animateColorAsState(presentation.dot, tween(200), label = "Fullscreen status dot")
    val bg by animateColorAsState(presentation.container, tween(200), label = "Fullscreen status bg")
    val (interaction, pressScale) = rememberLiquidPress()
    Surface(
        onClick = click,
        interactionSource = interaction,
        shape = CircleShape,
        color = bg.copy(alpha = 0.88f),
        shadowElevation = 3.dp,
        modifier = Modifier
            .size(34.dp)
            .graphicsLayer {
                scaleX = pressScale.value
                scaleY = pressScale.value
            }
            .semantics { contentDescription = presentation.label },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(dot),
            )
        }
    }
}

@Composable
internal fun LinkPill(link: Link, connection: Connection, modifier: Modifier = Modifier, click: () -> Unit) {
    val audio by connection.audio.collectAsStateWithLifecycle()
    val lime = Tint.Lime.palette()
    val amber = Tint.Amber.palette()
    val violet = Tint.Violet.palette()
    val red = Tint.Red.palette()
    val presentation = when (link.status) {
        LinkStatus.Offline -> LinkPresentation(
            red.accent,
            MaterialTheme.colorScheme.surfaceContainerHigh,
            MaterialTheme.colorScheme.onSurfaceVariant,
            "Offline",
        )
        LinkStatus.Connecting -> LinkPresentation(violet.accent, violet.container, violet.onContainer, "Linking")
        LinkStatus.Waiting -> LinkPresentation(amber.accent, amber.container, amber.onContainer, "Approve")
        LinkStatus.Online -> if (audio.paused) {
            LinkPresentation(amber.accent, amber.container, amber.onContainer, "Paused")
        } else {
            LinkPresentation(lime.accent, lime.container, lime.onContainer, "Online")
        }
    }
    val dot by animateColorAsState(presentation.dot, tween(200), label = "Connection dot")
    val bg by animateColorAsState(presentation.container, tween(200), label = "Connection bg")
    val waiting = link.status == LinkStatus.Connecting || link.status == LinkStatus.Waiting
    val motion = rememberMotionEnabled()
    val pulse = if (waiting && motion) {
        rememberInfiniteTransition(label = "Connecting").animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
            label = "Connection pulse",
        )
    } else remember { mutableFloatStateOf(1f) }
    val (interaction, pressScale) = rememberLiquidPress()

    Surface(
        onClick = click,
        interactionSource = interaction,
        shape = CircleShape,
        color = bg,
        contentColor = presentation.content,
        modifier = modifier
            .height(36.dp)
            .graphicsLayer {
                scaleX = pressScale.value
                scaleY = pressScale.value
            },
    ) {
        Row(
            modifier = Modifier
                .padding(horizontal = 12.dp)
                .semantics { contentDescription = presentation.label },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .graphicsLayer { alpha = pulse.value }
                    .clip(CircleShape)
                    .background(dot),
            )
            Text(
                text = presentation.label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

