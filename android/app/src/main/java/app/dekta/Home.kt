package app.dekta

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.NoteAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

private data class EditTile(val pageId: String, val initial: Tile?)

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
    val feedback = remember(touch, sound, view, haptics) {
        {
            if (touch) haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.VirtualKey)
            if (sound) view.playSoundEffect(android.view.SoundEffectConstants.CLICK)
        }
    }
    SideEffect { awake(link.status == LinkStatus.Online && local.preferences.keepAwake, local.preferences.dimIdle) }

    var heldProfile by rememberSaveable { mutableStateOf<String?>(null) }
    var manualForApp by rememberSaveable { mutableStateOf<String?>(null) }
    var profiles by rememberSaveable { mutableStateOf(false) }
    var pairing by rememberSaveable { mutableStateOf(false) }
    var scan by rememberSaveable { mutableStateOf(false) }
    var handledPairingRequest by rememberSaveable { mutableIntStateOf(0) }
    var tileEditor by remember { mutableStateOf<EditTile?>(null) }
    var pageEditor by remember { mutableStateOf<Page?>(null) }
    val editing = heldProfile != null

    val matched = local.profiles.firstOrNull { it.app.isNotBlank() && it.app.equals(foreground, true) }
    val manual = local.profiles.firstOrNull { it.id == local.manualProfile } ?: local.profiles.first()
    val profile = local.profiles.firstOrNull { it.id == heldProfile }
        ?: matched?.takeUnless { manualForApp == foreground } ?: manual

    LaunchedEffect(foreground) {
        if (manualForApp != foreground) manualForApp = null
    }

    var folders by rememberSaveable(profile.id) { mutableStateOf(arrayListOf<String>()) }
    var anchor by rememberSaveable(profile.id) { mutableStateOf<String?>(null) }
    var navigationRevision by rememberSaveable(profile.id) { mutableIntStateOf(0) }
    val pages = pagesAt(profile, folders)
    val scope = rememberCoroutineScope()

    fun enterFolder(tile: Tile) {
        if (tile.children.isEmpty()) return
        folders = ArrayList(folders + tile.id)
        anchor = tile.children.first().id
        navigationRevision++
    }

    fun exitFolder() {
        val child = folders.lastOrNull() ?: return
        val parent = ArrayList(folders.dropLast(1))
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

    fun activate(tile: Tile) {
        feedback()
        when (tile.kind) {
            TileKind.Folder -> enterFolder(tile)
            TileKind.Page -> pagePaths(profile.pages).firstOrNull { it.id == tile.destination }?.let {
                folders = ArrayList(it.ancestors)
                anchor = it.id
                navigationRevision++
            }
            TileKind.Button, TileKind.Toggle -> {
                val online = connection.link.value.status == LinkStatus.Online
                if (!online) { pairing = true; return }
                if (connection.audio.value.paused) { model.showNotice("Host paused"); return }
                val enabled = local.toggles[tile.id] == true
                val state = connection.audio.value.toggleState(tile.action) ?: enabled
                val chosen = if (tile.kind == TileKind.Toggle && state) tile.offAction ?: tile.action else tile.action
                if (chosen != null) {
                    val customValue = if (tile.kind == TileKind.Toggle && !tile.action.hasToggleFeedback()) !enabled else null
                    model.press(tile, chosen, customValue)
                }
            }
            TileKind.NowPlaying -> {
                if (connection.link.value.status == LinkStatus.Online) connection.press(tile.id, Action.Media(MediaOperation.PlayPause))
                else pairing = true
            }
            else -> Unit
        }
    }

    BackHandler(enabled = editing || folders.isNotEmpty()) {
        if (folders.isNotEmpty()) exitFolder() else heldProfile = null
    }

    Box(Modifier.fillMaxSize()) {
        AeroBackground()
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            key(profile.id, folders.toList(), anchor, navigationRevision) {
                val initialPage = pages.indexOfFirst { it.id == anchor }.coerceAtLeast(0)
                val pager = rememberPagerState(initialPage) { pages.size }
                val page = pages[pager.currentPage.coerceIn(pages.indices)]
                Row(Modifier.fillMaxWidth().height(44.dp)
                    .background(Color(0x4417253A), RoundedCornerShape(16.dp)).padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (folders.isNotEmpty()) ToolbarIcon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = ::exitFolder)
                    Row(Modifier.widthIn(max = 160.dp).fillMaxHeight()
                        .clickable(role = Role.Button) { profiles = true }.padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(profile.name, Modifier.weight(1f, fill = false), color = Ink,
                            style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp, letterSpacing = (-.12).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.Rounded.ExpandMore, null, Modifier.size(15.dp), tint = SoftInk)
                    }
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        val rename = if (editing) Modifier.clickable(role = Role.Button) { pageEditor = page } else Modifier
                        Text(page.name, rename.padding(horizontal = 8.dp, vertical = 8.dp), color = if (editing) Aqua else SoftInk,
                            style = MaterialTheme.typography.bodyMedium, fontSize = 13.sp, letterSpacing = 0.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (editing && pages.size < 32) ToolbarIcon(Icons.AutoMirrored.Rounded.NoteAdd, "Add page") {
                        val added = Page(name = "Page " + (pages.size + 1))
                        model.pages(profile.id, folders) { it + added }
                        anchor = added.id
                    }
                    ToolbarIcon(if (editing) Icons.Rounded.Done else Icons.Rounded.Edit,
                        if (editing) "Finish editing" else "Edit deck", tint = if (editing) Aqua else SoftInk) {
                        heldProfile = if (editing) null else profile.id
                    }
                    ToolbarIcon(Icons.Rounded.Settings, "Settings", onClick = openSettings)
                    LinkDot(link, connection) { pairing = true }
                }

                HorizontalPager(state = pager, modifier = Modifier.weight(1f), key = { pages[it].id },
                    flingBehavior = PagerDefaults.flingBehavior(pager, snapAnimationSpec = spring(stiffness = 430f, dampingRatio = .9f)),
                    verticalAlignment = Alignment.Top) { pageIndex ->
                    val item = pages[pageIndex]
                    DeckGrid(
                        modifier = Modifier.graphicsLayer {
                            val offscreen = pager.getOffsetDistanceInPages(pageIndex).absoluteValue.coerceIn(0f, 1f)
                            if (ValueAnimator.areAnimatorsEnabled()) {
                                alpha = 1f - offscreen * .25f
                                scaleX = 1f - offscreen * .022f
                                scaleY = scaleX
                            }
                        },
                        page = item, folders = folders.isNotEmpty(), editing = editing,
                        connection = connection, toggles = local.toggles, feedback = feedback,
                        onBack = ::exitFolder,
                        onAdd = {
                            heldProfile = profile.id
                            tileEditor = EditTile(item.id, null)
                        },
                        onClick = { tile ->
                            if (editing) tileEditor = EditTile(item.id, tile) else activate(tile)
                        },
                        onLongClick = { tile ->
                            if (editing) tileEditor = EditTile(item.id, tile) else {
                                feedback()
                                heldProfile = profile.id
                            }
                        },
                        onReorder = { from, to ->
                            model.tiles(profile.id, folders, item.id) { tiles ->
                                val source = tiles.indexOfFirst { it.id == from }
                                val target = tiles.indexOfFirst { it.id == to }
                                if (source < 0 || target < 0 || source == target) tiles
                                else tiles.toMutableList().apply { add(target, removeAt(source)) }
                            }
                        },
                    )
                }

                if (pages.size > 1) {
                    Row(Modifier.align(Alignment.CenterHorizontally).height(20.dp), verticalAlignment = Alignment.CenterVertically) {
                        pages.forEachIndexed { index, item ->
                            Box(Modifier.width(22.dp).fillMaxHeight()
                                .semantics { contentDescription = item.name }.clickable { scope.launch { pager.animateScrollToPage(index) } },
                                contentAlignment = Alignment.Center) {
                                Box(Modifier.size(if (index == pager.currentPage) 8.dp else 5.dp)
                                    .background(if (index == pager.currentPage) Aqua else SoftInk.copy(alpha = .46f), CircleShape))
                            }
                        }
                    }
                }
            }
        }
        Notice(model, Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp))
    }

    if (profiles) ProfilePicker(
        local.profiles, profile.id, foreground, { profiles = false },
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

    if (pairing) {
        val problem = link.problem
        val status = problem ?: when (link.status) {
            LinkStatus.Offline -> "Disconnected"
            LinkStatus.Connecting -> "Connecting"
            LinkStatus.Waiting -> "Approve on PC"
            LinkStatus.Online -> "Connected"
        }
        AeroDialog("PC", { pairing = false }, actions = {
            DialogAction("Close") { pairing = false }
            if (link.needsLanPermission) Control("Allow LAN", onClick = requestNetwork)
            else if (link.status != LinkStatus.Waiting && local.pairing != null && link.status != LinkStatus.Online) {
                Control("Retry", onClick = model::retry)
            }
            DialogAction("Scan QR", tint = Aqua, onClick = ::beginScan)
        }) { Text(status, color = if (problem == null) SoftInk else Tint.Amber.color, fontSize = 13.sp) }
    }

    if (scan) Scanner({ scan = false }, onResult = { raw ->
        if (model.readPairing(raw)) {
            scan = false
            pairing = true
            if (connection.link.value.needsLanPermission) requestNetwork()
            true
        } else false
    })

    tileEditor?.let { request ->
        val editorAudio by connection.audio.collectAsStateWithLifecycle()
        val shown = request.initial
        TileEditor(shown, pagePaths(profile.pages).filterNot { it.id == request.pageId }, folders.size, editorAudio,
            dismiss = { tileEditor = null },
            save = { tile ->
                model.tiles(profile.id, folders, request.pageId) { tiles ->
                    if (shown == null) (tiles + tile).take(96) else tiles.map { if (it.id == shown.id) tile else it }
                }
                tileEditor = null
            },
            delete = shown?.let { tile -> {
                model.tiles(profile.id, folders, request.pageId) { it.filterNot { other -> other.id == tile.id } }
                tileEditor = null
            } },
            duplicate = shown?.let { tile -> {
                model.tiles(profile.id, folders, request.pageId) { tiles ->
                    if (tiles.size >= 96) tiles else tiles.toMutableList().apply { add(indexOfFirst { it.id == tile.id } + 1, tile.duplicate()) }
                }
                tileEditor = null
            } },
            openFolder = shown?.takeIf { it.kind == TileKind.Folder }?.let { tile -> {
                enterFolder(tile)
                tileEditor = null
            } },
        )
    }

    pageEditor?.let { current ->
        var name by remember(current.id) { mutableStateOf(current.name) }
        var confirmDelete by remember(current.id) { mutableStateOf(false) }
        AeroDialog("Edit page", { pageEditor = null }, actions = {
            if (pages.size > 1) Control(if (confirmDelete) "Delete page" else "Delete", tint = Tint.Red.color) {
                if (confirmDelete) {
                    model.pages(profile.id, folders) { it.filterNot { item -> item.id == current.id } }
                    anchor = pages.firstOrNull { it.id != current.id }?.id
                    pageEditor = null
                } else confirmDelete = true
            }
            DialogAction("Cancel") { pageEditor = null }
            DialogAction("Save", enabled = name.isNotBlank(), tint = Aqua) {
                model.pages(profile.id, folders) { it.map { item -> if (item.id == current.id) item.copy(name = name.trim()) else item } }
                pageEditor = null
            }
        }) { Field("Page name", name, { name = it.take(32) }, Modifier.fillMaxWidth()) }
    }
}

@Composable
fun ToolbarIcon(icon: ImageVector, label: String, tint: Color = SoftInk, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val glow = animateFloatAsState(if (pressed) 1f else if (tint == Aqua) .32f else 0f,
        tween(if (pressed) 85 else 155), label = "Toolbar glow")
    Box(Modifier.size(42.dp).pressLight(Aqua) { glow.value }
        .clickable(interaction, null, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(21.dp), tint = tint)
    }
}

@Composable
private fun LinkDot(link: Link, connection: Connection, click: () -> Unit) {
    val audio by connection.audio.collectAsStateWithLifecycle()
    val (color, label) = when (link.status) {
        LinkStatus.Offline -> Tint.Red.color to "Disconnected"
        LinkStatus.Connecting -> Tint.Violet.color to "Connecting"
        LinkStatus.Waiting -> Tint.Amber.color to "Approve on PC"
        LinkStatus.Online -> if (audio.paused) Tint.Amber.color to "Host paused" else Tint.Lime.color to "Connected"
    }
    val glow = animateColorAsState(color, tween(185), label = "Connection color")
    val waiting = link.status == LinkStatus.Connecting || link.status == LinkStatus.Waiting
    val light = if (waiting && ValueAnimator.areAnimatorsEnabled()) {
        rememberInfiniteTransition(label = "Connecting").animateFloat(.45f, .95f,
            infiniteRepeatable(tween(760), RepeatMode.Reverse), label = "Connection glow")
    } else remember { mutableFloatStateOf(.7f) }
    Box(Modifier.size(40.dp).semantics { contentDescription = label }.clickable(role = Role.Button, onClick = click),
        contentAlignment = Alignment.Center) {
        Box(Modifier.size(32.dp).pressLight(color) { light.value }.drawBehind {
            drawCircle(glow.value, radius = 4.dp.toPx())
        })
    }
}

@Composable
fun Notice(model: DeckViewModel, modifier: Modifier) {
    val notice by model.notice.collectAsStateWithLifecycle()
    val actionError by model.connection.actionError.collectAsStateWithLifecycle()
    val message = notice ?: actionError?.message
    LaunchedEffect(notice, actionError, message) {
        if (message != null) {
            delay(2800)
            model.clearNotice()
            model.connection.clearError()
        }
    }
    if (message != null) Box(modifier.glass().padding(horizontal = 14.dp, vertical = 7.dp)) {
        Text(message, color = Tint.Amber.color, fontSize = 12.sp)
    }
}

private const val BACK_TILE = "folder-back"
private const val ADD_TILE = "deck-add"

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
    connection: Connection,
    toggles: Map<String, Boolean>,
    feedback: () -> Unit,
    onBack: () -> Unit,
    onAdd: () -> Unit,
    onClick: (Tile) -> Unit,
    onLongClick: (Tile) -> Unit,
    onReorder: (String, String) -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize().padding(horizontal = 4.dp)) {
        val gridWidth = maxWidth
        val columns = (gridWidth.value / 126).toInt().coerceIn(2, 6)
        val gap = 8.dp
        val cellWidth = (gridWidth - gap * (columns - 1)) / columns
        val emptyTiles = page.tiles.isEmpty()
        val itemList = remember(page.tiles, folders, editing) {
            buildList {
                if (folders) add(Tile(BACK_TILE, "Back", icon = TileIcon(Glyph.Back), tint = Tint.Violet))
                addAll(page.tiles)
                if ((editing || emptyTiles) && page.tiles.size < 96) add(Tile(ADD_TILE, icon = TileIcon(Glyph.Plus)))
            }
        }
        val layout = remember(itemList, columns) { positionTiles(itemList, columns) }
        val rows = layout.maxOfOrNull { it.y + it.h } ?: 1
        val cellHeight = ((maxHeight - gap * (rows.coerceAtMost(2) - 1)) / rows.coerceAtMost(2)).coerceIn(70.dp, 132.dp)
        val contentHeight = cellHeight * rows + gap * (rows - 1)
        val vertical = rememberScrollState()
        val density = LocalDensity.current
        var dragId by remember { mutableStateOf<String?>(null) }
        var movement by remember { mutableStateOf(Offset.Zero) }
        val scope = rememberCoroutineScope()
        val latestReorder by rememberUpdatedState(onReorder)
        val rowStep = with(density) { (cellHeight + gap).toPx() }
        val columnStep = with(density) { (cellWidth + gap).toPx() }
        val emptyHome = emptyTiles && !folders && !editing
        Box(Modifier.fillMaxSize().deckScroll(vertical), contentAlignment = if (emptyHome) Alignment.Center else Alignment.TopStart) {
            Box(Modifier.width(if (emptyHome) cellWidth else gridWidth)
                .height(if (emptyHome) cellHeight else contentHeight).padding(top = 2.dp)) {
                layout.forEach { entry ->
                    val tile = entry.tile
                    key(tile.id) {
                        val movable = editing && tile.id != ADD_TILE && tile.id != BACK_TILE
                        val origin = Offset(entry.x * columnStep, entry.y * rowStep)
                        val travel = remember { Animatable(origin, Offset.VectorConverter) }
                        val spring = spring<Offset>(dampingRatio = .83f, stiffness = 440f)
                        LaunchedEffect(origin) { travel.animateTo(origin, spring) }
                        val position = Modifier.graphicsLayer {
                            val dragging = dragId == tile.id
                            val shift = if (dragging) movement else Offset.Zero
                            translationX = travel.value.x + shift.x
                            translationY = travel.value.y + shift.y
                            if (dragging) {
                                alpha = .93f
                                scaleX = 1.025f
                                scaleY = 1.025f
                            }
                        }.size(span(cellWidth, gap, entry.w), span(cellHeight, gap, entry.h) - 2.dp)
                        val drag = if (movable) Modifier.zIndex(if (dragId == tile.id) 2f else 0f)
                            .pointerInput(layout, tile.id, rowStep, columnStep) {
                                var destination = Offset.Zero
                                detectDragGestures(
                                    onDragStart = { point ->
                                        dragId = tile.id
                                        movement = Offset.Zero
                                        destination = travel.value + point
                                    },
                                    onDragCancel = { dragId = null; movement = Offset.Zero },
                                    onDragEnd = {
                                        val target = layout.filterNot { it.tile.id in listOf(BACK_TILE, ADD_TILE, tile.id) }
                                            .firstOrNull {
                                                destination.x in (it.x * columnStep)..((it.x + it.w) * columnStep) &&
                                                    destination.y in (it.y * rowStep)..((it.y + it.h) * rowStep)
                                            }
                                        val released = travel.value + movement
                                        scope.launch {
                                            travel.snapTo(released)
                                            dragId = null
                                            movement = Offset.Zero
                                            if (target != null) latestReorder(tile.id, target.tile.id)
                                            travel.animateTo(origin, spring)
                                        }
                                    },
                                ) { change, amount ->
                                    change.consume()
                                    movement += amount
                                    destination += amount
                                }
                            } else Modifier
                        DeckTile(tile, connection, toggles[tile.id] == true, position.then(drag)
                            .then(if (tile.id == ADD_TILE) Modifier.semantics { contentDescription = "Add tile" } else Modifier),
                            editing, click = {
                                when (tile.id) { BACK_TILE -> onBack(); ADD_TILE -> onAdd(); else -> onClick(tile) }
                            }, longClick = {
                                when (tile.id) { BACK_TILE -> onBack(); ADD_TILE -> onAdd(); else -> onLongClick(tile) }
                            }, feedback = feedback)
                    }
                }
            }
        }
    }
}

private fun span(unit: Dp, gap: Dp, count: Int) = unit * count + gap * (count - 1)
