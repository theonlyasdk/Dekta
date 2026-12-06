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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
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
                applyDisplayPreferences(darkTheme, preferences.immersive, preferences.allowPortrait)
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
        containerColor = MaterialTheme.colorScheme.surface,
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
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f),
                ) {
                    val (backInteraction, backScale) = rememberLiquidPress()
                    Surface(
                        onClick = close,
                        interactionSource = backInteraction,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .size(44.dp)
                            .graphicsLayer {
                                scaleX = backScale.value
                                scaleY = backScale.value
                            },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", Modifier.size(20.dp))
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.container,
                        contentColor = palette.onContainer,
                        modifier = Modifier.size(40.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            DeckIcon(tile.icon, palette.onContainer, size = 20.dp)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = tile.label.ifBlank { tile.kind.label },
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "$profileName · $pageName · ${tile.kind.label}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                val online = link.status == LinkStatus.Online
                val statusColor = if (online) Tint.Lime.palette() else Tint.Red.palette()
                Surface(
                    shape = CircleShape,
                    color = if (online) statusColor.container else MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = if (online) statusColor.onContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(statusColor.accent),
                        )
                        Text(
                            text = when (link.status) {
                                LinkStatus.Online -> "Online"
                                LinkStatus.Connecting -> "Linking"
                                LinkStatus.Waiting -> "Approve on PC"
                                LinkStatus.Offline -> "Offline"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                when (tile.kind) {
                    TileKind.Meter -> MeterDetail(tile, palette, connection)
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
private fun DetailCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
private fun StatChip(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MeterDetail(tile: Tile, palette: TilePalette, connection: Connection) {
    val stats by connection.stats.collectAsStateWithLifecycle()
    val history = connection.history(tile.widget)

    when (tile.widget) {
        Widget.Network -> {
            DetailCard {
                Text(
                    text = "Live throughput",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.accent,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatChip("Download", rate(stats.rxBps), Modifier.weight(1f))
                    StatChip("Upload", rate(stats.txBps), Modifier.weight(1f))
                    StatChip("Session RX", bytesText(stats.sessionRxBytes), Modifier.weight(1f))
                    StatChip("Session TX", bytesText(stats.sessionTxBytes), Modifier.weight(1f))
                }
                StatChip("Session total", bytesText(stats.sessionRxBytes + stats.sessionTxBytes), Modifier.fillMaxWidth())
            }
            DetailCard {
                Text(
                    text = "Activity history",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.accent,
                    fontWeight = FontWeight.SemiBold,
                )
                if (history.size >= 2) {
                    Sparkline(
                        values = history,
                        color = palette.accent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                    )
                } else {
                    Text(
                        text = "Waiting for live network samples from your PC…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Widget.Uptime -> {
            DetailCard {
                Text(
                    text = "PC uptime",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.accent,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = detailedDuration(stats.uptimeSecs),
                    style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (stats.uptimeSecs > 0) {
                        "Booted around ${bootTimeText(stats.uptimeSecs, includeDate = true)}"
                    } else {
                        "Elapsed time since your connected PC booted"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (stats.cpu != null || stats.ram != null || stats.diskTotalBytes > 0) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        StatChip("CPU", percentText(stats.cpu), Modifier.weight(1f))
                        StatChip("RAM", percentText(stats.ram), Modifier.weight(1f))
                        if (stats.diskTotalBytes > 0) {
                            val diskUsed = (stats.diskTotalBytes - stats.diskFreeBytes).coerceAtLeast(0L)
                            StatChip("Storage", storagePairText(diskUsed, stats.diskTotalBytes), Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        Widget.Disk -> {
            val disk = resolveDisk(tile, stats)
            val peak = history.maxOrNull()
            val avg = if (history.isNotEmpty()) history.average().toFloat() else null
            DetailCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Disk usage · ${disk.fullLabel}",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.accent,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = percentText(disk.usedFraction),
                            style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        disk.subtitle?.let { sub ->
                            Text(
                                text = sub,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (disk.totalBytes > 0) {
                        StatChip("Used / Total", storagePairText(disk.usedBytes, disk.totalBytes))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatChip("Used", if (disk.totalBytes > 0) storageText(disk.usedBytes) else "—", Modifier.weight(1f))
                    StatChip("Free", if (disk.totalBytes > 0) storageText(disk.freeBytes) else "—", Modifier.weight(1f))
                    StatChip("Total", if (disk.totalBytes > 0) storageText(disk.totalBytes) else "—", Modifier.weight(1f))
                    if (peak != null) {
                        StatChip("Peak", percentText(peak), Modifier.weight(1f))
                    } else if (avg != null) {
                        StatChip("Average", percentText(avg), Modifier.weight(1f))
                    }
                }
            }
            if (stats.disks.isNotEmpty()) {
                DetailCard {
                    Text(
                        text = "Drives on this PC",
                        style = MaterialTheme.typography.labelLarge,
                        color = palette.accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        stats.disks.forEach { drive ->
                            val used = (drive.totalBytes - drive.freeBytes).coerceAtLeast(0L)
                            val fraction = if (drive.totalBytes > 0) {
                                (used.toDouble() / drive.totalBytes).toFloat().coerceIn(0f, 1f)
                            } else 0f
                            val meta = listOf(drive.name, drive.kind, drive.fileSystem)
                                .filter { it.isNotBlank() }
                                .joinToString(" · ")
                            Surface(
                                shape = RoundedCornerShape(18.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = if (drive.name.isNotBlank()) "${drive.mount} (${drive.name})" else drive.mount,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                            if (meta.isNotBlank()) {
                                                Text(
                                                    text = meta,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        }
                                        Text(
                                            text = "${percentText(fraction)} used · ${storagePairText(used, drive.totalBytes)}",
                                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                            fontWeight = FontWeight.SemiBold,
                                            color = palette.accent,
                                        )
                                    }
                                    LinearProgressIndicator(
                                        progress = { fraction },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(7.dp)
                                            .clip(CircleShape),
                                        color = palette.accent,
                                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    )
                                    Text(
                                        text = "${storageText(drive.freeBytes)} free of ${storageText(drive.totalBytes)}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            DetailCard {
                Text(
                    text = "Live history",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.accent,
                    fontWeight = FontWeight.SemiBold,
                )
                if (history.size >= 2) {
                    Sparkline(
                        values = history,
                        color = palette.accent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                    )
                } else {
                    Text(
                        text = "Collecting samples from your PC…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        else -> {
            val value = meterValue(tile.widget, stats)
            val detail = detailFor(tile.widget, stats, history)
            DetailCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "${tile.widget.label} usage",
                            style = MaterialTheme.typography.labelLarge,
                            color = palette.accent,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = percentText(value),
                            style = MaterialTheme.typography.displayMedium.copy(fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (tile.widget == Widget.CPU && stats.cpuBrand.isNotBlank()) {
                            Text(
                                text = stats.cpuBrand,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (detail != null) {
                        StatChip("Current", detail)
                    }
                }
                val peak = history.maxOrNull()
                val avg = if (history.isNotEmpty()) history.average().toFloat() else null
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatChip("Peak", percentText(peak), Modifier.weight(1f))
                    StatChip("Average", percentText(avg), Modifier.weight(1f))
                    if (tile.widget == Widget.RAM && stats.ramTotalBytes > 0) {
                        StatChip("Free", bytesText((stats.ramTotalBytes - stats.ramUsedBytes).coerceAtLeast(0)), Modifier.weight(1f))
                        if (stats.swapTotalBytes > 0) {
                            StatChip("Swap", storagePairText(stats.swapUsedBytes, stats.swapTotalBytes), Modifier.weight(1f))
                        }
                    } else if (tile.widget == Widget.CPU) {
                        if (stats.cpuMhz > 0) StatChip("Clock", "${stats.cpuMhz} MHz", Modifier.weight(1f))
                        if (stats.cpuCores > 0) StatChip("Threads", stats.cpuCores.toString(), Modifier.weight(1f))
                    } else if (tile.widget == Widget.GPU && stats.gpuEngine.isNotBlank()) {
                        StatChip("Active engine", stats.gpuEngine, Modifier.weight(1f))
                    }
                }
            }
            DetailCard {
                Text(
                    text = "Live history",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.accent,
                    fontWeight = FontWeight.SemiBold,
                )
                if (history.size >= 2) {
                    Sparkline(
                        values = history,
                        color = palette.accent,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                    )
                } else {
                    Text(
                        text = "Collecting samples from your PC…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalIconButton(
                        enabled = online,
                        onClick = { connection.press(tile.id, Action.Media(MediaOperation.Previous)) },
                    ) {
                        Icon(Icons.Rounded.SkipPrevious, "Previous")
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

    DetailCard {
        Text(
            text = now.format(dateFormat),
            style = MaterialTheme.typography.titleMedium,
            color = palette.accent,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = now.format(timeFormat),
            style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = zoneName,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
    DetailCard {
        Text(
            text = "Folder contents",
            style = MaterialTheme.typography.labelLarge,
            color = palette.accent,
            fontWeight = FontWeight.SemiBold,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            StatChip("Pages", tile.children.size.toString(), Modifier.weight(1f))
            StatChip("Tiles", totalTiles.toString(), Modifier.weight(1f))
        }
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
    is Action.Hotkey -> "Hotkey (${action.keys.size} keys)"
    is Action.Text -> "Text snippet: ${action.text.take(80)}"
    is Action.Launch -> "Launch: ${action.target}"
    is Action.Media -> "Media: ${action.operation.name}"
    is Action.Volume -> "Volume: ${action.operation.name}"
    is Action.AppVolume -> "App volume (${action.app}): ${action.operation.name}"
    Action.MicMute -> "Toggle microphone mute"
    is Action.Output -> "Switch output device"
    is Action.Command -> "Run command: ${action.program}"
    is Action.Window -> "Window: ${action.operation.name}"
    is Action.Power -> "Power: ${action.operation.name}"
    is Action.Sequence -> "Sequence (${action.steps.size} steps)"
    is Action.Delay -> "Delay ${action.ms} ms"
    null -> "No action configured"
}
