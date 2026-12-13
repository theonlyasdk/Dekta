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
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue
import kotlin.math.roundToInt

private data class EditTile(val pageId: String, val initial: Tile?, val isNew: Boolean = initial == null)

@Composable
fun DeckHome(
    model: DeckViewModel,
    local: LocalDeck,
    requestNetwork: () -> Unit,
    awake: (Boolean, Boolean) -> Unit,
    openSettings: () -> Unit,
    pairingRequest: Int,
) {
    val connection = model.connection
    val link by connection.link.collectAsStateWithLifecycle()
    val foreground by connection.foreground.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    val view = LocalView.current
    val sound = local.preferences.sound
    val touch = local.preferences.haptics
    val strength = local.preferences.hapticStrength
    val feedback = remember(touch, strength, sound, view, haptics) {
        {
            if (touch) {
                val type = if (strength == HapticStrength.Light) {
                    HapticFeedbackType.TextHandleMove
                } else {
                    HapticFeedbackType.VirtualKey
                }
                haptics.performHapticFeedback(type)
            }
            if (sound) view.playSoundEffect(SoundEffectConstants.CLICK)
        }
    }
    SideEffect { awake(link.status == LinkStatus.Online && local.preferences.keepAwake, local.preferences.dimIdle) }

    var heldProfile by rememberSaveable { mutableStateOf<String?>(null) }
    var manualForApp by rememberSaveable { mutableStateOf<String?>(null) }
    var profiles by rememberSaveable { mutableStateOf(false) }
    var profileMenu by remember { mutableStateOf(false) }
    var pairing by rememberSaveable { mutableStateOf(false) }
    var mixer by rememberSaveable { mutableStateOf(false) }
    var scan by rememberSaveable { mutableStateOf(false) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var handledPairingRequest by rememberSaveable { mutableIntStateOf(0) }
    var selectedTileId by rememberSaveable { mutableStateOf<String?>(null) }
    var tilePresetsPageId by remember { mutableStateOf<String?>(null) }
    var tileEditor by remember { mutableStateOf<EditTile?>(null) }
    var pageEditor by remember { mutableStateOf<Page?>(null) }
    var pendingPower by remember { mutableStateOf<Triple<Tile, Action, Boolean?>?>(null) }
    val canUndo by model.canUndo.collectAsStateWithLifecycle()
    val canRedo by model.canRedo.collectAsStateWithLifecycle()
    val editing = heldProfile != null
    val motion = rememberMotionEnabled()

    LaunchedEffect(editing) {
        if (!editing) selectedTileId = null
    }

    val matched = if (local.preferences.autoSwitchProfile) {
        local.profiles.firstOrNull { it.app.isNotBlank() && it.app.equals(foreground, true) }
    } else null
    val manual = local.profiles.firstOrNull { it.id == local.manualProfile } ?: local.profiles.first()
    val profile = local.profiles.firstOrNull { it.id == heldProfile }
        ?: matched?.takeUnless { manualForApp == foreground } ?: manual

    LaunchedEffect(foreground) {
        if (manualForApp != foreground) manualForApp = null
    }

    var folders by rememberSaveable(
        profile.id,
        stateSaver = listSaver(save = { it }, restore = { it }),
    ) { mutableStateOf(emptyList<String>()) }
    var anchor by rememberSaveable(profile.id) { mutableStateOf<String?>(null) }
    var navigationRevision by rememberSaveable(profile.id) { mutableIntStateOf(0) }
    // Memoised: pagesAt() rebuilt the whole page/tile tree on every recomposition,
    // including each frame while paging or scrolling.
    val pages = remember(profile, folders) { pagesAt(profile, folders) }
    val pageNames = remember(profile.pages) {
        buildMap {
            fun walk(level: List<Page>) {
                for (p in level) {
                    put(p.id, p.name)
                    for (t in p.tiles) if (t.kind == TileKind.Folder) walk(t.children)
                }
            }
            walk(profile.pages)
        }
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    val notice by model.notice.collectAsStateWithLifecycle()
    val actionError by model.connection.actionError.collectAsStateWithLifecycle()
    val snackbarMessage = notice ?: actionError?.message
    LaunchedEffect(snackbarMessage) {
        if (snackbarMessage != null) {
            snackbarHostState.showSnackbar(snackbarMessage, duration = SnackbarDuration.Short)
            model.clearNotice()
            model.connection.clearError()
        }
    }

    fun enterFolder(tile: Tile) {
        if (tile.children.isEmpty()) return
        folders = folders + tile.id
        anchor = tile.children.first().id
        navigationRevision++
    }

    fun exitFolder() {
        val child = folders.lastOrNull() ?: return
        val parent = folders.dropLast(1)
        anchor = pagesAt(profile, parent).firstOrNull { page -> page.tiles.any { it.id == child } }?.id
        folders = parent
        navigationRevision++
    }

    fun beginScan() {
        pairing = false
        scan = true
    }

    LaunchedEffect(pairingRequest) {
        if (pairingRequest != handledPairingRequest) {
            handledPairingRequest = pairingRequest
            beginScan()
        }
    }

    fun openDetail(pageId: String, tile: Tile) {
        context.startActivity(TileDetailActivity.intent(context, profile.id, folders, pageId, tile.id))
    }

    fun activate(pageId: String, tile: Tile) {
        feedback()
        when (tile.kind) {
            TileKind.Folder -> enterFolder(tile)
            TileKind.Page -> tile.destination?.let { pagePath(profile.pages, it) }?.let {
                folders = it.ancestors
                anchor = it.id
                navigationRevision++
            }
            TileKind.Button, TileKind.Toggle -> {
                val online = connection.link.value.status == LinkStatus.Online
                if (!online) {
                    // A press that cannot reach the PC must say so, not vanish silently.
                    android.util.Log.i("DektaPress", "blocked: " + tile.label + " (link offline)")
                    model.showNotice("PC offline — can’t send " + tile.label)
                    pairing = true
                    return
                }
                if (connection.audio.value.paused) { model.showNotice("Host paused"); return }
                val enabled = local.toggles[tile.id] == true
                val state = connection.audio.value.toggleState(tile.action) ?: enabled
                val chosen = if (tile.kind == TileKind.Toggle && state) tile.offAction ?: tile.action else tile.action
                if (chosen != null) {
                    val customValue = if (tile.kind == TileKind.Toggle && !tile.action.hasToggleFeedback()) !enabled else null
                    if (local.preferences.confirmPower && chosen.containsPower()) {
                        pendingPower = Triple(tile, chosen, customValue)
                    } else {
                        // Every press must be attributable: log it and acknowledge it on screen.
                        android.util.Log.i("DektaPress", "sent: " + tile.label + " (" + tile.kind + ")")
                        model.showNotice("Sent " + tile.label)
                        model.press(tile, chosen, customValue)
                    }
                }
            }
            TileKind.Meter, TileKind.Clock -> openDetail(pageId, tile)
            TileKind.NowPlaying -> {
                if (local.preferences.nowPlayingTapOpensDetail) {
                    openDetail(pageId, tile)
                } else if (connection.link.value.status == LinkStatus.Online) {
                    connection.press(tile.id, Action.Media(MediaOperation.PlayPause))
                } else {
                    pairing = true
                }
            }
            else -> Unit
        }
    }

    BackHandler(enabled = selectedTileId != null || editing || folders.isNotEmpty() || fullscreen) {
        when {
            selectedTileId != null -> selectedTileId = null
            folders.isNotEmpty() -> exitFolder()
            editing -> heldProfile = null
            fullscreen -> fullscreen = false
        }
    }

    Box(Modifier.fillMaxSize()) {
        val tokens = LocalDektaColors.current
        Scaffold(
        containerColor = tokens.background,
        contentWindowInsets = WindowInsets.systemBars.union(
            WindowInsets.displayCutout.only(WindowInsetsSides.Top + WindowInsetsSides.Bottom + WindowInsetsSides.End),
        ),
        snackbarHost = {
            SnackbarHost(snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                )
            }
        },
    ) { innerPadding ->
        key(profile.id, folders.toList(), anchor, navigationRevision) {
            val initialPage = pages.indexOfFirst { it.id == anchor }.coerceAtLeast(0)
            val pager = rememberPagerState(initialPage) { pages.size }
            val page = pages[pager.currentPage.coerceIn(pages.indices)]
            var activeDrag by remember { mutableStateOf<ActiveDrag?>(null) }
            val dropOrigins = remember { mutableStateMapOf<String, Offset>() }
            var overlayCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
            var pagerBoundsRoot by remember { mutableStateOf(Rect.Zero) }
            val gridMetrics = remember { mutableStateMapOf<String, GridMetrics>() }
            val density = LocalDensity.current

            // Auto-flip pages vertically when holding a dragged tile near the top or bottom edge
            val dragEdgeDir = activeDrag?.let { drag ->
                if (pagerBoundsRoot == Rect.Zero || pages.size <= 1) 0
                else {
                    val edgePx = with(density) { 44.dp.toPx() }
                    when {
                        drag.pointerRoot.y < pagerBoundsRoot.top + edgePx -> -1
                        drag.pointerRoot.y > pagerBoundsRoot.bottom - edgePx -> 1
                        else -> 0
                    }
                }
            } ?: 0
            LaunchedEffect(dragEdgeDir, activeDrag?.tile?.id) {
                if (dragEdgeDir == 0) return@LaunchedEffect
                while (activeDrag != null) {
                    delay(480)
                    val target = (pager.currentPage + dragEdgeDir).coerceIn(0, pages.lastIndex)
                    if (target != pager.currentPage && activeDrag != null) {
                        scope.launch {
                            pager.animateScrollToPage(
                                target,
                                animationSpec = if (motion) spring(dampingRatio = 0.78f, stiffness = 400f) else tween(0),
                            )
                        }
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .consumeWindowInsets(innerPadding)
                    .onGloballyPositioned { overlayCoords = it },
            ) {
                val selectPage: (Int) -> Unit = { idx -> scope.launch { pager.animateScrollToPage(idx) } }
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (fullscreen) Modifier
                            else Modifier.windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Start)),
                        ),
                ) {
                    if (fullscreen) {
                        LeftEdgeRail(
                            onToggleFullscreen = { fullscreen = false },
                            pages = pages,
                            currentPage = pager.currentPage,
                            onSelectPage = selectPage,
                            link = link,
                            connection = connection,
                            onOpenPairing = { pairing = true },
                            motion = motion,
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    ) {
                        val editT by rememberParallelFloat(
                            target = if (editing) 1f else 0f,
                            spec = if (motion) spring(dampingRatio = 0.80f, stiffness = 460f) else snap(),
                        )
                        val topBarT by rememberParallelFloat(
                            target = if (fullscreen) 0f else 1f,
                            spec = if (motion) spring(dampingRatio = 0.84f, stiffness = 460f) else snap(),
                        )

                        VerticalPager(
                            state = pager,
                            modifier = Modifier
                                .fillMaxSize()
                                .clipToBounds()
                                .onGloballyPositioned { pagerBoundsRoot = it.boundsInRoot() },
                            pageSpacing = 12.dp,
                            beyondViewportPageCount = if (activeDrag != null) pages.size.coerceAtMost(12) else 1,
                            key = { pages[it].id },
                            flingBehavior = PagerDefaults.flingBehavior(
                                pager,
                                pagerSnapDistance = PagerSnapDistance.atMost(1),
                                snapAnimationSpec = if (motion) spring(stiffness = 230f, dampingRatio = 0.82f) else tween(0),
                                snapPositionalThreshold = 0.16f,
                            ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) { pageIndex ->
                            val item = pages[pageIndex]
                            DeckGrid(
                                modifier = Modifier.graphicsLayer {
                                    val offscreen = pager.getOffsetDistanceInPages(pageIndex).absoluteValue.coerceIn(0f, 1f)
                                    if (motion) {
                                        alpha = 1f - offscreen * 0.30f
                                        val scale = 1f - offscreen * 0.055f
                                        scaleX = scale
                                        scaleY = scale
                                    }
                                },
                                page = item,
                                folders = folders.isNotEmpty(),
                                editing = editing,
                                fullscreen = fullscreen,
                                lockLayout = local.preferences.lockLayout,
                                longPressToEdit = local.preferences.longPressToEdit,
                                selectedTileId = selectedTileId,
                                activeDragTileId = activeDrag?.tile?.id,
                                gridDensity = local.preferences.gridDensity,
                                tileCornerRadiusDp = local.preferences.tileCornerRadiusDp,
                                tileGapDp = local.preferences.tileGapDp,
                                showLabels = local.preferences.showLabels,
                                pageNames = pageNames,
                                connection = connection,
                                toggles = local.toggles,
                                feedback = feedback,
                                overlayOriginProvider = { overlayCoords?.localToRoot(Offset.Zero) ?: Offset.Zero },
                                activePageIdProvider = { pages[pager.currentPage.coerceIn(pages.indices)].id },
                                metricsForPage = { pid -> gridMetrics[pid] },
                                onReportMetrics = { metrics -> gridMetrics[metrics.pageId] = metrics },
                                currentDragProvider = { activeDrag },
                                onSelectTile = { selectedTileId = it },
                                onEnterEditAndStartDrag = { dragState ->
                                    if (!editing) heldProfile = profile.id
                                    selectedTileId = null
                                    activeDrag = dragState
                                },
                                onUpdateDrag = { movement, pointerRoot ->
                                    activeDrag = activeDrag?.copy(movement = movement, pointerRoot = pointerRoot)
                                },
                                onFinishDrag = { nextSelected, tileId, dropInGrid ->
                                    if (dropInGrid != null) dropOrigins[tileId] = dropInGrid
                                    activeDrag = null
                                    selectedTileId = nextSelected
                                },
                                dropOriginForTile = { tid -> dropOrigins[tid] },
                                onConsumeDropOrigin = { tid -> dropOrigins.remove(tid) },
                                onBack = ::exitFolder,
                                onAdd = {
                                    if (item.tiles.isNotEmpty()) heldProfile = profile.id
                                    selectedTileId = null
                                    tilePresetsPageId = item.id
                                },
                                onClick = { tile ->
                                    if (editing) {
                                        selectedTileId = null
                                        tileEditor = EditTile(item.id, tile)
                                    } else {
                                        activate(item.id, tile)
                                    }
                                },
                                onInspectTile = { tile -> openDetail(item.id, tile) },
                                onReorder = { from, to ->
                                    model.tiles(profile.id, folders, item.id) { tiles ->
                                        val source = tiles.indexOfFirst { it.id == from }
                                        val target = tiles.indexOfFirst { it.id == to }
                                        if (source < 0 || target < 0 || source == target) tiles
                                        else tiles.toMutableList().apply { add(target, removeAt(source)) }
                                    }
                                },
                                onCrossPageDrop = { fromPageId, toPageId, tileId, targetTileId ->
                                    model.moveTileBetweenPages(profile.id, folders, fromPageId, toPageId, tileId, targetTileId)
                                },
                                onResize = { id, cols, rows ->
                                    model.tiles(profile.id, folders, item.id) { tiles ->
                                        tiles.map { t ->
                                            if (t.id == id) {
                                                val nextVertical = if (t.kind == TileKind.Fader && rows > cols) true else t.vertical
                                                t.copy(cols = cols, rows = rows, vertical = nextVertical)
                                            } else t
                                        }
                                    }
                                },
                            )
                        }

                        if (topBarT > 0.01f) {
                            LookaheadScope {
                                val syncBounds = remember(motion) {
                                    BoundsTransform { _, _ ->
                                        if (motion) spring(dampingRatio = 0.80f, stiffness = 460f) else snap()
                                    }
                                }
                                val fadeDepth = 28.dp
                                Column(
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .fillMaxWidth()
                                        .zIndex(10f)
                                        .graphicsLayer {
                                            alpha = topBarT.coerceIn(0f, 1f)
                                            translationY = -(1f - topBarT) * size.height
                                        }
                                        .drawWithCache {
                                            val barHeight = (size.height - fadeDepth.toPx()).coerceAtLeast(0f)
                                            val fadeStart = barHeight / 2f
                                            val solidBar = Size(size.width, barHeight)
                                            val tileGap = (local.preferences.tileGapDp.coerceIn(4, 24).dp + 2.dp).toPx()
                                            val fadeInDistance = Spacing.sm.toPx()
                                            val edgeFade = Brush.verticalGradient(
                                                0f to tokens.background,
                                                0.55f to tokens.background.copy(alpha = 0.72f),
                                                1f to tokens.background.copy(alpha = 0f),
                                                startY = fadeStart,
                                                endY = size.height,
                                            )
                                            onDrawBehind {
                                                val current = pager.currentPage.coerceIn(pages.indices)
                                                val top = pagerBoundsRoot.top + fadeStart
                                                val bottom = pagerBoundsRoot.top + barHeight
                                                val metrics = gridMetrics[pages[current].id]
                                                val overlap = metrics?.layout?.maxOfOrNull { item ->
                                                    val tileTop = metrics.rootOrigin.y + item.y * metrics.rowStep
                                                    val tileBottom = tileTop + item.h * metrics.rowStep - tileGap
                                                    minOf(bottom, tileBottom) - maxOf(top, tileTop)
                                                } ?: 0f
                                                val fade = (overlap / fadeInDistance).coerceIn(0f, 1f)
                                                if (fade < 1f) {
                                                    drawRect(tokens.background, size = solidBar, alpha = 1f - fade)
                                                }
                                                if (fade > 0f) drawRect(edgeFade, alpha = fade)
                                            }
                                        },
                                ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 4.dp, end = 10.dp, top = 8.dp, bottom = 4.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                    // Left: Back + Deck dropdown tab + Page tab
                                    val tokens = LocalDektaColors.current
                                    Row(
                                        modifier = Modifier
                                            .height(48.dp)
                                            .widthIn(max = 380.dp)
                                            .animateBounds(this@LookaheadScope, boundsTransform = syncBounds),
                                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (folders.isNotEmpty()) {
                                            IconAction(
                                                icon = Icons.AutoMirrored.Outlined.ArrowBack,
                                                contentDescription = "Back",
                                                onClick = ::exitFolder,
                                            )
                                        }
                                        Box(
                                            modifier = Modifier.animateBounds(this@LookaheadScope, boundsTransform = syncBounds),
                                        ) {
                                            Surface(
                                                onClick = { profileMenu = true },
                                                shape = RoundedCornerShape(DektaRadii.control),
                                                color = tokens.accentContainer,
                                                contentColor = tokens.onSurface,
                                                tonalElevation = 0.dp,
                                                shadowElevation = 0.dp,
                                                modifier = Modifier
                                                    .heightIn(min = 36.dp)
                                                    .widthIn(max = 172.dp),
                                            ) {
                                                Row(
                                                    Modifier.padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                                                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Text(
                                                        text = profile.name,
                                                        style = DektaText.supporting,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Icon(Icons.Outlined.ArrowDropDown, null, Modifier.size(18.dp))
                                                }
                                            }
                                                var pendingPreset by remember { mutableStateOf<DeckPreset?>(null) }
                                                DropdownMenu(
                                                    expanded = profileMenu,
                                                    onDismissRequest = { profileMenu = false },
                                                    shape = RoundedCornerShape(22.dp),
                                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                ) {
                                                    local.profiles.forEach { item ->
                                                        val isCurrent = item.id == profile.id
                                                        DropdownMenuItem(
                                                            text = {
                                                                Column {
                                                                    Text(
                                                                        text = item.name,
                                                                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                                                        color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                                                    )
                                                                    if (item.app.isNotBlank()) {
                                                                        Text(
                                                                            text = item.app,
                                                                            style = MaterialTheme.typography.labelSmall,
                                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                        )
                                                                    }
                                                                }
                                                            },
                                                            leadingIcon = {
                                                                Icon(
                                                                    imageVector = if (isCurrent) Icons.Rounded.CheckCircle else Icons.Rounded.Dashboard,
                                                                    contentDescription = null,
                                                                    tint = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                                    modifier = Modifier.size(18.dp),
                                                                )
                                                            },
                                                            onClick = {
                                                                profileMenu = false
                                                                if (editing) heldProfile = item.id
                                                                manualForApp = foreground
                                                                model.select(item.id)
                                                            },
                                                        )
                                                    }
                                                    HorizontalDivider(
                                                        modifier = Modifier.padding(vertical = 4.dp),
                                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                                                    )
                                                    DropdownMenuItem(
                                                        text = { Text("Save as custom deck") },
                                                        leadingIcon = { Icon(Icons.Rounded.BookmarkAdd, null, Modifier.size(18.dp)) },
                                                        onClick = {
                                                            profileMenu = false
                                                            model.saveCustomDeck(profile.id)
                                                        },
                                                    )
                                                    Text(
                                                        text = "Deck presets",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                                    )
                                                    (local.customDecks + DeckPresets.all()).forEach { preset ->
                                                        DropdownMenuItem(
                                                            text = {
                                                                Column {
                                                                    Text(
                                                                        text = preset.name,
                                                                        color = MaterialTheme.colorScheme.onSurface,
                                                                    )
                                                                    Text(
                                                                        text = preset.detail,
                                                                        style = MaterialTheme.typography.labelSmall,
                                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                    )
                                                                }
                                                            },
                                                            leadingIcon = {
                                                                Icon(
                                                                    imageVector = Icons.Rounded.AutoAwesome,
                                                                    contentDescription = null,
                                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                    modifier = Modifier.size(18.dp),
                                                                )
                                                            },
                                                            onClick = {
                                                                profileMenu = false
                                                                pendingPreset = preset
                                                            },
                                                        )
                                                    }
                                                    HorizontalDivider(
                                                        modifier = Modifier.padding(vertical = 4.dp),
                                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                                                    )
                                                    DropdownMenuItem(
                                                        text = {
                                                            Text(
                                                                text = "Manage profiles",
                                                                color = MaterialTheme.colorScheme.primary,
                                                                fontWeight = FontWeight.SemiBold,
                                                            )
                                                        },
                                                        leadingIcon = {
                                                            Icon(
                                                                imageVector = Icons.Rounded.Tune,
                                                                contentDescription = null,
                                                                tint = MaterialTheme.colorScheme.primary,
                                                                modifier = Modifier.size(18.dp),
                                                            )
                                                        },
                                                        onClick = {
                                                            profileMenu = false
                                                            profiles = true
                                                        },
                                                    )
                                                }
                                                pendingPreset?.let { preset ->
                                                    AlertDialog(
                                                        onDismissRequest = { pendingPreset = null },
                                                        title = { Text("Apply ${preset.name}?") },
                                                        text = { Text("This replaces the pages of your current deck.") },
                                                        confirmButton = {
                                                            TextButton(
                                                                onClick = {
                                                                    folders = emptyList()
                                                                    selectedTileId = null
                                                                    model.applyPreset(preset, profile.id)
                                                                    pendingPreset = null
                                                                },
                                                            ) { Text("Apply") }
                                                        },
                                                        dismissButton = {
                                                            TextButton(onClick = { pendingPreset = null }) { Text("Cancel") }
                                                        },
                                                    )
                                                }
                                            }

                                        // Continuous C1 interruption-safe page title driven directly by pager scroll fraction + parallel edit color
                                        var pageMenu by remember { mutableStateOf(false) }
                                        val pagePillBg = lerp(
                                            Color.Transparent,
                                            tokens.accentContainer,
                                            editT.coerceIn(0f, 1f),
                                        )
                                        val pagePillFg = lerp(
                                            tokens.onSurfaceVariant,
                                            tokens.accent,
                                            editT.coerceIn(0f, 1f),
                                        )
                                        Box(
                                            modifier = Modifier.animateBounds(this@LookaheadScope, boundsTransform = syncBounds),
                                        ) {
                                            Surface(
                                                onClick = {
                                                    if (editing) pageEditor = page
                                                    else if (pages.size > 1) pageMenu = true
                                                },
                                                shape = RoundedCornerShape(DektaRadii.control),
                                                color = pagePillBg,
                                                contentColor = pagePillFg,
                                                tonalElevation = 0.dp,
                                                shadowElevation = 0.dp,
                                                modifier = Modifier.height(36.dp),
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = Spacing.md),
                                                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    val scrollPos = (pager.currentPage + pager.currentPageOffsetFraction)
                                                        .coerceIn(0f, pages.lastIndex.toFloat())
                                                    val firstIdx = kotlin.math.floor(scrollPos).toInt().coerceIn(pages.indices)
                                                    val secondIdx = kotlin.math.ceil(scrollPos).toInt().coerceIn(pages.indices)
                                                    val slotPx = with(density) { 22.dp.toPx() }
                                                    Box(
                                                        modifier = Modifier
                                                            .height(22.dp)
                                                            .widthIn(max = 140.dp)
                                                            .clipToBounds()
                                                            .animateBounds(this@LookaheadScope, boundsTransform = syncBounds),
                                                        contentAlignment = Alignment.CenterStart,
                                                    ) {
                                                        val visibleIndices = if (firstIdx == secondIdx) listOf(firstIdx) else listOf(firstIdx, secondIdx)
                                                        visibleIndices.forEach { idx ->
                                                            val delta = idx - scrollPos
                                                            Text(
                                                                text = pages[idx].name,
                                                                style = DektaText.supporting,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                                modifier = Modifier.graphicsLayer {
                                                                    translationY = delta * slotPx
                                                                    alpha = (1f - kotlin.math.abs(delta) * 1.25f).coerceIn(0f, 1f)
                                                                },
                                                            )
                                                        }
                                                    }
                                                    if (editT > 0.02f) {
                                                        Icon(
                                                            Icons.Outlined.Edit,
                                                            contentDescription = null,
                                                            modifier = Modifier
                                                                .size(14.dp)
                                                                .graphicsLayer { alpha = editT.coerceIn(0f, 1f) },
                                                        )
                                                    }
                                                }
                                            }
                                            DropdownMenu(
                                                expanded = pageMenu,
                                                onDismissRequest = { pageMenu = false },
                                                shape = RoundedCornerShape(DektaRadii.control),
                                                containerColor = tokens.surface,
                                                shadowElevation = 0.dp,
                                            ) {
                                                pages.forEachIndexed { idx, item ->
                                                    val current = idx == pager.currentPage
                                                    DropdownMenuItem(
                                                        text = {
                                                            Row(
                                                                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                            ) {
                                                                Text(
                                                                    text = item.name,
                                                                    style = DektaText.rowTitle,
                                                                    color = if (current) tokens.accent else tokens.onSurface,
                                                                    modifier = Modifier.weight(1f, fill = false),
                                                                )
                                                                Text(
                                                                    text = "${item.tiles.size}",
                                                                    style = DektaText.caption.copy(fontFeatureSettings = "tnum"),
                                                                    color = tokens.onSurfaceVariant,
                                                                )
                                                            }
                                                        },
                                                        leadingIcon = if (current) {
                                                            { Icon(Icons.Outlined.Check, null, tint = tokens.accent, modifier = Modifier.size(18.dp)) }
                                                        } else null,
                                                        onClick = {
                                                            pageMenu = false
                                                            scope.launch { pager.animateScrollToPage(idx) }
                                                        },
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // Right: Undo + Redo + Add Page + Edit + Mixer + Fullscreen + Settings + StatusIndicator
                                    Row(
                                        modifier = Modifier.height(48.dp),
                                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        AnimatedVisibility(
                                            visible = editing && canUndo,
                                            enter = fadeIn(tween(120)),
                                            exit = fadeOut(tween(100)),
                                        ) {
                                            IconAction(
                                                icon = Icons.AutoMirrored.Outlined.Undo,
                                                contentDescription = "Undo",
                                                onClick = {
                                                    selectedTileId = null
                                                    model.undo()
                                                },
                                            )
                                        }
                                        AnimatedVisibility(
                                            visible = editing && canRedo,
                                            enter = fadeIn(tween(120)),
                                            exit = fadeOut(tween(100)),
                                        ) {
                                            IconAction(
                                                icon = Icons.AutoMirrored.Outlined.Redo,
                                                contentDescription = "Redo",
                                                onClick = {
                                                    selectedTileId = null
                                                    model.redo()
                                                },
                                            )
                                        }
                                        AnimatedVisibility(
                                            visible = editing && pages.size < 32,
                                            enter = expandHorizontally(
                                                animationSpec = tween(180),
                                                expandFrom = Alignment.CenterHorizontally,
                                            ) + fadeIn(tween(120)),
                                            exit = shrinkHorizontally(
                                                animationSpec = tween(150),
                                                shrinkTowards = Alignment.CenterHorizontally,
                                            ) + fadeOut(tween(100)),
                                        ) {
                                            IconAction(
                                                icon = Icons.AutoMirrored.Outlined.NoteAdd,
                                                contentDescription = "Add page",
                                                onClick = {
                                                    val taken = pages.map { it.name.trim().lowercase() }.toSet()
                                                    var next = pages.size + 1
                                                    while ("page $next" in taken) next++
                                                    val added = Page(name = "Page $next")
                                                    model.pages(profile.id, folders) { it + added }
                                                    anchor = added.id
                                                },
                                            )
                                        }
                                        IconAction(
                                            icon = if (editing) Icons.Outlined.Check else Icons.Outlined.Edit,
                                            contentDescription = if (editing) "Finish editing" else "Edit deck",
                                            tint = if (editing) tokens.accent else tokens.onSurfaceVariant,
                                            onClick = { heldProfile = if (editing) null else profile.id },
                                        )
                                        IconAction(
                                            icon = Icons.Outlined.GraphicEq,
                                            contentDescription = "Audio mixer",
                                            onClick = { mixer = true },
                                        )
                                        IconAction(
                                            icon = Icons.Outlined.Fullscreen,
                                            contentDescription = "Full screen",
                                            onClick = { fullscreen = true },
                                        )
                                        IconAction(
                                            icon = Icons.Outlined.Settings,
                                            contentDescription = "Settings",
                                            onClick = openSettings,
                                        )
                                        if (!fullscreen) {
                                            DeckPagerControl(pages, pager.currentPage, selectPage, motion)
                                        }
                                        StatusIndicator(
                                            link = link,
                                            onClick = { pairing = true },
                                        )
                                    }
                                        }
                                        Spacer(Modifier.height(fadeDepth))
                                }
                            }
                        }
                    }
                }

                // Floating cross-page dragged tile overlay above VerticalPager
                activeDrag?.let { drag ->
                    DeckTile(
                        tile = drag.tile,
                        connection = connection,
                        localToggle = local.toggles[drag.tile.id] == true,
                        modifier = Modifier
                            .zIndex(15f)
                            .offset {
                                IntOffset(
                                    x = (drag.startOverlayTopLeft.x + drag.movement.x).roundToInt(),
                                    y = (drag.startOverlayTopLeft.y + drag.movement.y).roundToInt(),
                                )
                            }
                            .size(drag.width, drag.height),
                        editing = true,
                        dragging = true,
                        showLabels = local.preferences.showLabels,
                        cornerRadiusDp = local.preferences.tileCornerRadiusDp,
                        click = {},
                        longClick = null,
                        feedback = feedback,
                    )
                }
            }
        }
    }

    if (pairing) {
        PcConnectionDialog(
            link = link,
            foreground = foreground,
            local = local,
            dismiss = { pairing = false },
            onScan = { pairing = false; beginScan() },
            onRequestNetwork = { pairing = false; requestNetwork() },
            onRetry = model::retry,
            onSelectHost = model::selectHost,
        )
    }

    if (mixer) {
        AudioMixerDialog(
            connection = connection,
            online = link.status == LinkStatus.Online,
            dismiss = { mixer = false },
        )
    }

    if (scan) {
        Scanner({ scan = false }, onResult = { raw ->
            if (model.readPairing(raw)) {
                scan = false
                pairing = true
                if (connection.link.value.needsLanPermission) requestNetwork()
                true
            } else false
        })
    }

        AnimatedVisibility(
            visible = profiles,
            modifier = Modifier.zIndex(20f),
            enter = if (motion) slideInVertically(spring(dampingRatio = 0.84f, stiffness = 420f)) { it } else EnterTransition.None,
            exit = if (motion) slideOutVertically(tween(200)) { it } else ExitTransition.None,
        ) {
            ProfilePicker(
                profiles = local.profiles,
                selected = profile.id,
                foreground = foreground,
                dismiss = { profiles = false },
                select = {
                    if (editing) heldProfile = it
                    manualForApp = foreground
                    model.select(it)
                    profiles = false
                },
                save = model::profile,
                duplicate = { id ->
                    model.duplicateProfile(id)?.let { created ->
                        if (editing) heldProfile = created.id
                    }
                },
                delete = {
                    model.deleteProfile(it)
                    if (heldProfile == it) heldProfile = null
                },
            )
        }

        AnimatedVisibility(
            visible = tilePresetsPageId != null,
            modifier = Modifier.zIndex(20f),
            enter = if (motion) slideInVertically(spring(dampingRatio = 0.84f, stiffness = 420f)) { it } else EnterTransition.None,
            exit = if (motion) slideOutVertically(tween(200)) { it } else ExitTransition.None,
        ) {
            val pageId = tilePresetsPageId
            if (pageId != null) {
                val presetPaths = remember(profile.pages, pageId) {
                    pagePaths(profile.pages).filterNot { it.id == pageId }
                }
                val customTiles = remember(local.profiles, profile.id, folders.size, presetPaths) {
                    collectReusableTiles(local, profile, folders.size, presetPaths)
                }
                TilePresetScreen(
                    paths = presetPaths,
                    depth = folders.size,
                    connection = connection,
                    customTiles = customTiles,
                    cornerRadiusDp = local.preferences.tileCornerRadiusDp,
                    showLabels = local.preferences.showLabels,
                    gapDp = local.preferences.tileGapDp,
                    dismiss = { tilePresetsPageId = null },
                    onSelectPreset = { preset ->
                        tilePresetsPageId = null
                        if (preset.needsConfig) {
                            tileEditor = EditTile(pageId, preset.tile.duplicate(), isNew = true)
                        } else {
                            model.tiles(profile.id, folders, pageId) { tiles ->
                                (tiles + preset.tile.duplicate()).take(96)
                            }
                        }
                    },
                    onCustomizePreset = { preset ->
                        tilePresetsPageId = null
                        tileEditor = EditTile(pageId, preset.tile.duplicate(), isNew = true)
                    },
                    onSelectTile = { selected ->
                        tilePresetsPageId = null
                        model.tiles(profile.id, folders, pageId) { tiles ->
                            (tiles + selected.duplicate()).take(96)
                        }
                    },
                    onCustomizeTile = { selected ->
                        tilePresetsPageId = null
                        tileEditor = EditTile(pageId, selected.duplicate(), isNew = true)
                    },
                    onCustomTile = {
                        tilePresetsPageId = null
                        tileEditor = EditTile(pageId, null, isNew = true)
                    },
                )
            }
        }

        AnimatedVisibility(
            visible = tileEditor != null,
            modifier = Modifier.zIndex(20f),
            enter = if (motion) slideInVertically(spring(dampingRatio = 0.84f, stiffness = 420f)) { it } else EnterTransition.None,
            exit = if (motion) slideOutVertically(tween(200)) { it } else ExitTransition.None,
        ) {
            val request = tileEditor
            if (request != null) {
                BackHandler(enabled = true) { tileEditor = null }
                val editorAudio by connection.audio.collectAsStateWithLifecycle()
                val editorStats by connection.stats.collectAsStateWithLifecycle()
                val shown = request.initial
                val existing = shown?.takeUnless { request.isNew }
                val editorPaths = remember(profile.pages, request.pageId) {
                    pagePaths(profile.pages).filterNot { it.id == request.pageId }
                }
                TileEditorScreen(
                    initial = shown,
                    isNew = request.isNew,
                    paths = editorPaths,
                    depth = folders.size,
                    audio = editorAudio,
                    disks = editorStats.disks,
                    cornerRadiusDp = local.preferences.tileCornerRadiusDp,
                    dismiss = { tileEditor = null },
                    save = { tile ->
                        // Single commit gate: no path (confirm, IME action, focus loss,
                        // dismissal callback) may persist an invalid title.
                        if (tileLabelError(tile.label) != null) {
                            android.util.Log.w("DektaValidation", "blocked save: invalid title")
                            return@TileEditorScreen
                        }
                        model.tiles(profile.id, folders, request.pageId) { tiles ->
                            if (request.isNew) (tiles + tile).take(96) else tiles.map { if (it.id == shown?.id) tile else it }
                        }
                        tileEditor = null
                    },
                    delete = existing?.let { tile ->
                        {
                            model.tiles(profile.id, folders, request.pageId) { it.filterNot { other -> other.id == tile.id } }
                            if (selectedTileId == tile.id) selectedTileId = null
                            tileEditor = null
                        }
                    },
                    duplicate = existing?.let { tile ->
                        {
                            model.tiles(profile.id, folders, request.pageId) { tiles ->
                                if (tiles.size >= 96) tiles else tiles.toMutableList().apply { add(indexOfFirst { it.id == tile.id } + 1, tile.duplicate()) }
                            }
                            tileEditor = null
                        }
                    },
                    openFolder = existing?.takeIf { it.kind == TileKind.Folder }?.let { tile ->
                        {
                            enterFolder(tile)
                            tileEditor = null
                        }
                    },
                    pagesOnLevel = pages.filterNot { it.id == request.pageId },
                    onMoveOrCopyToPage = existing?.let { tile ->
                        { targetPageId, move ->
                            model.copyOrMoveTile(profile.id, folders, request.pageId, targetPageId, tile, removeOriginal = move)
                            if (move && selectedTileId == tile.id) selectedTileId = null
                            tileEditor = null
                            model.showNotice(if (move) "Moved tile" else "Copied tile")
                        }
                    },
                )
            }
        }
    }

    pageEditor?.let { current ->
        PageEditorDialog(
            current = current,
            pages = pages,
            dismiss = { pageEditor = null },
            onRename = { renamed ->
                model.pages(profile.id, folders) { it.map { item -> if (item.id == current.id) item.copy(name = renamed) else item } }
                pageEditor = null
            },
            onDuplicate = {
                model.duplicatePage(profile.id, folders, current.id)?.let { created ->
                    anchor = created.id
                }
                pageEditor = null
            },
            onMove = { delta ->
                model.movePage(profile.id, folders, current.id, delta)
                anchor = current.id
                pageEditor = null
            },
            onDelete = {
                model.pages(profile.id, folders) { it.filterNot { item -> item.id == current.id } }
                anchor = pages.firstOrNull { it.id != current.id }?.id
                pageEditor = null
            },
        )
    }

    pendingPower?.let { (tile, action, customValue) ->
        PowerActionDialog(
            dismiss = { pendingPower = null },
            onConfirm = {
                model.press(tile, action, customValue)
                pendingPower = null
            },
        )
    }
}

