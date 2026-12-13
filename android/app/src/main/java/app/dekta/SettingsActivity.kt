package app.dekta

import android.app.Activity
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Label
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt

class SettingsActivity : DektaActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val model = deckModel
            val local by model.deck.collectAsStateWithLifecycle()
            val link by model.connection.link.collectAsStateWithLifecycle()

            fun close(pair: Boolean) {
                if (pair) setResult(PAIR_PC)
                finish()
            }

            BackHandler { close(false) }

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
                local?.let { deck ->
                    SideEffect {
                        applyPower(
                            link.status == LinkStatus.Online && deck.preferences.keepAwake,
                            deck.preferences.dimIdle,
                            deck.preferences.idleDelay.ms,
                        )
                    }
                    SettingsScreen(model, deck, link, { close(false) }, { close(true) })
                } ?: Surface(Modifier.fillMaxSize(), color = LocalDektaColors.current.background) {}
            }
        }
    }

    companion object { const val PAIR_PC = Activity.RESULT_FIRST_USER }
}

private enum class SettingsTab(val label: String, val glyph: ImageVector) {
    General("General", Icons.Outlined.Tune),
    Display("Display", Icons.Outlined.Brightness6),
    Deck("Deck", Icons.Outlined.Dashboard),
    PC("PC", Icons.Outlined.Monitor),
}

@Composable
private fun SettingsScreen(
    model: DeckViewModel,
    deck: LocalDeck,
    link: Link,
    close: () -> Unit,
    pair: () -> Unit,
) {
    val tokens = LocalDektaColors.current
    var selected by rememberSaveable { mutableStateOf(SettingsTab.General) }
    var confirmImport by rememberSaveable { mutableStateOf(false) }
    var importMerge by rememberSaveable { mutableStateOf(false) }
    var forgetHostId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameHostId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameText by rememberSaveable { mutableStateOf("") }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(model::exportTo) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { model.importFrom(it, merge = importMerge) }
    }
    val motion = rememberMotionEnabled()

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
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(start = 0.dp, end = pageHorizontalPadding(), top = Spacing.lg, bottom = Spacing.lg),
            horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
        ) {
            NavigationRail(
                containerColor = tokens.background,
                header = {
                    IconAction(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        onClick = close,
                    )
                },
                modifier = Modifier.fillMaxHeight(),
            ) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SettingsTab.entries.forEach { tab ->
                        val isSelected = selected == tab
                        NavigationRailItem(
                            selected = isSelected,
                            onClick = {
                                selected = tab
                                forgetHostId = null
                                renameHostId = null
                                confirmImport = false
                            },
                            icon = { Icon(tab.glyph, null, modifier = Modifier.size(24.dp)) },
                            label = {
                                Text(
                                    text = tab.label,
                                    style = DektaText.caption,
                                    color = if (isSelected) tokens.onSurface else tokens.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            colors = NavigationRailItemDefaults.colors(
                                indicatorColor = tokens.accentContainer,
                                selectedIconColor = tokens.accent,
                                selectedTextColor = tokens.onSurface,
                                unselectedIconColor = tokens.onSurfaceVariant,
                                unselectedTextColor = tokens.onSurfaceVariant,
                            ),
                        )
                    }
                }
            }

            AnimatedContent(
                targetState = selected,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                transitionSpec = {
                    if (motion) {
                        fadeIn(tween(180)) togetherWith fadeOut(tween(120))
                    } else {
                        fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    }
                },
                label = "Settings tab",
            ) { tab ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = Spacing.xl),
                ) {
                    Text(
                        text = when (tab) {
                            SettingsTab.Deck -> "Deck files"
                            else -> tab.label
                        },
                        style = DektaText.pageTitle,
                        color = tokens.onSurface,
                        modifier = Modifier.padding(bottom = Spacing.lg),
                    )
                    when (tab) {
                        SettingsTab.General -> {
                            SectionLabel("Touch and sound", topPadding = 0.dp)
                            SettingsGroup {
                                switchRow(
                                    title = "Haptic feedback",
                                    supporting = "Vibrate when pressing deck tiles",
                                    icon = Icons.Outlined.Vibration,
                                    checked = deck.preferences.haptics,
                                    onCheckedChange = { value -> model.settings { it.copy(haptics = value) } },
                                )
                                if (deck.preferences.haptics) {
                                    item { shape ->
                                        SettingsRow(
                                            title = "Haptic strength",
                                            icon = Icons.Outlined.TouchApp,
                                            shape = shape,
                                            trailing = {
                                                DektaSegmentedControl(
                                                    options = HapticStrength.entries,
                                                    selected = deck.preferences.hapticStrength,
                                                    label = HapticStrength::label,
                                                    onSelect = { value -> model.settings { it.copy(hapticStrength = value) } },
                                                    modifier = Modifier.width(220.dp),
                                                )
                                            },
                                        )
                                    }
                                }
                                switchRow(
                                    title = "Click sound",
                                    supporting = "Play a system click sound on tile press",
                                    icon = Icons.AutoMirrored.Outlined.VolumeUp,
                                    checked = deck.preferences.sound,
                                    onCheckedChange = { value -> model.settings { it.copy(sound = value) } },
                                )
                            }

                            SectionLabel("Behavior")
                            SettingsGroup {
                                switchRow(
                                    title = "Auto-switch profiles",
                                    supporting = "Follow the active window on your PC",
                                    icon = Icons.Outlined.AutoAwesomeMotion,
                                    checked = deck.preferences.autoSwitchProfile,
                                    onCheckedChange = { value -> model.settings { it.copy(autoSwitchProfile = value) } },
                                )
                                switchRow(
                                    title = "Confirm power actions",
                                    supporting = "Ask before locking or sleeping your PC",
                                    icon = Icons.Outlined.PowerSettingsNew,
                                    checked = deck.preferences.confirmPower,
                                    onCheckedChange = { value -> model.settings { it.copy(confirmPower = value) } },
                                )
                                switchRow(
                                    title = "Lock layout",
                                    supporting = "Prevent moving or editing deck tiles",
                                    icon = Icons.Outlined.Lock,
                                    checked = deck.preferences.lockLayout,
                                    onCheckedChange = { value -> model.settings { it.copy(lockLayout = value) } },
                                )
                                switchRow(
                                    title = "Long-press to edit",
                                    supporting = "Enter edit mode by long-pressing a deck tile",
                                    icon = Icons.Outlined.Edit,
                                    checked = deck.preferences.longPressToEdit,
                                    onCheckedChange = { value -> model.settings { it.copy(longPressToEdit = value) } },
                                )
                                switchRow(
                                    title = "Now Playing opens detail",
                                    supporting = "Tap Now Playing tile for full controls instead of play/pause",
                                    icon = Icons.Outlined.MusicNote,
                                    checked = deck.preferences.nowPlayingTapOpensDetail,
                                    onCheckedChange = { value -> model.settings { it.copy(nowPlayingTapOpensDetail = value) } },
                                )
                            }
                        }

                        SettingsTab.Display -> {
                            SectionLabel("Live updates", topPadding = 0.dp)
                            SettingsGroup {
                                item { shape ->
                                    SettingsRow(
                                        title = "Stats refresh rate",
                                        icon = Icons.Outlined.Speed,
                                        shape = shape,
                                        trailing = {
                                            DektaSegmentedControl(
                                                options = UpdateRate.entries,
                                                selected = deck.preferences.updateRate,
                                                label = UpdateRate::label,
                                                onSelect = { rate -> model.settings { it.copy(updateRate = rate) } },
                                                modifier = Modifier.width(260.dp),
                                            )
                                        },
                                    )
                                }
                            }

                            SectionLabel("Appearance")
                            SettingsGroup {
                                item { shape ->
                                    SettingsRow(
                                        title = "Theme",
                                        icon = Icons.Outlined.Palette,
                                        shape = shape,
                                        trailing = {
                                            DektaSegmentedControl(
                                                options = ThemeMode.entries,
                                                selected = deck.preferences.theme,
                                                label = ThemeMode::label,
                                                onSelect = { mode -> model.settings { it.copy(theme = mode) } },
                                                modifier = Modifier.width(260.dp),
                                            )
                                        },
                                    )
                                }
                                if (Build.VERSION.SDK_INT >= 31) {
                                    switchRow(
                                        title = "Dynamic color",
                                        supporting = "Match your system wallpaper palette",
                                        icon = Icons.Outlined.ColorLens,
                                        checked = deck.preferences.dynamicColor,
                                        onCheckedChange = { value -> model.settings { it.copy(dynamicColor = value) } },
                                    )
                                }
                                switchRow(
                                    title = "Pure black background",
                                    supporting = "Use true black OLED surfaces in dark mode",
                                    icon = Icons.Outlined.DarkMode,
                                    checked = deck.preferences.oledBlack,
                                    onCheckedChange = { value -> model.settings { it.copy(oledBlack = value) } },
                                )
                            }

                            SectionLabel("Layout and motion")
                            SettingsGroup {
                                item { shape ->
                                    SettingsRow(
                                        title = "Grid density",
                                        icon = Icons.Outlined.GridView,
                                        shape = shape,
                                        trailing = {
                                            DektaSegmentedControl(
                                                options = GridDensity.entries,
                                                selected = deck.preferences.gridDensity,
                                                label = GridDensity::label,
                                                onSelect = { density -> model.settings { it.copy(gridDensity = density) } },
                                                modifier = Modifier.width(260.dp),
                                            )
                                        },
                                    )
                                }
                                item { shape ->
                                    Surface(
                                        shape = shape,
                                        color = tokens.surface,
                                        tonalElevation = 0.dp,
                                        shadowElevation = 0.dp,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md),
                                            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                                        ) {
                                            Row(
                                                Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Column(Modifier.weight(1f)) {
                                                    Text("Tile corner radius", style = DektaText.rowTitle, color = tokens.onSurface)
                                                    Text("Roundness of tile corners", style = DektaText.supporting, color = tokens.onSurfaceVariant)
                                                }
                                                Text(
                                                    text = "${deck.preferences.tileCornerRadiusDp} dp",
                                                    style = DektaText.supporting.copy(fontFeatureSettings = "tnum"),
                                                    color = tokens.onSurface,
                                                )
                                            }
                                            Slider(
                                                value = deck.preferences.tileCornerRadiusDp.toFloat(),
                                                onValueChange = { value ->
                                                    model.settings { it.copy(tileCornerRadiusDp = value.roundToInt().coerceIn(6, 36)) }
                                                },
                                                valueRange = 6f..36f,
                                                colors = SliderDefaults.colors(
                                                    thumbColor = tokens.accent,
                                                    activeTrackColor = tokens.accent,
                                                    inactiveTrackColor = tokens.outline,
                                                ),
                                            )
                                        }
                                    }
                                }
                                item { shape ->
                                    Surface(
                                        shape = shape,
                                        color = tokens.surface,
                                        tonalElevation = 0.dp,
                                        shadowElevation = 0.dp,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md),
                                            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                                        ) {
                                            Row(
                                                Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Column(Modifier.weight(1f)) {
                                                    Text("Tile gap", style = DektaText.rowTitle, color = tokens.onSurface)
                                                    Text("Spacing between tiles on the grid", style = DektaText.supporting, color = tokens.onSurfaceVariant)
                                                }
                                                Text(
                                                    text = "${deck.preferences.tileGapDp} dp",
                                                    style = DektaText.supporting.copy(fontFeatureSettings = "tnum"),
                                                    color = tokens.onSurface,
                                                )
                                            }
                                            Slider(
                                                value = deck.preferences.tileGapDp.toFloat(),
                                                onValueChange = { value ->
                                                    model.settings { it.copy(tileGapDp = value.roundToInt().coerceIn(4, 24)) }
                                                },
                                                valueRange = 4f..24f,
                                                colors = SliderDefaults.colors(
                                                    thumbColor = tokens.accent,
                                                    activeTrackColor = tokens.accent,
                                                    inactiveTrackColor = tokens.outline,
                                                ),
                                            )
                                        }
                                    }
                                }
                                switchRow(
                                    title = "Show tile labels",
                                    supporting = "Display text titles below tile icons",
                                    icon = Icons.AutoMirrored.Outlined.Label,
                                    checked = deck.preferences.showLabels,
                                    onCheckedChange = { value -> model.settings { it.copy(showLabels = value) } },
                                )
                                switchRow(
                                    title = "Allow portrait rotation",
                                    supporting = "Rotate the deck when holding your phone upright",
                                    icon = Icons.Outlined.ScreenRotation,
                                    checked = deck.preferences.allowPortrait,
                                    onCheckedChange = { value -> model.settings { it.copy(allowPortrait = value) } },
                                )
                                switchRow(
                                    title = "Full-screen immersive",
                                    supporting = "Hide status and navigation bars while active",
                                    icon = Icons.Outlined.Fullscreen,
                                    checked = deck.preferences.immersive,
                                    onCheckedChange = { value -> model.settings { it.copy(immersive = value) } },
                                )
                                switchRow(
                                    title = "Bouncy animations",
                                    supporting = "Use motion transitions for tiles and dialogs",
                                    icon = Icons.Outlined.Animation,
                                    checked = deck.preferences.animations,
                                    onCheckedChange = { value -> model.settings { it.copy(animations = value) } },
                                )
                            }

                            SectionLabel("Power and screen")
                            SettingsGroup {
                                switchRow(
                                    title = "Keep awake",
                                    supporting = "Keep screen on while connected to PC",
                                    icon = Icons.Outlined.LightMode,
                                    checked = deck.preferences.keepAwake,
                                    onCheckedChange = { value -> model.settings { it.copy(keepAwake = value) } },
                                )
                                switchRow(
                                    title = "Dim on idle",
                                    supporting = "Lower brightness when inactive",
                                    icon = Icons.Outlined.BrightnessLow,
                                    checked = deck.preferences.dimIdle,
                                    onCheckedChange = { value -> model.settings { it.copy(dimIdle = value) } },
                                )
                                if (deck.preferences.dimIdle) {
                                    item { shape ->
                                        SettingsRow(
                                            title = "Idle delay",
                                            icon = Icons.Outlined.Timer,
                                            shape = shape,
                                            trailing = {
                                                DektaSegmentedControl(
                                                    options = IdleDelay.entries,
                                                    selected = deck.preferences.idleDelay,
                                                    label = IdleDelay::label,
                                                    onSelect = { delay -> model.settings { it.copy(idleDelay = delay) } },
                                                    modifier = Modifier.width(240.dp),
                                                )
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        SettingsTab.Deck -> {
                            SectionLabel("Backup and restore", topPadding = 0.dp)
                            SettingsGroup {
                                row(
                                    title = "Export JSON",
                                    supporting = "Save a backup copy of your profiles on this device",
                                    icon = Icons.Outlined.FileUpload,
                                    onClick = { export.launch("dekta.json") },
                                )
                                row(
                                    title = "Import JSON",
                                    supporting = "Restore profiles and tiles from a saved file",
                                    icon = Icons.Outlined.FileDownload,
                                    onClick = { confirmImport = true },
                                )
                            }
                        }

                        SettingsTab.PC -> {
                            val audio by model.connection.audio.collectAsStateWithLifecycle()
                            SectionLabel("Connection", topPadding = 0.dp)
                            SettingsGroup {
                                row(
                                    title = "Status",
                                    supporting = if (link.status == LinkStatus.Online && audio.paused) "Host paused" else link.problem,
                                    icon = Icons.Outlined.Monitor,
                                    trailing = { StatusIndicator(link) },
                                )
                                row(
                                    title = "Scan QR",
                                    supporting = "Pair your phone with Dekta on your computer",
                                    icon = Icons.Outlined.QrCodeScanner,
                                    onClick = pair,
                                )
                                if (deck.pairing != null) {
                                    row(
                                        title = "Forget PC",
                                        supporting = "Remove the currently paired computer",
                                        icon = Icons.Outlined.LinkOff,
                                        onClick = { forgetHostId = deck.pairing.hostId },
                                    )
                                }
                            }

                            if (deck.hosts.isNotEmpty()) {
                                SectionLabel("Saved PCs")
                                SettingsGroup {
                                    deck.hosts.forEach { host ->
                                        val active = host.pairing.hostId == deck.pairing?.hostId
                                        val subtitle = if (host.pairing.usbOnly) "USB" else host.pairing.addresses.firstOrNull() ?: "LAN"
                                        row(
                                            title = host.displayName(),
                                            supporting = if (active) "$subtitle · Active" else subtitle,
                                            icon = Icons.Outlined.Monitor,
                                            onClick = { if (!active) model.selectHost(host.pairing.hostId) },
                                            trailing = {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    IconAction(
                                                        icon = Icons.Outlined.Edit,
                                                        contentDescription = "Rename PC",
                                                        onClick = {
                                                            renameHostId = host.pairing.hostId
                                                            renameText = host.displayName()
                                                        },
                                                    )
                                                    IconAction(
                                                        icon = Icons.Outlined.DeleteOutline,
                                                        contentDescription = "Forget PC",
                                                        onClick = { forgetHostId = host.pairing.hostId },
                                                    )
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmImport) {
        DektaDialog(
            title = "Import deck?",
            dismiss = { confirmImport = false },
            icon = { Icon(Icons.Outlined.FileDownload, null, tint = tokens.accent) },
            sideActions = {
                val exit = rememberDialogExit()
                ConjoinedActionStack(
                    items = listOf(
                        DialogActionItem(
                            label = "Add profiles",
                            icon = Icons.Outlined.Add,
                            prominent = true,
                            onClick = {
                                exit {
                                    importMerge = true
                                    confirmImport = false
                                    import.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                                }
                            },
                        ),
                        DialogActionItem(
                            label = "Replace all",
                            icon = Icons.Outlined.FolderOpen,
                            onClick = {
                                exit {
                                    importMerge = false
                                    confirmImport = false
                                    import.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                                }
                            },
                        ),
                        DialogActionItem(
                            label = "Cancel",
                            icon = Icons.Outlined.Close,
                            onClick = { exit { confirmImport = false } },
                        ),
                    ),
                )
            },
        ) {
            Text(
                text = "Add imported profiles alongside your existing deck, or replace all existing profiles on this device.",
                style = DektaText.supporting,
                color = tokens.onSurfaceVariant,
            )
        }
    }

    val targetForgetHost = forgetHostId?.let { id -> deck.hosts.firstOrNull { it.pairing.hostId == id } }
    if (forgetHostId != null) {
        DektaDialog(
            title = "Forget ${targetForgetHost?.displayName() ?: "paired PC"}?",
            dismiss = { forgetHostId = null },
            icon = { Icon(Icons.Outlined.LinkOff, null, tint = tokens.danger) },
            sideActions = {
                val exit = rememberDialogExit()
                ConjoinedActionStack(
                    items = listOf(
                        DialogActionItem(
                            label = "Forget PC",
                            icon = Icons.Outlined.LinkOff,
                            destructive = true,
                            onClick = {
                                val id = forgetHostId
                                exit {
                                    forgetHostId = null
                                    if (id != null) model.forgetHost(id)
                                }
                            },
                        ),
                        DialogActionItem(
                            label = "Cancel",
                            icon = Icons.Outlined.Close,
                            onClick = { exit { forgetHostId = null } },
                        ),
                    ),
                )
            },
        ) {
            Text(
                text = "You will need to scan a new QR code from this PC to reconnect.",
                style = DektaText.supporting,
                color = tokens.onSurfaceVariant,
            )
        }
    }

    if (renameHostId != null) {
        DektaDialog(
            title = "Rename PC",
            dismiss = { renameHostId = null },
            icon = { Icon(Icons.Outlined.Edit, null, tint = tokens.accent) },
            sideActions = {
                val exit = rememberDialogExit()
                ConjoinedActionStack(
                    items = listOf(
                        DialogActionItem(
                            label = "Save",
                            icon = Icons.Outlined.Check,
                            prominent = true,
                            onClick = {
                                val id = renameHostId
                                val name = renameText
                                exit {
                                    renameHostId = null
                                    if (id != null) model.renameHost(id, name)
                                }
                            },
                        ),
                        DialogActionItem(
                            label = "Cancel",
                            icon = Icons.Outlined.Close,
                            onClick = { exit { renameHostId = null } },
                        ),
                    ),
                )
            },
        ) {
            OutlinedTextField(
                value = renameText,
                onValueChange = { renameText = it.take(32) },
                singleLine = true,
                label = { Text("PC name") },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
