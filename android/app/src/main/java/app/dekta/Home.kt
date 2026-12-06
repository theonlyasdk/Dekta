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

private data class EditTile(val pageId: String, val initial: Tile?)

private data class GridMetrics(
    val pageId: String,
    val rootOrigin: Offset,
    val columnStep: Float,
    val rowStep: Float,
    val layout: List<GridItem>,
)

private data class ActiveDrag(
    val tile: Tile,
    val originPageId: String,
    val startOverlayTopLeft: Offset,
    val movement: Offset,
    val pointerRoot: Offset,
    val width: Dp,
    val height: Dp,
)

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
    var scan by rememberSaveable { mutableStateOf(false) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var handledPairingRequest by rememberSaveable { mutableIntStateOf(0) }
    var selectedTileId by rememberSaveable { mutableStateOf<String?>(null) }
    var tileEditor by remember { mutableStateOf<EditTile?>(null) }
    var pageEditor by remember { mutableStateOf<Page?>(null) }
    var pendingPower by remember { mutableStateOf<Triple<Tile, Action, Boolean?>?>(null) }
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
        Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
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
        val layoutDirection = LocalLayoutDirection.current
        val cutoutLeft = WindowInsets.displayCutout.asPaddingValues().calculateLeftPadding(layoutDirection)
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
                    .onGloballyPositioned { overlayCoords = it },
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    LeftEdgeRail(
                        cutoutLeft = cutoutLeft,
                        fullscreen = fullscreen,
                        onToggleFullscreen = { fullscreen = !fullscreen },
                        pages = pages,
                        currentPage = pager.currentPage,
                        onSelectPage = { idx -> scope.launch { pager.animateScrollToPage(idx) } },
                        link = link,
                        connection = connection,
                        onOpenPairing = { pairing = true },
                        motion = motion,
                    )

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
                                    tileEditor = EditTile(item.id, null)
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

                        // Transparent floating overlay bar above the grid (no black obstruction behind pills!)
                        if (topBarT > 0.01f) {
                            LookaheadScope {
                                val syncBounds = remember(motion) {
                                    BoundsTransform { _, _ ->
                                        if (motion) spring(dampingRatio = 0.80f, stiffness = 460f) else snap()
                                    }
                                }
                                Row(
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .fillMaxWidth()
                                        .zIndex(10f)
                                        .graphicsLayer {
                                            alpha = topBarT.coerceIn(0f, 1f)
                                            translationY = -(1f - topBarT) * with(density) { 64.dp.toPx() }
                                            val s = 0.94f + 0.06f * topBarT
                                            scaleX = s
                                            scaleY = s
                                        }
                                        .padding(start = 4.dp, end = 10.dp, top = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    // Left Floating Pill: Back + Profile + Page Name
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        shadowElevation = 6.dp,
                                        modifier = Modifier
                                            .widthIn(max = 380.dp)
                                            .animateBounds(this@LookaheadScope, boundsTransform = syncBounds),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .height(48.dp)
                                                .padding(horizontal = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            if (folders.isNotEmpty()) {
                                                val (backInteraction, backScale) = rememberLiquidPress()
                                                Surface(
                                                    onClick = ::exitFolder,
                                                    interactionSource = backInteraction,
                                                    shape = CircleShape,
                                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                    modifier = Modifier
                                                        .size(36.dp)
                                                        .animateBounds(this@LookaheadScope, boundsTransform = syncBounds)
                                                        .graphicsLayer {
                                                            scaleX = backScale.value
                                                            scaleY = backScale.value
                                                        },
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", Modifier.size(18.dp))
                                                    }
                                                }
                                            }
                                            Box(
                                                modifier = Modifier.animateBounds(this@LookaheadScope, boundsTransform = syncBounds),
                                            ) {
                                                val (profileInteraction, profileScale) = rememberLiquidPress()
                                                Surface(
                                                    onClick = { profileMenu = true },
                                                    interactionSource = profileInteraction,
                                                    shape = CircleShape,
                                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier
                                                        .height(36.dp)
                                                        .widthIn(max = 172.dp)
                                                        .graphicsLayer {
                                                            scaleX = profileScale.value
                                                            scaleY = profileScale.value
                                                        },
                                                ) {
                                                    Row(
                                                        Modifier.padding(start = 14.dp, end = 10.dp),
                                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        Text(
                                                            text = profile.name,
                                                            style = MaterialTheme.typography.labelLarge,
                                                            fontWeight = FontWeight.SemiBold,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                        Icon(Icons.Rounded.ArrowDropDown, null, Modifier.size(18.dp))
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
                                                    Text(
                                                        text = "Deck presets",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                                    )
                                                    DeckPresets.all().forEach { preset ->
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
                                                                    model.applyPreset(preset)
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
                                            val pagePillBg = lerp(
                                                Color.Transparent,
                                                MaterialTheme.colorScheme.primaryContainer,
                                                editT.coerceIn(0f, 1f),
                                            )
                                            val pagePillFg = lerp(
                                                MaterialTheme.colorScheme.onSurfaceVariant,
                                                MaterialTheme.colorScheme.onPrimaryContainer,
                                                editT.coerceIn(0f, 1f),
                                            )
                                            val (pageInteraction, pageScale) = rememberLiquidPress()
                                            Surface(
                                                onClick = { if (editing) pageEditor = page },
                                                enabled = editing,
                                                interactionSource = pageInteraction,
                                                shape = CircleShape,
                                                color = pagePillBg,
                                                contentColor = pagePillFg,
                                                modifier = Modifier
                                                    .height(36.dp)
                                                    .animateBounds(this@LookaheadScope, boundsTransform = syncBounds)
                                                    .graphicsLayer {
                                                        if (editing) {
                                                            scaleX = pageScale.value
                                                            scaleY = pageScale.value
                                                        }
                                                    },
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(
                                                        start = 6.dp + 6.dp * editT.coerceIn(0f, 1f),
                                                        end = 12.dp,
                                                    ),
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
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
                                                                style = MaterialTheme.typography.labelLarge,
                                                                fontWeight = if (editT > 0.5f) FontWeight.SemiBold else FontWeight.Medium,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                                modifier = Modifier.graphicsLayer {
                                                                    translationY = delta * slotPx
                                                                    alpha = (1f - kotlin.math.abs(delta) * 1.25f).coerceIn(0f, 1f)
                                                                    val s = 1f - kotlin.math.abs(delta) * 0.08f
                                                                    scaleX = s
                                                                    scaleY = s
                                                                },
                                                            )
                                                        }
                                                    }
                                                    if (editT > 0.02f) {
                                                        Icon(
                                                            Icons.Rounded.Edit,
                                                            contentDescription = null,
                                                            modifier = Modifier
                                                                .size(14.dp)
                                                                .graphicsLayer {
                                                                    alpha = editT.coerceIn(0f, 1f)
                                                                    val s = 0.6f + 0.4f * editT
                                                                    scaleX = s
                                                                    scaleY = s
                                                                },
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // Right Floating Pill: Add Page + Edit + Fullscreen + Settings + Status
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        shadowElevation = 6.dp,
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .height(48.dp)
                                                .padding(horizontal = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            // The pill grows with this button instead of after it, so nothing clips.
                                            AnimatedVisibility(
                                                visible = editing && pages.size < 32,
                                                enter = expandHorizontally(
                                                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
                                                    expandFrom = Alignment.CenterHorizontally,
                                                ) + fadeIn(tween(120)),
                                                exit = shrinkHorizontally(
                                                    animationSpec = spring(dampingRatio = 0.9f, stiffness = 520f),
                                                    shrinkTowards = Alignment.CenterHorizontally,
                                                ) + fadeOut(tween(100)),
                                            ) {
                                                val (addInteraction, addScale) = rememberLiquidPress()
                                                Surface(
                                                    onClick = {
                                                        val taken = pages.map { it.name.trim().lowercase() }.toSet()
                                                        var next = pages.size + 1
                                                        while ("page $next" in taken) next++
                                                        val added = Page(name = "Page $next")
                                                        model.pages(profile.id, folders) { it + added }
                                                        anchor = added.id
                                                    },
                                                    interactionSource = addInteraction,
                                                    shape = CircleShape,
                                                    color = Color.Transparent,
                                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier
                                                        .size(36.dp)
                                                        .graphicsLayer {
                                                            scaleX = addScale.value
                                                            scaleY = addScale.value
                                                        },
                                                ) {
                                                    Box(contentAlignment = Alignment.Center) {
                                                        Icon(Icons.AutoMirrored.Rounded.NoteAdd, "Add page", Modifier.size(20.dp))
                                                    }
                                                }
                                            }
                                            val (editInteraction, editScale) = rememberLiquidPress()
                                            val editBg = lerp(Color.Transparent, MaterialTheme.colorScheme.primary, editT.coerceIn(0f, 1f))
                                            val editFg = lerp(MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.onPrimary, editT.coerceIn(0f, 1f))
                                            Surface(
                                                onClick = { heldProfile = if (editing) null else profile.id },
                                                interactionSource = editInteraction,
                                                shape = CircleShape,
                                                color = editBg,
                                                contentColor = editFg,
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .animateBounds(this@LookaheadScope, boundsTransform = syncBounds)
                                                    .graphicsLayer {
                                                        scaleX = editScale.value
                                                        scaleY = editScale.value
                                                    }
                                                    .semantics { contentDescription = if (editing) "Finish editing" else "Edit deck" },
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    AnimatedContent(
                                                        targetState = editing,
                                                        transitionSpec = {
                                                            (fadeIn(tween(170)) + scaleIn(tween(170), initialScale = 0.7f)) togetherWith
                                                                (fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.7f))
                                                        },
                                                        label = "Edit toggle",
                                                    ) { active ->
                                                        Icon(
                                                            imageVector = if (active) Icons.Rounded.Check else Icons.Rounded.Edit,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(19.dp),
                                                        )
                                                    }
                                                }
                                            }
                                            val (fsInteraction, fsScale) = rememberLiquidPress()
                                            Surface(
                                                onClick = { fullscreen = true },
                                                interactionSource = fsInteraction,
                                                shape = CircleShape,
                                                color = Color.Transparent,
                                                contentColor = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .animateBounds(this@LookaheadScope, boundsTransform = syncBounds)
                                                    .graphicsLayer {
                                                        scaleX = fsScale.value
                                                        scaleY = fsScale.value
                                                    },
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(Icons.Rounded.Fullscreen, "Full screen", Modifier.size(20.dp))
                                                }
                                            }
                                            val (settingsInteraction, settingsScale) = rememberLiquidPress()
                                            Surface(
                                                onClick = openSettings,
                                                interactionSource = settingsInteraction,
                                                shape = CircleShape,
                                                color = Color.Transparent,
                                                contentColor = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .animateBounds(this@LookaheadScope, boundsTransform = syncBounds)
                                                    .graphicsLayer {
                                                        scaleX = settingsScale.value
                                                        scaleY = settingsScale.value
                                                    },
                                            ) {
                                                Box(contentAlignment = Alignment.Center) {
                                                    Icon(Icons.Rounded.Settings, "Settings", Modifier.size(20.dp))
                                                }
                                            }
                                            LinkPill(
                                                link = link,
                                                connection = connection,
                                                modifier = Modifier.animateBounds(this@LookaheadScope, boundsTransform = syncBounds),
                                                click = { pairing = true },
                                            )
                                        }
                                    }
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
        val problem = link.problem
        val status = problem ?: when (link.status) {
            LinkStatus.Offline -> "Disconnected"
            LinkStatus.Connecting -> "Connecting"
            LinkStatus.Waiting -> "Approve on PC"
            LinkStatus.Online -> "Connected"
        }
        val statusIcon = when {
            problem != null -> Icons.Rounded.Warning
            link.status == LinkStatus.Online -> Icons.Rounded.CheckCircle
            link.status == LinkStatus.Waiting -> Icons.Rounded.HourglassTop
            link.status == LinkStatus.Connecting -> Icons.Rounded.Sync
            else -> Icons.Rounded.LinkOff
        }
        val containerColor = when {
            problem != null -> MaterialTheme.colorScheme.errorContainer
            link.status == LinkStatus.Online -> Tint.Lime.palette().container
            link.status == LinkStatus.Waiting -> Tint.Amber.palette().container
            else -> MaterialTheme.colorScheme.surfaceContainerHighest
        }
        val contentColor = when {
            problem != null -> MaterialTheme.colorScheme.onErrorContainer
            link.status == LinkStatus.Online -> Tint.Lime.palette().onContainer
            link.status == LinkStatus.Waiting -> Tint.Amber.palette().onContainer
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        }
        DektaDialog(
            title = "PC connection",
            dismiss = { pairing = false },
            icon = { Icon(statusIcon, null, tint = contentColor) },
            sideActions = {
                val exit = rememberDialogExit()
                ConjoinedActionStack(
                    items = buildList {
                        add(
                            DialogActionItem(
                                label = "Scan QR",
                                icon = Icons.Rounded.QrCodeScanner,
                                prominent = true,
                                onClick = { exit(::beginScan) },
                            ),
                        )
                        if (link.needsLanPermission) {
                            add(
                                DialogActionItem(
                                    label = "Allow LAN",
                                    icon = Icons.Rounded.Wifi,
                                    onClick = { exit(requestNetwork) },
                                ),
                            )
                        } else if (link.status != LinkStatus.Waiting && local.pairing != null && link.status != LinkStatus.Online) {
                            add(
                                DialogActionItem(
                                    label = "Retry",
                                    icon = Icons.Rounded.Refresh,
                                    onClick = model::retry,
                                ),
                            )
                        }
                        add(
                            DialogActionItem(
                                label = "Close",
                                icon = Icons.Rounded.Close,
                                onClick = { exit { pairing = false } },
                            ),
                        )
                    },
                )
            },
        ) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = containerColor,
                contentColor = contentColor,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = status,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                )
            }
        }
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
                delete = {
                    model.deleteProfile(it)
                    if (heldProfile == it) heldProfile = null
                },
            )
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
                val shown = request.initial
                val editorPaths = remember(profile.pages, request.pageId) {
                    pagePaths(profile.pages).filterNot { it.id == request.pageId }
                }
                TileEditorScreen(
                    initial = shown,
                    paths = editorPaths,
                    depth = folders.size,
                    audio = editorAudio,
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
                            if (shown == null) (tiles + tile).take(96) else tiles.map { if (it.id == shown.id) tile else it }
                        }
                        tileEditor = null
                    },
                    delete = shown?.let { tile ->
                        {
                            model.tiles(profile.id, folders, request.pageId) { it.filterNot { other -> other.id == tile.id } }
                            if (selectedTileId == tile.id) selectedTileId = null
                            tileEditor = null
                        }
                    },
                    duplicate = shown?.let { tile ->
                        {
                            model.tiles(profile.id, folders, request.pageId) { tiles ->
                                if (tiles.size >= 96) tiles else tiles.toMutableList().apply { add(indexOfFirst { it.id == tile.id } + 1, tile.duplicate()) }
                            }
                            tileEditor = null
                        }
                    },
                    openFolder = shown?.takeIf { it.kind == TileKind.Folder }?.let { tile ->
                        {
                            enterFolder(tile)
                            tileEditor = null
                        }
                    },
                )
            }
        }
    }

    pageEditor?.let { current ->
        var name by remember(current.id) { mutableStateOf(current.name) }
        var confirmDelete by remember(current.id) { mutableStateOf(false) }
        val nameError = pageNameError(name, pages, current.id)
        DektaDialog(
            title = "Edit page",
            dismiss = { pageEditor = null },
            sideActions = {
                val exit = rememberDialogExit()
                ConjoinedActionStack(
                    items = buildList {
                        add(
                            DialogActionItem(
                                label = if (nameError == null) "Save" else "Save (invalid)",
                                icon = Icons.Rounded.Check,
                                prominent = true,
                                enabled = nameError == null,
                                onClick = {
                                    if (nameError != null) return@DialogActionItem
                                    exit {
                                        model.pages(profile.id, folders) { it.map { item -> if (item.id == current.id) item.copy(name = name.trim()) else item } }
                                        pageEditor = null
                                    }
                                },
                            ),
                        )
                        if (pages.size > 1) {
                            add(
                                DialogActionItem(
                                    label = if (confirmDelete) "Confirm delete" else "Delete",
                                    icon = Icons.Rounded.DeleteOutline,
                                    destructive = true,
                                    onClick = {
                                        if (confirmDelete) {
                                            exit {
                                                model.pages(profile.id, folders) { it.filterNot { item -> item.id == current.id } }
                                                anchor = pages.firstOrNull { it.id != current.id }?.id
                                                pageEditor = null
                                            }
                                        } else confirmDelete = true
                                    },
                                ),
                            )
                        }
                        add(
                            DialogActionItem(
                                label = "Cancel",
                                icon = Icons.Rounded.Close,
                                onClick = { exit { pageEditor = null } },
                            ),
                        )
                    },
                )
            },
        ) {
            DektaTextField(
                label = "Page name",
                value = name,
                onValueChange = { name = it.take(32) },
                modifier = Modifier.fillMaxWidth(),
            )
            if (nameError != null) {
                Text(
                    text = nameError,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }

    pendingPower?.let { (tile, action, customValue) ->
        DektaDialog(
            title = "Confirm power action",
            dismiss = { pendingPower = null },
            icon = { Icon(Icons.Rounded.PowerSettingsNew, null, tint = MaterialTheme.colorScheme.error) },
            sideActions = {
                val exit = rememberDialogExit()
                ConjoinedActionStack(
                    items = listOf(
                        DialogActionItem(
                            label = "Run",
                            icon = Icons.Rounded.PowerSettingsNew,
                            destructive = true,
                            onClick = {
                                exit {
                                    model.press(tile, action, customValue)
                                    pendingPower = null
                                }
                            },
                        ),
                        DialogActionItem(
                            label = "Cancel",
                            icon = Icons.Rounded.Close,
                            onClick = { exit { pendingPower = null } },
                        ),
                    ),
                )
            },
        ) {
            Text(
                text = "This action will lock or sleep your connected PC.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun Action.containsPower(): Boolean =
    this is Action.Power || (this is Action.Sequence && steps.any { it is Action.Power })

private data class LinkPresentation(
    val dot: Color,
    val container: Color,
    val content: Color,
    val label: String,
)

@Composable
private fun LeftEdgeRail(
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
private fun LinkPill(link: Link, connection: Connection, modifier: Modifier = Modifier, click: () -> Unit) {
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

private data class GridItem(val tile: Tile, val x: Int, val y: Int, val w: Int, val h: Int)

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
private fun DeckGrid(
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
