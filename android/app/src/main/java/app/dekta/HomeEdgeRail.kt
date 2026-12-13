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
import androidx.compose.material.icons.outlined.FullscreenExit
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
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.view.ViewCompat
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
    onToggleFullscreen: () -> Unit,
    pages: List<Page>,
    currentPage: Int,
    onSelectPage: (Int) -> Unit,
    link: Link,
    connection: Connection,
    onOpenPairing: () -> Unit,
    motion: Boolean,
) {
    val cutout = WindowInsets.displayCutout.only(WindowInsetsSides.Start)
    val layoutDirection = LocalLayoutDirection.current
    val cutoutWidth = cutout.asPaddingValues().calculateStartPadding(layoutDirection)
    val view = LocalView.current
    val density = LocalDensity.current
    var railBounds by remember { mutableStateOf<Rect?>(null) }
    val cutoutRects = ViewCompat.getRootWindowInsets(view)?.displayCutout?.boundingRects.orEmpty()
    val needsInset = cutoutWidth > 0.dp && (railBounds?.let { rail ->
        with(density) {
            val touchWidth = Spacing.minTouchTarget.toPx()
            val controlLeft = if (layoutDirection == LayoutDirection.Ltr) rail.left else rail.right - touchWidth
            val controlRight = controlLeft + touchWidth
            val topControlsEnd = rail.top + (12.dp + Spacing.minTouchTarget).toPx()
            val bottomControlsStart = rail.bottom - (12.dp + Spacing.minTouchTarget * 2 + 4.dp).toPx()
            cutoutRects.isEmpty() || cutoutRects.any { rect ->
                rect.left < controlRight && rect.right > controlLeft &&
                    (rect.top < topControlsEnd && rect.bottom > rail.top ||
                        rect.bottom > bottomControlsStart && rect.top < rail.bottom)
            }
        }
    } ?: true)
    Box(
        modifier = Modifier
            .onGloballyPositioned { railBounds = it.boundsInWindow() }
            .then(if (needsInset) Modifier.windowInsetsPadding(cutout) else Modifier)
            .width(if (needsInset) Spacing.minTouchTarget else maxOf(Spacing.minTouchTarget, cutoutWidth))
            .fillMaxHeight()
    ) {
        Column(
            modifier = Modifier
                .width(Spacing.minTouchTarget)
                .fillMaxHeight()
                .padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            IconAction(
                icon = Icons.Outlined.FullscreenExit,
                contentDescription = "Exit full screen",
                onClick = onToggleFullscreen,
            )
            Spacer(Modifier.weight(1f))
            DeckPagerControl(pages, currentPage, onSelectPage, motion, vertical = true)
            LinkStatusBadge(link = link, connection = connection, click = onOpenPairing)
        }
    }
}

@Composable
internal fun DeckPagerControl(
    pages: List<Page>,
    currentPage: Int,
    onSelectPage: (Int) -> Unit,
    motion: Boolean,
    vertical: Boolean = false,
) {
    if (pages.size <= 1) return
    val current = currentPage.coerceIn(pages.indices)
    val first = (current - 1).coerceIn(0, (pages.size - 3).coerceAtLeast(0))
    val visible = pages.subList(first, (first + 3).coerceAtMost(pages.size))
    val (interaction, scale) = rememberLiquidPress()
    Box(
        modifier = Modifier
            .sizeIn(minWidth = Spacing.minTouchTarget, minHeight = Spacing.minTouchTarget)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = { onSelectPage((current + 1) % pages.size) },
            )
            .semantics {
                contentDescription = "Next page"
                stateDescription = "${pages[current].name}, page ${current + 1} of ${pages.size}"
            },
        contentAlignment = Alignment.Center,
    ) {
        val pill = Modifier
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .background(MaterialTheme.colorScheme.surfaceContainer, CircleShape)
        val dots: @Composable () -> Unit = {
            visible.forEachIndexed { index, page ->
                key(page.id) {
                    val selected = first + index == current
                    val length by animateDpAsState(
                        if (selected) 16.dp else 6.dp,
                        if (motion) spring(dampingRatio = 0.68f, stiffness = 460f) else snap(),
                        label = "Page dot length",
                    )
                    val color by animateColorAsState(
                        if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
                        if (motion) tween(150) else snap(),
                        label = "Page dot color",
                    )
                    Box(
                        Modifier
                            .size(if (vertical) 6.dp else length, if (vertical) length else 6.dp)
                            .background(color, CircleShape),
                    )
                }
            }
        }
        if (vertical) {
            Column(
                pill.padding(horizontal = 6.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                content = { dots() },
            )
        } else {
            Row(
                pill.padding(horizontal = 7.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                content = { dots() },
            )
        }
    }
}

@Composable
private fun LinkStatusBadge(link: Link, connection: Connection, click: () -> Unit) {
    val tokens = LocalDektaColors.current
    val audio by connection.audio.collectAsStateWithLifecycle()
    val (dotColor, label) = when (link.status) {
        LinkStatus.Offline -> tokens.danger to "Offline"
        LinkStatus.Connecting -> tokens.warning to "Linking"
        LinkStatus.Waiting -> tokens.warning to "Approve"
        LinkStatus.Online -> if (audio.paused) tokens.warning to "Paused" else tokens.accent to "Online"
    }
    Box(
        modifier = Modifier
            .size(Spacing.minTouchTarget)
            .clip(RoundedCornerShape(DektaRadii.control))
            .clickable(onClick = click)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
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

