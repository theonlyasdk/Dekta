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

internal data class GridMetrics(
    val pageId: String,
    val rootOrigin: Offset,
    val columnStep: Float,
    val rowStep: Float,
    val layout: List<GridItem>,
)

internal data class ActiveDrag(
    val tile: Tile,
    val originPageId: String,
    val startOverlayTopLeft: Offset,
    val movement: Offset,
    val pointerRoot: Offset,
    val width: Dp,
    val height: Dp,
)

internal data class GridItem(val tile: Tile, val x: Int, val y: Int, val w: Int, val h: Int)

private fun positionTiles(tiles: List<Tile>, columns: Int): List<GridItem> {
    val used = HashSet<Int>()
    var cursor = 0
    return tiles.map { tile ->
        val width = tile.cols.coerceIn(1, columns)
        val height = tile.rows.coerceIn(1, 3)
        while (cursor % columns + width > columns ||
            (0 until height).any { row -> (0 until width).any { col -> cursor + row * columns + col in used } }) cursor++
        val item = GridItem(tile, cursor % columns, cursor / columns, width, height)
        repeat(height) { row -> repeat(width) { col -> used.add(cursor + row * columns + col) } }
        cursor += width
        item
    }
}

@Composable
internal fun DeckGrid(
    modifier: Modifier,
    page: Page,
    folders: Boolean,
    editing: Boolean,
    fullscreen: Boolean,
    lockLayout: Boolean,
    longPressToEdit: Boolean,
    selectedTileId: String?,
    activeDragTileId: String?,
    gridDensity: GridDensity,
    tileCornerRadiusDp: Int,
    tileGapDp: Int,
    showLabels: Boolean,
    pageNames: Map<String, String>,
    connection: Connection,
    toggles: Map<String, Boolean>,
    feedback: () -> Unit,
    overlayOriginProvider: () -> Offset,
    activePageIdProvider: () -> String,
    metricsForPage: (String) -> GridMetrics?,
    onReportMetrics: (GridMetrics) -> Unit,
    currentDragProvider: () -> ActiveDrag?,
    onSelectTile: (String?) -> Unit,
    onEnterEditAndStartDrag: (ActiveDrag) -> Unit,
    onUpdateDrag: (Offset, Offset) -> Unit,
    onFinishDrag: (String?, String, Offset?) -> Unit,
    dropOriginForTile: (String) -> Offset?,
    onConsumeDropOrigin: (String) -> Unit,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onClick: (Tile) -> Unit,
    onInspectTile: (Tile) -> Unit,
    onReorder: (String, String) -> Unit,
    onCrossPageDrop: (String, String, String, String?) -> Unit,
    onResize: (String, Int, Int) -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val screenPad = (minOf(maxWidth, maxHeight) * 0.022f).coerceIn(6.dp, 14.dp)
        val startPad = 4.dp
        val endPad = screenPad
        val gridWidth = (maxWidth - startPad - endPad).coerceAtLeast(160.dp)
        val columns = (gridWidth.value / gridDensity.targetDp).toInt().coerceIn(2, 8)
        val gap = tileGapDp.coerceIn(4, 24).dp
        val cellWidth = (gridWidth - gap * (columns - 1)) / columns
        val emptyTiles = page.tiles.isEmpty()
        val itemList = remember(page.tiles, folders, editing) {
            buildList {
                if (folders) add(Tile(BACK_TILE, "Back", icon = TileIcon(Glyph.Back), tint = Tint.Violet))
                addAll(page.tiles)
                if ((editing || emptyTiles) && page.tiles.size < 96) add(Tile(ADD_TILE, "Add tile", icon = TileIcon(Glyph.Plus)))
            }
        }
        val layout = remember(itemList, columns) { positionTiles(itemList, columns) }
        val rows = layout.maxOfOrNull { it.y + it.h } ?: 1
        val headerClearance = 56.dp + screenPad
        val motion = rememberMotionEnabled()
        val topReserve by animateDpAsState(
            targetValue = if (fullscreen) screenPad else headerClearance,
            animationSpec = if (motion) spring(dampingRatio = 0.84f, stiffness = 460f) else snap(),
            label = "Grid top clearance",
        )
        // Compute tile height proportional to viewport height (below floating top pills) with no wasted bottom space
        val cellHeight = ((maxHeight - topReserve - screenPad - gap) / 2f).coerceIn(72.dp, 260.dp)
        val contentHeight = cellHeight * rows + gap * (rows - 1)
        val vertical = rememberScrollState()
        val density = LocalDensity.current
        var gridCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
        val latestLayout by rememberUpdatedState(layout)
        val latestEditing by rememberUpdatedState(editing)
        val latestLockLayout by rememberUpdatedState(lockLayout)
        val latestLongPressToEdit by rememberUpdatedState(longPressToEdit)
        val latestSelectedTileId by rememberUpdatedState(selectedTileId)
        val latestReorder by rememberUpdatedState(onReorder)
        val latestCrossPageDrop by rememberUpdatedState(onCrossPageDrop)
        val latestResize by rememberUpdatedState(onResize)
        val latestFeedback by rememberUpdatedState(feedback)
        val latestSelectTile by rememberUpdatedState(onSelectTile)
        val latestInspectTile by rememberUpdatedState(onInspectTile)
        val rowStep = with(density) { (cellHeight + gap).toPx() }
        val columnStep = with(density) { (cellWidth + gap).toPx() }
        val emptyHome = emptyTiles && !folders

        LaunchedEffect(layout, columnStep, rowStep, page.id) {
            gridCoords?.let {
                onReportMetrics(
                    GridMetrics(
                        pageId = page.id,
                        rootOrigin = it.localToRoot(Offset.Zero),
                        columnStep = columnStep,
                        rowStep = rowStep,
                        layout = layout,
                    ),
                )
            }
        }

        // Only make the grid scrollable when its content is taller than the viewport,
        // so a vertical flick reaches the page pager instead of the grid.
        val scrollable = contentHeight + topReserve + screenPad > maxHeight
        Box(
            Modifier
                .fillMaxSize()
                .then(if (scrollable) Modifier.verticalScroll(vertical) else Modifier)
                .padding(
                    start = startPad,
                    end = endPad,
                    top = if (emptyHome) (if (fullscreen) screenPad else 48.dp) else topReserve,
                    bottom = screenPad,
                )
                .pointerInput(editing, selectedTileId) {
                    if (editing && selectedTileId != null) {
                        detectTapGestures { latestSelectTile(null) }
                    }
                },
            contentAlignment = if (emptyHome) Alignment.Center else Alignment.TopStart,
        ) {
            Box(
                Modifier
                    .width(if (emptyHome) cellWidth else gridWidth)
                    .height(if (emptyHome) cellHeight else contentHeight)
                    .onGloballyPositioned { coords ->
                        gridCoords = coords
                        onReportMetrics(
                            GridMetrics(
                                pageId = page.id,
                                rootOrigin = coords.localToRoot(Offset.Zero),
                                columnStep = columnStep,
                                rowStep = rowStep,
                                layout = layout,
                            ),
                        )
                    },
            ) {
                layout.forEach { entry ->
                    val tile = entry.tile
                    key(tile.id) {
                        val isRealTile = tile.id != ADD_TILE && tile.id != BACK_TILE
                        val origin = Offset(entry.x * columnStep, entry.y * rowStep)
                        val travel = remember { Animatable(origin, Offset.VectorConverter) }
                        val reorderSpec = if (motion) {
                            spring<Offset>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 520f)
                        } else {
                            snap()
                        }
                        val isHeldByDrag = activeDragTileId == tile.id
                        LaunchedEffect(origin, isHeldByDrag, motion) {
                            if (!isHeldByDrag) {
                                val dropOffset = dropOriginForTile(tile.id)
                                if (dropOffset != null) {
                                    onConsumeDropOrigin(tile.id)
                                    travel.snapTo(dropOffset)
                                }
                                if (travel.value != origin) {
                                    travel.animateTo(origin, reorderSpec)
                                }
                            }
                        }
                        val tileWidthDp = span(cellWidth, gap, entry.w)
                        val tileHeightDp = span(cellHeight, gap, entry.h) - 2.dp
                        var tileCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
                        val position = Modifier
                            .graphicsLayer {
                                translationX = travel.value.x
                                translationY = travel.value.y
                            }
                            .size(tileWidthDp, tileHeightDp)
                            .alpha(if (isHeldByDrag) 0f else 1f)

                        val gesture = if (isRealTile) {
                            Modifier
                                .onGloballyPositioned { tileCoords = it }
                                .pointerInput(tile.id, page.id, tileWidthDp, tileHeightDp) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(requireUnconsumed = false)
                                        val startedInEdit = latestEditing
                                        if (latestLockLayout) return@awaitEachGesture

                                        val startRoot = tileCoords?.localToRoot(down.position) ?: return@awaitEachGesture
                                        var dragMoved = false

                                        if (!startedInEdit) {
                                            val cancelledEarly = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                                var ev: PointerInputChange
                                                do {
                                                    ev = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                                                    if (!ev.pressed) return@withTimeoutOrNull true
                                                    if ((ev.position - down.position).getDistance() >= viewConfiguration.touchSlop) {
                                                        return@withTimeoutOrNull true
                                                    }
                                                } while (ev.pressed)
                                                true
                                            }
                                            if (cancelledEarly != null) return@awaitEachGesture
                                            if (!latestLongPressToEdit) {
                                                latestFeedback()
                                                latestInspectTile(tile)
                                                return@awaitEachGesture
                                            }
                                        } else {
                                            var lifted = false
                                            withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                                var ev: PointerInputChange
                                                do {
                                                    ev = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: run {
                                                        lifted = true
                                                        return@withTimeoutOrNull
                                                    }
                                                    if (!ev.pressed) {
                                                        lifted = true
                                                        return@withTimeoutOrNull
                                                    }
                                                    if ((ev.position - down.position).getDistance() >= viewConfiguration.touchSlop) {
                                                        dragMoved = true
                                                        return@withTimeoutOrNull
                                                    }
                                                } while (ev.pressed)
                                            }
                                            if (lifted) {
                                                // A tap in edit mode opens the tile dialog; holding drags instead.
                                                onClick(tile)
                                                return@awaitEachGesture
                                            }
                                        }

                                        val tileRootTopLeft = tileCoords?.localToRoot(Offset.Zero) ?: Offset.Zero
                                        val startOverlayTopLeft = tileRootTopLeft - overlayOriginProvider()
                                        val initialPtrRoot = tileCoords?.localToRoot(
                                            currentEvent.changes.firstOrNull { it.id == down.id }?.position ?: down.position,
                                        ) ?: startRoot
                                        val initialDisplacement = initialPtrRoot - startRoot
                                        if (initialDisplacement.getDistance() >= viewConfiguration.touchSlop) {
                                            dragMoved = true
                                        }

                                        onEnterEditAndStartDrag(
                                            ActiveDrag(
                                                tile = tile,
                                                originPageId = page.id,
                                                startOverlayTopLeft = startOverlayTopLeft,
                                                movement = initialDisplacement,
                                                pointerRoot = initialPtrRoot,
                                                width = tileWidthDp,
                                                height = tileHeightDp,
                                            ),
                                        )
                                        latestFeedback()
                                        android.util.Log.d("DektaHaptic", "drag-start ${tile.id}")

                                        var lastSwapId: String? = null
                                        var lastSwapPoint = Offset.Zero

                                        try {
                                            while (true) {
                                                val event = awaitPointerEvent()
                                                val step = event.changes.firstOrNull { it.id == down.id } ?: break
                                                if (!step.pressed) {
                                                    step.consume()
                                                    break
                                                }
                                                step.consume()
                                                val ptrRoot = tileCoords?.localToRoot(step.position) ?: continue
                                                val disp = ptrRoot - startRoot
                                                if (!dragMoved && disp.getDistance() >= viewConfiguration.touchSlop) {
                                                    dragMoved = true
                                                }
                                                onUpdateDrag(disp, ptrRoot)

                                                val activePageId = activePageIdProvider()
                                                val metrics = metricsForPage(activePageId)
                                                if (metrics != null && activePageId == page.id) {
                                                    val ptrInGrid = ptrRoot - metrics.rootOrigin
                                                    val target = metrics.layout
                                                        .filterNot { it.tile.id == BACK_TILE || it.tile.id == ADD_TILE || it.tile.id == tile.id }
                                                        .firstOrNull { candidate ->
                                                            val left = candidate.x * metrics.columnStep
                                                            val top = candidate.y * metrics.rowStep
                                                            val right = (candidate.x + candidate.w) * metrics.columnStep
                                                            val bottom = (candidate.y + candidate.h) * metrics.rowStep
                                                            ptrInGrid.x in left..right && ptrInGrid.y in top..bottom
                                                        }
                                                    if (
                                                        target != null &&
                                                        (target.tile.id != lastSwapId ||
                                                            (ptrInGrid - lastSwapPoint).getDistance() > minOf(metrics.columnStep, metrics.rowStep) * 0.45f)
                                                    ) {
                                                        lastSwapId = target.tile.id
                                                        lastSwapPoint = ptrInGrid
                                                        latestFeedback()
                                                        android.util.Log.d("DektaHaptic", "swap ${tile.id} -> ${target.tile.id}")
                                                        latestReorder(tile.id, target.tile.id)
                                                    }
                                                }
                                            }
                                        } finally {
                                            val dropPageId = activePageIdProvider()
                                            val finalDrag = currentDragProvider()
                                            var nextSelected: String? = null
                                            if (!dragMoved && dropPageId == page.id) {
                                                nextSelected = if (!startedInEdit) {
                                                    tile.id
                                                } else if (latestSelectedTileId == tile.id) {
                                                    null
                                                } else {
                                                    tile.id
                                                }
                                            } else if (finalDrag != null && dropPageId != page.id) {
                                                val metrics = metricsForPage(dropPageId)
                                                val target = if (metrics != null) {
                                                    val ptrInGrid = finalDrag.pointerRoot - metrics.rootOrigin
                                                    metrics.layout
                                                        .filterNot { it.tile.id == BACK_TILE || it.tile.id == ADD_TILE || it.tile.id == tile.id }
                                                        .firstOrNull { candidate ->
                                                            val left = candidate.x * metrics.columnStep
                                                            val top = candidate.y * metrics.rowStep
                                                            val right = (candidate.x + candidate.w) * metrics.columnStep
                                                            val bottom = (candidate.y + candidate.h) * metrics.rowStep
                                                            ptrInGrid.x in left..right && ptrInGrid.y in top..bottom
                                                        }
                                                } else null
                                                latestFeedback()
                                                latestCrossPageDrop(page.id, dropPageId, tile.id, target?.tile?.id)
                                            }
                                            // Haptic on release for both same-page and cross-page drops.
                                            val dropInGrid = if (finalDrag != null) {
                                                val targetMetrics = metricsForPage(dropPageId)
                                                if (targetMetrics != null) {
                                                    val dropRootTopLeft = overlayOriginProvider() + finalDrag.startOverlayTopLeft + finalDrag.movement
                                                    dropRootTopLeft - targetMetrics.rootOrigin
                                                } else null
                                            } else null
                                            latestFeedback()
                                            android.util.Log.d("DektaHaptic", "drop ${tile.id} page=$dropPageId selected=$nextSelected")
                                            onFinishDrag(nextSelected, tile.id, dropInGrid)
                                        }
                                    }
                                }
                        } else {
                            Modifier
                        }
                        DeckTile(
                            tile = tile,
                            connection = connection,
                            localToggle = toggles[tile.id] == true,
                            modifier = position
                                .then(gesture)
                                .then(if (tile.id == ADD_TILE) Modifier.semantics { contentDescription = "Add tile" } else Modifier),
                            editing = editing,
                            dragging = false,
                            showLabels = showLabels,
                            cornerRadiusDp = tileCornerRadiusDp,
                            pageNames = pageNames,
                            click = {
                                when (tile.id) {
                                    BACK_TILE -> onBack()
                                    ADD_TILE -> onAdd()
                                    // Edit-mode taps arrive through the drag gesture, so a hold never opens the dialog.
                                    else -> if (!editing) onClick(tile)
                                }
                            },
                            longClick = if (!editing && !longPressToEdit && isRealTile) {
                                {
                                    feedback()
                                    onInspectTile(tile)
                                }
                            } else null,
                            onInspect = if (!editing && tile.kind == TileKind.NowPlaying) {
                                {
                                    feedback()
                                    onInspectTile(tile)
                                }
                            } else null,
                            feedback = feedback,
                        )
                    }
                }

                val selectedEntry = if (editing && selectedTileId != null && activeDragTileId == null) {
                    layout.firstOrNull {
                        it.tile.id == selectedTileId && it.tile.id != ADD_TILE && it.tile.id != BACK_TILE
                    }
                } else null
                if (selectedEntry != null) {
                    WidgetResizeFrame(
                        entry = selectedEntry,
                        cellWidth = cellWidth,
                        cellHeight = cellHeight,
                        gap = gap,
                        columnStep = columnStep,
                        rowStep = rowStep,
                        maxCols = columns.coerceAtMost(4),
                        cornerRadiusDp = tileCornerRadiusDp,
                        onResize = { cols, rowsCount -> latestResize(selectedEntry.tile.id, cols, rowsCount) },
                        feedback = { latestFeedback() },
                    )
                }
            }
        }
    }
}

private enum class ResizeEdge { Left, Right, Top, Bottom }

@Composable
private fun WidgetResizeFrame(
    entry: GridItem,
    cellWidth: Dp,
    cellHeight: Dp,
    gap: Dp,
    columnStep: Float,
    rowStep: Float,
    maxCols: Int,
    cornerRadiusDp: Int,
    onResize: (Int, Int) -> Unit,
    feedback: () -> Unit,
) {
    val density = LocalDensity.current
    val motion = rememberMotionEnabled()
    val frameX by animateDpAsState(with(density) { (entry.x * columnStep).toDp() }, if (motion) spring(dampingRatio = 0.72f, stiffness = 560f) else tween(0), label = "Resize x")
    val frameY by animateDpAsState(with(density) { (entry.y * rowStep).toDp() }, if (motion) spring(dampingRatio = 0.72f, stiffness = 560f) else tween(0), label = "Resize y")
    val frameW by animateDpAsState(span(cellWidth, gap, entry.w), if (motion) spring(dampingRatio = 0.72f, stiffness = 560f) else tween(0), label = "Resize w")
    val frameH by animateDpAsState(span(cellHeight, gap, entry.h) - 2.dp, if (motion) spring(dampingRatio = 0.72f, stiffness = 560f) else tween(0), label = "Resize h")

    val latestEntry by rememberUpdatedState(entry)
    val latestResize by rememberUpdatedState(onResize)
    val latestFeedback by rememberUpdatedState(feedback)
    val latestMaxCols by rememberUpdatedState(maxCols)

    val handleReach = 14.dp
    Box(
        modifier = Modifier
            .zIndex(5f)
            .offset {
                IntOffset(
                    x = (frameX - handleReach).roundToPx(),
                    y = (frameY - handleReach).roundToPx(),
                )
            }
            .size(frameW + handleReach * 2, frameH + handleReach * 2),
    ) {
        Box(
            modifier = Modifier
                .padding(handleReach - 2.dp)
                .fillMaxSize()
                .border(2.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape((cornerRadiusDp.coerceIn(6, 36) + 2).dp)),
        )

        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            shadowElevation = 4.dp,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = handleReach + 10.dp, top = handleReach + 8.dp),
        ) {
            Text(
                text = "${entry.w} × ${entry.h}",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }

        ResizeHandle(
            edge = ResizeEdge.Left,
            description = "Resize left",
            modifier = Modifier.align(Alignment.CenterStart),
            tileId = entry.tile.id,
            columnStep = columnStep,
            rowStep = rowStep,
            latestEntry = { latestEntry },
            maxCols = { latestMaxCols },
            onResize = { c, r -> latestResize(c, r) },
            feedback = { latestFeedback() },
        )
        ResizeHandle(
            edge = ResizeEdge.Right,
            description = "Resize right",
            modifier = Modifier.align(Alignment.CenterEnd),
            tileId = entry.tile.id,
            columnStep = columnStep,
            rowStep = rowStep,
            latestEntry = { latestEntry },
            maxCols = { latestMaxCols },
            onResize = { c, r -> latestResize(c, r) },
            feedback = { latestFeedback() },
        )
        ResizeHandle(
            edge = ResizeEdge.Top,
            description = "Resize top",
            modifier = Modifier.align(Alignment.TopCenter),
            tileId = entry.tile.id,
            columnStep = columnStep,
            rowStep = rowStep,
            latestEntry = { latestEntry },
            maxCols = { latestMaxCols },
            onResize = { c, r -> latestResize(c, r) },
            feedback = { latestFeedback() },
        )
        ResizeHandle(
            edge = ResizeEdge.Bottom,
            description = "Resize bottom",
            modifier = Modifier.align(Alignment.BottomCenter),
            tileId = entry.tile.id,
            columnStep = columnStep,
            rowStep = rowStep,
            latestEntry = { latestEntry },
            maxCols = { latestMaxCols },
            onResize = { c, r -> latestResize(c, r) },
            feedback = { latestFeedback() },
        )
    }
}

@Composable
private fun ResizeHandle(
    edge: ResizeEdge,
    modifier: Modifier,
    tileId: String,
    columnStep: Float,
    rowStep: Float,
    latestEntry: () -> GridItem,
    maxCols: () -> Int,
    onResize: (Int, Int) -> Unit,
    feedback: () -> Unit,
    description: String,
) {
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Box(
        modifier = modifier
            .size(30.dp)
            .semantics { contentDescription = description }
            .onGloballyPositioned { coords = it }
            .pointerInput(tileId, edge, columnStep, rowStep) {
                var startRoot = Offset.Zero
                var startCols = 1
                var startRows = 1
                var lastCols = 1
                var lastRows = 1
                detectDragGestures(
                    onDragStart = { offset ->
                        val current = latestEntry()
                        startRoot = coords?.localToRoot(offset) ?: offset
                        startCols = current.w
                        startRows = current.h
                        lastCols = current.w
                        lastRows = current.h
                        feedback()
                    },
                ) { change, _ ->
                    change.consume()
                    val currentRoot = coords?.localToRoot(change.position) ?: return@detectDragGestures
                    val delta = currentRoot - startRoot
                    val current = latestEntry()
                    when (edge) {
                        ResizeEdge.Right -> {
                            // A tile starting mid-row can only grow into the columns left on its right.
                            val room = (maxCols() - current.x).coerceAtLeast(1)
                            val next = (startCols + (delta.x / columnStep).roundToInt()).coerceIn(1, room)
                            if (next != lastCols) {
                                lastCols = next
                                feedback()
                                onResize(next, current.h)
                            }
                        }
                        ResizeEdge.Left -> {
                            val next = (startCols + (-delta.x / columnStep).roundToInt()).coerceIn(1, maxCols())
                            if (next != lastCols) {
                                lastCols = next
                                feedback()
                                onResize(next, current.h)
                            }
                        }
                        ResizeEdge.Bottom -> {
                            val next = (startRows + (delta.y / rowStep).roundToInt()).coerceIn(1, 3)
                            if (next != lastRows) {
                                lastRows = next
                                feedback()
                                onResize(current.w, next)
                            }
                        }
                        ResizeEdge.Top -> {
                            val next = (startRows + (-delta.y / rowStep).roundToInt()).coerceIn(1, 3)
                            if (next != lastRows) {
                                lastRows = next
                                feedback()
                                onResize(current.w, next)
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(16.dp)
                .shadow(4.dp, CircleShape)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
                .border(2.5.dp, MaterialTheme.colorScheme.surface, CircleShape),
        )
    }
}

private fun span(unit: Dp, gap: Dp, count: Int) = unit * count + gap * (count - 1)
