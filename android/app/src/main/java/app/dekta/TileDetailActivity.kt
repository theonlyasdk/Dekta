package app.dekta

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

class TileDetailActivity : DektaActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val profileId = intent.getStringExtra(EXTRA_PROFILE_ID).orEmpty()
        val pageId = intent.getStringExtra(EXTRA_PAGE_ID).orEmpty()
        val tileId = intent.getStringExtra(EXTRA_TILE_ID).orEmpty()
        val folders = intent.getStringArrayListExtra(EXTRA_FOLDERS).orEmpty()

        setContent {
            val model = deckModel
            val local by model.deck.collectAsStateWithLifecycle()
            val link by model.connection.link.collectAsStateWithLifecycle()

            BackHandler { finish() }

            val preferences = local?.preferences ?: Preferences()
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (preferences.theme) {
                ThemeMode.System -> systemDark
                ThemeMode.Dark -> true
                ThemeMode.Light -> false
            }
            SideEffect {
                applyDisplayPreferences(darkTheme, preferences.immersive, local?.preferences?.allowPortrait)
            }

            DektaTheme(
                themeMode = preferences.theme,
                dynamicColor = preferences.dynamicColor,
                oledBlack = preferences.oledBlack,
                animations = preferences.animations,
            ) {
                val deck = local
                if (deck == null) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {}
                } else {
                    SideEffect {
                        applyPower(
                            link.status == LinkStatus.Online && deck.preferences.keepAwake,
                            deck.preferences.dimIdle,
                            deck.preferences.idleDelay.ms,
                        )
                    }
                    val profile = deck.profiles.firstOrNull { it.id == profileId } ?: deck.profiles.firstOrNull()
                    val page = profile?.let { p -> pagesAt(p, folders).firstOrNull { it.id == pageId } }
                    val tile = page?.tiles?.firstOrNull { it.id == tileId }
                    if (tile == null) {
                        LaunchedEffect(Unit) { finish() }
                        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {}
                    } else {
                        TileDetailScreen(
                            tile = tile,
                            profileId = profile.id,
                            folders = folders,
                            profileName = profile.name,
                            pageName = page.name,
                            model = model,
                            deck = deck,
                            link = link,
                            close = { finish() },
                        )
                    }
                }
            }
        }
    }

    companion object {
        private const val EXTRA_PROFILE_ID = "profile_id"
        private const val EXTRA_PAGE_ID = "page_id"
        private const val EXTRA_TILE_ID = "tile_id"
        private const val EXTRA_FOLDERS = "folders"

        fun intent(
            context: Context,
            profileId: String,
            folders: List<String>,
            pageId: String,
            tileId: String,
        ): Intent = Intent(context, TileDetailActivity::class.java)
            .putExtra(EXTRA_PROFILE_ID, profileId)
            .putExtra(EXTRA_PAGE_ID, pageId)
            .putExtra(EXTRA_TILE_ID, tileId)
            .putStringArrayListExtra(EXTRA_FOLDERS, ArrayList(folders))
    }
}

@Composable
private fun TileDetailScreen(
    tile: Tile,
    profileId: String,
    folders: List<String>,
    profileName: String,
    pageName: String,
    model: DeckViewModel,
    deck: LocalDeck,
    link: Link,
    close: () -> Unit,
) {
    val connection = model.connection
    val palette = tile.tint.palette()
    val tokens = LocalDektaColors.current
    val snackbarHostState = remember { SnackbarHostState() }
    val notice by model.notice.collectAsStateWithLifecycle()
    val actionError by connection.actionError.collectAsStateWithLifecycle()
    val snackbarMessage = notice ?: actionError?.message
    LaunchedEffect(snackbarMessage) {
        if (snackbarMessage != null) {
            snackbarHostState.showSnackbar(snackbarMessage, duration = SnackbarDuration.Short)
            model.clearNotice()
            connection.clearError()
        }
    }

    Scaffold(
        containerColor = tokens.background,
        snackbarHost = {
            SnackbarHost(snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    shape = RoundedCornerShape(DektaRadii.control),
                    containerColor = tokens.surface,
                    contentColor = tokens.onSurface,
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(horizontal = pageHorizontalPadding(), vertical = Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.lg),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    IconAction(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        onClick = close,
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = tile.label.ifBlank { tile.kind.label },
                            style = DektaText.pageTitle,
                            color = tokens.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "$profileName · $pageName · ${tile.kind.label}",
                            style = DektaText.supporting,
                            color = tokens.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                StatusIndicator(link)
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = Spacing.xl),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                when (tile.kind) {
                    TileKind.Meter -> MeterDetail(tile, connection)
                    TileKind.NowPlaying -> NowPlayingDetail(tile, palette, connection, link)
                    TileKind.Clock -> ClockDetail(palette)
                    TileKind.Fader, TileKind.Knob -> FaderDetail(tile, palette, connection, link)
                    TileKind.Button, TileKind.Toggle -> ActionDetail(tile, palette, model, deck, link)
                    TileKind.Folder -> FolderDetail(tile, palette, profileId, folders)
                    TileKind.Page -> PageLinkDetail(tile, palette)
                }
            }
        }
    }
}

@Composable
internal fun DetailCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tokens = LocalDektaColors.current
    Surface(
        shape = RoundedCornerShape(DektaRadii.card),
        color = tokens.surface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(Spacing.cardPadding),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
            content = content,
        )
    }
}

@Composable
private fun MeterDetail(tile: Tile, connection: Connection) {
    val tokens = LocalDektaColors.current
    val stats by connection.stats.collectAsStateWithLifecycle()
    val histories by connection.histories.collectAsStateWithLifecycle()
    val history = histories[tile.widget].orEmpty()

    when (tile.widget) {
        Widget.Network -> {
            SectionLabel("Live throughput", topPadding = 0.dp)
            SettingsGroup {
                keyValue("Download", formatRate(stats.rxBps))
                keyValue("Upload", formatRate(stats.txBps))
                keyValue("Session download", formatBytes(stats.sessionRxBytes))
                keyValue("Session upload", formatBytes(stats.sessionTxBytes))
                keyValue("Session total", formatBytes(stats.sessionRxBytes + stats.sessionTxBytes))
            }
            SectionLabel("Activity history")
            if (history.size >= 2) {
                Surface(
                    shape = RoundedCornerShape(DektaRadii.card),
                    color = tokens.surface,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    LineAreaChart(
                        series = history,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(176.dp)
                            .padding(Spacing.cardPadding),
                    )
                }
            } else {
                Text(
                    text = "Waiting for live network samples from your PC…",
                    style = DektaText.supporting,
                    color = tokens.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.lg),
                )
            }
        }

        Widget.Uptime -> {
            SectionLabel("PC uptime", topPadding = 0.dp)
            Text(
                text = detailedDuration(stats.uptimeSecs),
                style = DektaText.metricLarge,
                color = tokens.onSurface,
            )
            Text(
                text = if (stats.uptimeSecs > 0) {
                    "Booted around ${bootTimeText(stats.uptimeSecs, includeDate = true)}"
                } else {
                    "Elapsed time since your connected PC booted"
                },
                style = DektaText.supporting,
                color = tokens.onSurfaceVariant,
            )
            if (stats.cpu != null || stats.ram != null || stats.diskTotalBytes > 0) {
                SectionLabel("System")
                SettingsGroup {
                    stats.cpu?.let { keyValue("CPU", percentText(it)) }
                    stats.ram?.let { keyValue("RAM", percentText(it)) }
                    if (stats.diskTotalBytes > 0) {
                        val diskUsed = (stats.diskTotalBytes - stats.diskFreeBytes).coerceAtLeast(0L)
                        keyValue("Storage", storagePairText(diskUsed, stats.diskTotalBytes))
                    }
                }
            }
        }

        Widget.Disk -> {
            val disk = resolveDisk(tile, stats)
            SectionLabel("Disk usage · ${disk.fullLabel}", topPadding = 0.dp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Text(
                    text = percentText(disk.usedFraction),
                    style = DektaText.metricLarge,
                    color = tokens.onSurface,
                    modifier = Modifier.alignByBaseline(),
                )
                if (disk.totalBytes > 0) {
                    Text(
                        text = storagePairText(disk.usedBytes, disk.totalBytes),
                        style = DektaText.metricUnit,
                        color = tokens.onSurfaceVariant,
                        modifier = Modifier.alignByBaseline(),
                    )
                }
            }
            disk.subtitle?.let { sub ->
                Text(text = sub, style = DektaText.supporting, color = tokens.onSurfaceVariant)
            }
            ThinProgressBar(disk.usedFraction ?: 0f)
            SettingsGroup {
                keyValue("Used", if (disk.totalBytes > 0) formatBytes(disk.usedBytes) else "—")
                keyValue("Free", if (disk.totalBytes > 0) formatBytes(disk.freeBytes) else "—")
                keyValue("Total", if (disk.totalBytes > 0) formatBytes(disk.totalBytes) else "—")
            }
            if (stats.disks.isNotEmpty()) {
                SectionLabel("Drives on this PC")
                SettingsGroup {
                    stats.disks.forEach { drive ->
                        val used = (drive.totalBytes - drive.freeBytes).coerceAtLeast(0L)
                        val fraction = if (drive.totalBytes > 0) {
                            (used.toDouble() / drive.totalBytes).toFloat().coerceIn(0f, 1f)
                        } else 0f
                        val meta = listOf(drive.name, drive.kind, drive.fileSystem)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                        item { shape ->
                            Surface(
                                shape = shape,
                                color = tokens.surface,
                                tonalElevation = 0.dp,
                                shadowElevation = 0.dp,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(Spacing.cardPadding),
                                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = if (drive.name.isNotBlank()) "${drive.mount} (${drive.name})" else drive.mount,
                                                style = DektaText.rowTitle,
                                                color = tokens.onSurface,
                                            )
                                            if (meta.isNotBlank()) {
                                                Text(
                                                    text = meta,
                                                    style = DektaText.caption,
                                                    color = tokens.onSurfaceVariant,
                                                )
                                            }
                                        }
                                        Text(
                                            text = "${percentText(fraction)} · ${storagePairText(used, drive.totalBytes)}",
                                            style = DektaText.supporting.copy(fontFeatureSettings = "tnum"),
                                            color = tokens.onSurfaceVariant,
                                        )
                                    }
                                    ThinProgressBar(fraction)
                                    Text(
                                        text = "${formatBytes(drive.freeBytes)} free of ${formatBytes(drive.totalBytes)}",
                                        style = DektaText.caption.copy(fontFeatureSettings = "tnum"),
                                        color = tokens.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            SectionLabel("Live history")
            if (history.size >= 2) {
                Surface(
                    shape = RoundedCornerShape(DektaRadii.card),
                    color = tokens.surface,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    LineAreaChart(
                        series = history,
                        latestValueFraction = disk.usedFraction,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(176.dp)
                            .padding(Spacing.cardPadding),
                    )
                }
            } else {
                Text(
                    text = "Collecting samples from your PC…",
                    style = DektaText.supporting,
                    color = tokens.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.lg),
                )
            }
        }

        Widget.CPU, Widget.RAM, Widget.GPU -> SystemPerformanceDetail(tile, stats, history)

    }
}

@Composable
private fun NowPlayingDetail(
    tile: Tile,
    palette: TilePalette,
    connection: Connection,
    link: Link,
) {
    val media by connection.media.collectAsStateWithLifecycle()
    val online = link.status == LinkStatus.Online

    DetailCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (media.art != null) {
                DecodedImage(media.art, Modifier.size(116.dp), "Album art")
            } else {
                Surface(
                    modifier = Modifier.size(116.dp),
                    shape = RoundedCornerShape(22.dp),
                    color = palette.container,
                    contentColor = palette.onContainer,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        DeckIcon(tile.icon, palette.onContainer, size = 44.dp)
                    }
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = media.title.ifBlank { "Nothing playing" },
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (media.artist.isNotBlank()) {
                    Text(
                        text = media.artist,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalIconButton(
                        enabled = online,
                        onClick = { connection.press(tile.id, Action.Media(MediaOperation.Previous)) },
                    ) {
                        Icon(Icons.Rounded.SkipPrevious, "Previous")
                    }
                    FilledTonalIconButton(
                        enabled = online,
                        onClick = { connection.press(tile.id, Action.Media(MediaOperation.SeekBackward)) },
                    ) {
                        Icon(Icons.Rounded.FastRewind, "Rewind")
                    }
                    Button(
                        enabled = online,
                        onClick = { connection.press(tile.id, Action.Media(MediaOperation.PlayPause)) },
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                    ) {
                        Icon(
                            imageVector = if (media.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(if (media.playing) "Pause" else "Play")
                    }
                    FilledTonalIconButton(
                        enabled = online,
                        onClick = { connection.press(tile.id, Action.Media(MediaOperation.SeekForward)) },
                    ) {
                        Icon(Icons.Rounded.FastForward, "Fast forward")
                    }
                    FilledTonalIconButton(
                        enabled = online,
                        onClick = { connection.press(tile.id, Action.Media(MediaOperation.Next)) },
                    ) {
                        Icon(Icons.Rounded.SkipNext, "Next")
                    }
                    FilledTonalIconButton(
                        enabled = online,
                        onClick = { connection.press(tile.id, Action.Media(MediaOperation.Stop)) },
                    ) {
                        Icon(Icons.Rounded.Stop, "Stop")
                    }
                }
            }
        }
    }
}

@Composable
private fun ClockDetail(palette: TilePalette) {
    val tokens = LocalDektaColors.current
    val now by produceState(LocalDateTime.now()) {
        while (true) {
            val current = LocalDateTime.now()
            value = current
            val intoSecond = current.nano / 1_000_000L
            delay((1_000L - intoSecond).coerceAtLeast(50L))
        }
    }
    val timeFormat = remember { DateTimeFormatter.ofLocalizedTime(FormatStyle.MEDIUM) }
    val dateFormat = remember { DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy") }
    val zoneName = remember { ZoneId.systemDefault().getDisplayName(TextStyle.FULL, Locale.getDefault()) }

    var timerTargetSecs by remember { mutableIntStateOf(25 * 60) }
    var remainingSecs by remember { mutableIntStateOf(25 * 60) }
    var timerRunning by remember { mutableStateOf(false) }
    LaunchedEffect(timerRunning) {
        while (timerRunning && remainingSecs > 0) {
            delay(1_000L)
            remainingSecs--
            if (remainingSecs == 0) timerRunning = false
        }
    }

    DetailCard {
        Text(
            text = now.format(dateFormat),
            style = DektaText.supporting,
            color = tokens.onSurfaceVariant,
        )
        Text(
            text = now.format(timeFormat),
            style = DektaText.metricLarge,
            color = tokens.onSurface,
        )
        Text(
            text = zoneName,
            style = DektaText.supporting,
            color = tokens.onSurfaceVariant,
        )
    }

    SectionLabel("Focus timer")
    DetailCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "%02d:%02d".format(remainingSecs / 60, remainingSecs % 60),
                style = DektaText.metricLarge,
                color = if (remainingSecs == 0) tokens.accent else tokens.onSurface,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                FilledTonalButton(
                    onClick = {
                        timerRunning = false
                        remainingSecs = timerTargetSecs
                    },
                    shape = RoundedCornerShape(DektaRadii.control),
                ) {
                    Text("Reset")
                }
                Button(
                    onClick = {
                        if (remainingSecs == 0) remainingSecs = timerTargetSecs
                        timerRunning = !timerRunning
                    },
                    shape = RoundedCornerShape(DektaRadii.control),
                ) {
                    Text(if (timerRunning) "Pause" else "Start")
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            listOf(25 to "25m Focus", 5 to "5m Break", 1 to "1m Quick").forEach { (mins, label) ->
                val secs = mins * 60
                val selected = timerTargetSecs == secs
                FilterChip(
                    selected = selected,
                    onClick = {
                        timerRunning = false
                        timerTargetSecs = secs
                        remainingSecs = secs
                    },
                    label = { Text(label, style = DektaText.caption) },
                    shape = RoundedCornerShape(DektaRadii.control),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = tokens.accentContainer,
                        selectedLabelColor = tokens.accent,
                        containerColor = tokens.background,
                        labelColor = tokens.onSurfaceVariant,
                    ),
                    border = null,
                )
            }
        }
    }
}

@Composable
private fun FaderDetail(
    tile: Tile,
    palette: TilePalette,
    connection: Connection,
    link: Link,
) {
    val action = tile.action ?: return
    val audio by connection.audio.collectAsStateWithLifecycle()
    val liveLevel = audio.faderValue(action) ?: 0f
    var sliderValue by remember { mutableFloatStateOf(liveLevel) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(liveLevel, dragging) {
        if (!dragging) sliderValue = liveLevel
    }
    val online = link.status == LinkStatus.Online
    val targetLabel = when (action) {
        is Action.AppVolume -> action.app
        else -> "Master volume"
    }

    DetailCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    text = targetLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.accent,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "${(sliderValue * 100).roundToInt()}%",
                    style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            val muteAction = when (action) {
                is Action.AppVolume -> Action.AppVolume(action.app, VolumeOperation.Mute)
                else -> Action.Volume(VolumeOperation.Mute)
            }
            val muted = when (action) {
                is Action.AppVolume -> audio.apps.firstOrNull { it.app.equals(action.app, true) }?.muted == true
                else -> audio.muted == true
            }
            FilledTonalButton(
                enabled = online,
                onClick = { connection.press(tile.id, muteAction) },
                shape = CircleShape,
            ) {
                Icon(
                    imageVector = if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(if (muted) "Unmute" else "Mute")
            }
        }
        Slider(
            value = sliderValue,
            enabled = online,
            onValueChange = { next ->
                dragging = true
                sliderValue = next
                connection.slider(tile.id, action, next, final = false)
            },
            onValueChangeFinished = {
                dragging = false
                connection.slider(tile.id, action, sliderValue, final = true)
            },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0, 25, 50, 75, 100).forEach { pct ->
                FilledTonalButton(
                    enabled = online,
                    onClick = {
                        val v = pct / 100f
                        sliderValue = v
                        connection.slider(tile.id, action, v, final = true)
                    },
                    shape = CircleShape,
                    modifier = Modifier.weight(1f),
                ) {
                    Text("$pct%")
                }
            }
        }
    }
}

@Composable
private fun ActionDetail(
    tile: Tile,
    palette: TilePalette,
    model: DeckViewModel,
    deck: LocalDeck,
    link: Link,
) {
    val audio by model.connection.audio.collectAsStateWithLifecycle()
    val online = link.status == LinkStatus.Online
    val enabled = deck.toggles[tile.id] == true
    val state = audio.toggleState(tile.action) ?: enabled

    DetailCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (tile.kind == TileKind.Toggle) {
                        if (state) "Currently active" else "Currently off"
                    } else {
                        "Configured action"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.accent,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = describeAction(tile.action),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (tile.kind == TileKind.Toggle && tile.offAction != null) {
                    Text(
                        text = "Off action: ${describeAction(tile.offAction)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Button(
                enabled = online && tile.action != null,
                onClick = {
                    val chosen = if (tile.kind == TileKind.Toggle && state) tile.offAction ?: tile.action else tile.action
                    if (chosen != null) {
                        val customValue = if (tile.kind == TileKind.Toggle && !tile.action.hasToggleFeedback()) !enabled else null
                        model.showNotice("Sent ${tile.label}")
                        model.press(tile, chosen, customValue)
                    }
                },
                shape = CircleShape,
            ) {
                Icon(Icons.Rounded.PlayArrow, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (tile.kind == TileKind.Toggle) "Toggle" else "Trigger")
            }
        }
    }

    (tile.action as? Action.Sequence)?.let { seq ->
        SequenceStepsCard(
            title = if (tile.kind == TileKind.Toggle) "On sequence steps" else "Sequence steps",
            steps = seq.steps,
            palette = palette,
        )
    }
    (tile.offAction as? Action.Sequence)?.let { seq ->
        SequenceStepsCard(
            title = "Off sequence steps",
            steps = seq.steps,
            palette = palette,
        )
    }
}

@Composable
private fun SequenceStepsCard(
    title: String,
    steps: List<Action>,
    palette: TilePalette,
) {
    DetailCard {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = palette.accent,
            fontWeight = FontWeight.SemiBold,
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            steps.forEachIndexed { index, step ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = palette.container,
                            contentColor = palette.onContainer,
                            modifier = Modifier.size(28.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "${index + 1}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        Icon(
                            imageVector = if (step is Action.Delay) Icons.Rounded.Timer else Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = describeAction(step),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderDetail(
    tile: Tile,
    palette: TilePalette,
    profileId: String,
    folders: List<String>,
) {
    val context = LocalContext.current
    val totalTiles = tile.children.sumOf { it.tiles.size }
    SectionLabel("Folder contents", topPadding = 0.dp)
    SettingsGroup {
        keyValue("Pages", tile.children.size.toString())
        keyValue("Tiles", totalTiles.toString())
    }
    tile.children.forEach { childPage ->
        DetailCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = childPage.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "${childPage.tiles.size} tiles",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (childPage.tiles.isEmpty()) {
                Text(
                    text = "No tiles on this page",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    childPage.tiles.chunked(3).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { childTile ->
                                val childPalette = childTile.tint.palette()
                                Surface(
                                    onClick = {
                                        context.startActivity(
                                            TileDetailActivity.intent(
                                                context = context,
                                                profileId = profileId,
                                                folders = folders + tile.id,
                                                pageId = childPage.id,
                                                tileId = childTile.id,
                                            ),
                                        )
                                    },
                                    shape = RoundedCornerShape(18.dp),
                                    color = childPalette.container,
                                    contentColor = childPalette.onContainer,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        DeckIcon(childTile.icon, childPalette.onContainer, size = 20.dp)
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = childTile.label.ifBlank { childTile.kind.label },
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = childTile.kind.label,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = childPalette.onContainer.copy(alpha = 0.78f),
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                            }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PageLinkDetail(tile: Tile, palette: TilePalette) {
    DetailCard {
        Text(
            text = "Page link",
            style = MaterialTheme.typography.labelLarge,
            color = palette.accent,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = "Jumps to the linked page when tapped on the deck.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun describeAction(action: Action?): String = when (action) {
    is Action.Hotkey -> if (action.hold) "Hold hotkey (${action.keys.size} keys)" else "Hotkey (${action.keys.size} keys)"
    is Action.Text -> "Text snippet: ${action.text.take(80)}"
    is Action.Launch -> "Launch: ${action.target}"
    is Action.Media -> "Media: ${action.operation.name}"
    is Action.Volume -> "Volume: ${action.operation.name}"
    is Action.MicVolume -> "Mic volume: ${action.operation.name}"
    is Action.AppVolume -> "App volume (${action.app}): ${action.operation.name}"
    is Action.MicMute -> if (action.pushToTalk) "Push-to-talk microphone" else "Toggle microphone mute"
    is Action.Output -> "Switch output device"
    is Action.Input -> "Switch input device"
    is Action.Command -> "Run command: ${action.program}"
    is Action.Window -> "Window: ${action.operation.name}"
    is Action.Focus -> "Focus app: ${action.app}"
    is Action.Desktop -> "Virtual desktop: ${action.operation.name}"
    is Action.Clipboard -> "Copy to clipboard: ${action.text.take(80)}"
    is Action.Brightness -> "Brightness: ${action.operation.name}"
    is Action.Webhook -> "${action.method.name} webhook: ${action.url}"
    is Action.Power -> "Power: ${action.operation.name}"
    is Action.Sequence -> "Sequence (${action.steps.size} steps)"
    is Action.Delay -> "Delay ${action.ms} ms"
    null -> "No action configured"
}
