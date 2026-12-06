package app.dekta

import android.app.Activity
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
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
                applyDisplayPreferences(darkTheme, preferences.immersive, preferences.allowPortrait)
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
                } ?: Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {}
            }
        }
    }

    companion object { const val PAIR_PC = Activity.RESULT_FIRST_USER }
}

private enum class SettingsTab(val label: String, val glyph: ImageVector) {
    General("General", Icons.Rounded.Tune),
    Display("Display", Icons.Rounded.Brightness6),
    Deck("Deck", Icons.Rounded.Dashboard),
    PC("PC", Icons.Rounded.Monitor),
}

@Composable
private fun SettingsGroup(
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), content = content)
        }
    }
}

@Composable
private fun GroupDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 14.dp),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
    )
}

@Composable
private fun SettingsScreen(
    model: DeckViewModel,
    deck: LocalDeck,
    link: Link,
    close: () -> Unit,
    pair: () -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf(SettingsTab.General) }
    var confirmImport by rememberSaveable { mutableStateOf(false) }
    var forgetHostId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameHostId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameText by rememberSaveable { mutableStateOf("") }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(model::exportTo) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(model::importFrom) }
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
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            NavigationRail(
                containerColor = MaterialTheme.colorScheme.surface,
                header = {
                    IconButton(
                        onClick = close,
                        modifier = Modifier.padding(top = 6.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back")
                    }
                },
                modifier = Modifier.fillMaxHeight(),
            ) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SettingsTab.entries.forEach { tab ->
                        NavigationRailItem(
                            selected = selected == tab,
                            onClick = {
                                selected = tab
                                forgetHostId = null
                                renameHostId = null
                                confirmImport = false
                            },
                            icon = { Icon(tab.glyph, null) },
                            label = { Text(tab.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            }

            Surface(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                AnimatedContent(
                    targetState = selected,
                    transitionSpec = {
                        if (motion) {
                            (fadeIn(tween(200, delayMillis = 30)) +
                                slideInVertically(tween(220)) { it / 20 } +
                                scaleIn(tween(220), initialScale = 0.98f)) togetherWith
                                fadeOut(tween(110))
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
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Text(
                            text = when (tab) {
                                SettingsTab.Deck -> "Deck files"
                                else -> tab.label
                            },
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        when (tab) {
                            SettingsTab.General -> {
                                SettingsGroup("Touch and sound") {
                                    DektaSwitchRow(
                                        label = "Haptic feedback",
                                        subtitle = "Vibrate when pressing deck tiles",
                                        checked = deck.preferences.haptics,
                                        onCheckedChange = { value -> model.settings { it.copy(haptics = value) } },
                                    )
                                    AnimatedVisibility(
                                        visible = deck.preferences.haptics,
                                        enter = expandVertically() + fadeIn(),
                                        exit = shrinkVertically() + fadeOut(),
                                    ) {
                                        Column {
                                            GroupDivider()
                                            Column(
                                                Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                Text(
                                                    text = "Haptic strength",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                                DektaSegmentedControl(
                                                    options = HapticStrength.entries,
                                                    selected = deck.preferences.hapticStrength,
                                                    label = HapticStrength::label,
                                                    onSelect = { value -> model.settings { it.copy(hapticStrength = value) } },
                                                )
                                            }
                                        }
                                    }
                                    GroupDivider()
                                    DektaSwitchRow(
                                        label = "Click sound",
                                        subtitle = "Play a system click sound on tile press",
                                        checked = deck.preferences.sound,
                                        onCheckedChange = { value -> model.settings { it.copy(sound = value) } },
                                    )
                                }
                                SettingsGroup("Behavior") {
                                    DektaSwitchRow(
                                        label = "Auto-switch profiles",
                                        subtitle = "Follow the active window on your PC",
                                        checked = deck.preferences.autoSwitchProfile,
                                        onCheckedChange = { value -> model.settings { it.copy(autoSwitchProfile = value) } },
                                    )
                                    GroupDivider()
                                    DektaSwitchRow(
                                        label = "Confirm power actions",
                                        subtitle = "Ask before locking or sleeping your PC",
                                        checked = deck.preferences.confirmPower,
                                        onCheckedChange = { value -> model.settings { it.copy(confirmPower = value) } },
                                    )
                                    GroupDivider()
                                    DektaSwitchRow(
                                        label = "Lock layout",
                                        subtitle = "Prevent moving or editing deck tiles",
                                        checked = deck.preferences.lockLayout,
                                        onCheckedChange = { value -> model.settings { it.copy(lockLayout = value) } },
                                    )
                                    GroupDivider()
                                    DektaSwitchRow(
                                        label = "Long-press to edit",
                                        subtitle = "Enter edit mode by long-pressing a deck tile",
                                        checked = deck.preferences.longPressToEdit,
                                        onCheckedChange = { value -> model.settings { it.copy(longPressToEdit = value) } },
                                    )
                                    GroupDivider()
                                    DektaSwitchRow(
                                        label = "Now Playing opens detail",
                                        subtitle = "Tap Now Playing tile for full controls instead of play/pause",
                                        checked = deck.preferences.nowPlayingTapOpensDetail,
                                        onCheckedChange = { value -> model.settings { it.copy(nowPlayingTapOpensDetail = value) } },
                                    )
                                }
                            }
                            SettingsTab.Display -> {
                                SettingsGroup("Live updates") {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text(
                                            text = "Stats refresh rate",
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        DektaSegmentedControl(
                                            options = UpdateRate.entries,
                                            selected = deck.preferences.updateRate,
                                            label = UpdateRate::label,
                                            icon = { Icons.Rounded.Speed },
                                            onSelect = { rate -> model.settings { it.copy(updateRate = rate) } },
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                                SettingsGroup("Appearance") {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text(
                                            text = "Theme",
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        DektaSegmentedControl(
                                            options = ThemeMode.entries,
                                            selected = deck.preferences.theme,
                                            label = ThemeMode::label,
                                            icon = { mode ->
                                                when (mode) {
                                                    ThemeMode.System -> Icons.Rounded.BrightnessAuto
                                                    ThemeMode.Dark -> Icons.Rounded.DarkMode
                                                    ThemeMode.Light -> Icons.Rounded.LightMode
                                                }
                                            },
                                            onSelect = { mode -> model.settings { it.copy(theme = mode) } },
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                    if (Build.VERSION.SDK_INT >= 31) {
                                        GroupDivider()
                                        DektaSwitchRow(
                                            label = "Dynamic color",
                                            subtitle = "Match your system wallpaper palette",
                                            checked = deck.preferences.dynamicColor,
                                            onCheckedChange = { value -> model.settings { it.copy(dynamicColor = value) } },
                                        )
                                    }
                                    GroupDivider()
                                    DektaSwitchRow(
                                        label = "Pure black background",
                                        subtitle = "Use true black OLED surfaces in dark mode",
                                        checked = deck.preferences.oledBlack,
                                        onCheckedChange = { value -> model.settings { it.copy(oledBlack = value) } },
                                    )
                                }
                                SettingsGroup("Layout and motion") {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text(
                                            text = "Grid density",
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = MaterialTheme.colorScheme.onSurface,
                                        )
                                        DektaSegmentedControl(
                                            options = GridDensity.entries,
                                            selected = deck.preferences.gridDensity,
                                            label = GridDensity::label,
                                            icon = { density ->
                                                when (density) {
                                                    GridDensity.Compact -> Icons.Rounded.GridOn
                                                    GridDensity.Standard -> Icons.Rounded.GridView
                                                    GridDensity.Large -> Icons.Rounded.ViewAgenda
                                                }
                                            },
                                            onSelect = { density -> model.settings { it.copy(gridDensity = density) } },
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                    GroupDivider()
                                    Column(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    text = "Tile corner radius",
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                )
                                                Text(
                                                    text = "Roundness of tile corners",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                val previewRadius = deck.preferences.tileCornerRadiusDp.coerceIn(6, 36).dp
                                                Surface(
                                                    shape = RoundedCornerShape(previewRadius.coerceAtMost(14.dp)),
                                                    color = MaterialTheme.colorScheme.primaryContainer,
                                                    modifier = Modifier.size(26.dp),
                                                ) {}
                                                Text(
                                                    text = "${deck.preferences.tileCornerRadiusDp} dp",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                            }
                                        }
                                        Slider(
                                            value = deck.preferences.tileCornerRadiusDp.toFloat(),
                                            onValueChange = { value ->
                                                model.settings { it.copy(tileCornerRadiusDp = value.roundToInt().coerceIn(6, 36)) }
                                            },
                                            valueRange = 6f..36f,
                                            colors = SliderDefaults.colors(
                                                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                            ),
                                        )
                                    }
                                    GroupDivider()
                                    Column(
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    text = "Tile gap",
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                )
                                                Text(
                                                    text = "Spacing between tiles on the grid",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            Text(
                                                text = "${deck.preferences.tileGapDp} dp",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.primary,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                        }
                                        Slider(
                                            value = deck.preferences.tileGapDp.toFloat(),
                                            onValueChange = { value ->
                                                model.settings { it.copy(tileGapDp = value.roundToInt().coerceIn(4, 24)) }
                                            },
                                            valueRange = 4f..24f,
                                            colors = SliderDefaults.colors(
                                                inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                            ),
                                        )
                                    }
                                    GroupDivider()
                                    DektaSwitchRow(
                                        label = "Show tile labels",
                                        subtitle = "Display text titles below tile icons",
                                        checked = deck.preferences.showLabels,
                                        onCheckedChange = { value -> model.settings { it.copy(showLabels = value) } },
                                    )
                                    GroupDivider()
                                    DektaSwitchRow(
                                        label = "Allow portrait rotation",
                                        subtitle = "Rotate the deck when holding your phone upright",
                                        checked = deck.preferences.allowPortrait,
                                        onCheckedChange = { value -> model.settings { it.copy(allowPortrait = value) } },
                                    )
                                    GroupDivider()
                                    DektaSwitchRow(
                                        label = "Full-screen immersive",
                                        subtitle = "Hide status and navigation bars while active",
                                        checked = deck.preferences.immersive,
                                        onCheckedChange = { value -> model.settings { it.copy(immersive = value) } },
                                    )
                                    GroupDivider()
                                    DektaSwitchRow(
                                        label = "Bouncy animations",
                                        subtitle = "Use fluid spring motion for tiles and dialogs",
                                        checked = deck.preferences.animations,
                                        onCheckedChange = { value -> model.settings { it.copy(animations = value) } },
                                    )
                                }
                                SettingsGroup("Power and screen") {
                                    DektaSwitchRow(
                                        label = "Keep awake",
                                        subtitle = "Keep screen on while connected to PC",
                                        checked = deck.preferences.keepAwake,
                                        onCheckedChange = { value -> model.settings { it.copy(keepAwake = value) } },
                                    )
                                    GroupDivider()
                                    DektaSwitchRow(
                                        label = "Dim on idle",
                                        subtitle = "Lower brightness when inactive",
                                        checked = deck.preferences.dimIdle,
                                        onCheckedChange = { value -> model.settings { it.copy(dimIdle = value) } },
                                    )
                                    AnimatedVisibility(
                                        visible = deck.preferences.dimIdle,
                                        enter = expandVertically() + fadeIn(),
                                        exit = shrinkVertically() + fadeOut(),
                                    ) {
                                        Column {
                                            GroupDivider()
                                            Column(
                                                Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                            ) {
                                                Text(
                                                    text = "Idle delay",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                                DektaSegmentedControl(
                                                    options = IdleDelay.entries,
                                                    selected = deck.preferences.idleDelay,
                                                    label = IdleDelay::label,
                                                    onSelect = { delay -> model.settings { it.copy(idleDelay = delay) } },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            SettingsTab.Deck -> {
                                val iconScale = if (motion) {
                                    rememberInfiniteTransition(label = "Deck files pulse").animateFloat(
                                        initialValue = 1f,
                                        targetValue = 1.06f,
                                        animationSpec = infiniteRepeatable(tween(2400), RepeatMode.Reverse),
                                        label = "Badge scale",
                                    ).value
                                } else 1f
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(22.dp),
                                            color = MaterialTheme.colorScheme.primaryContainer,
                                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier
                                                .size(64.dp)
                                                .graphicsLayer {
                                                    scaleX = iconScale
                                                    scaleY = iconScale
                                                },
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(Icons.Rounded.FolderCopy, null, Modifier.size(30.dp))
                                            }
                                        }
                                        Text(
                                            text = "Keep a backup copy of your profiles on your phone so your setup is always safe. You can also bring back a saved file anytime to restore your pages and tiles.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Column(
                                        modifier = Modifier.width(208.dp),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Button(
                                            onClick = { export.launch("dekta.json") },
                                            shape = RoundedCornerShape(
                                                topStart = 24.dp,
                                                topEnd = 24.dp,
                                                bottomStart = 6.dp,
                                                bottomEnd = 6.dp,
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(54.dp),
                                        ) {
                                            Icon(Icons.Rounded.FileUpload, null, Modifier.size(18.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text("Export JSON")
                                        }
                                        FilledTonalButton(
                                            onClick = { confirmImport = true },
                                            shape = RoundedCornerShape(
                                                topStart = 6.dp,
                                                topEnd = 6.dp,
                                                bottomStart = 24.dp,
                                                bottomEnd = 24.dp,
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(54.dp),
                                        ) {
                                            Icon(Icons.Rounded.FileDownload, null, Modifier.size(18.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text("Import JSON")
                                        }
                                    }
                                }
                            }
                            SettingsTab.PC -> {
                                val audio by model.connection.audio.collectAsStateWithLifecycle()
                                val problem = link.problem
                                val status = when (link.status) {
                                    LinkStatus.Online -> if (audio.paused) "Host paused" else "Connected"
                                    LinkStatus.Connecting -> "Connecting"
                                    LinkStatus.Waiting -> "Approve on PC"
                                    LinkStatus.Offline -> problem ?: "Disconnected"
                                }
                                val statusContainer = when {
                                    problem != null -> MaterialTheme.colorScheme.errorContainer
                                    link.status == LinkStatus.Online -> Tint.Lime.palette().container
                                    link.status == LinkStatus.Waiting -> Tint.Amber.palette().container
                                    else -> MaterialTheme.colorScheme.surfaceContainerHigh
                                }
                                val statusContent = when {
                                    problem != null -> MaterialTheme.colorScheme.onErrorContainer
                                    link.status == LinkStatus.Online -> Tint.Lime.palette().onContainer
                                    link.status == LinkStatus.Waiting -> Tint.Amber.palette().onContainer
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                                }
                                val statusScale = if (motion && link.status == LinkStatus.Connecting) {
                                    rememberInfiniteTransition(label = "PC pulse").animateFloat(
                                        initialValue = 0.96f,
                                        targetValue = 1.04f,
                                        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
                                        label = "PC icon pulse",
                                    ).value
                                } else 1f
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(22.dp),
                                            color = statusContainer,
                                            contentColor = statusContent,
                                            modifier = Modifier
                                                .size(64.dp)
                                                .graphicsLayer {
                                                    scaleX = statusScale
                                                    scaleY = statusScale
                                                },
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = when {
                                                        problem != null -> Icons.Rounded.Warning
                                                        link.status == LinkStatus.Online -> Icons.Rounded.CheckCircle
                                                        else -> Icons.Rounded.Monitor
                                                    },
                                                    contentDescription = null,
                                                    modifier = Modifier.size(30.dp),
                                                )
                                            }
                                        }
                                        Surface(
                                            shape = CircleShape,
                                            color = statusContainer,
                                            contentColor = statusContent,
                                        ) {
                                            Text(
                                                text = status,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                            )
                                        }
                                        Text(
                                            text = "Pair your phone with Dekta on your computer by scanning the code shown in the desktop app. Your connection stays saved automatically after pairing.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    ConjoinedActionStack(
                                        modifier = Modifier.width(208.dp),
                                        items = buildList {
                                            add(
                                                DialogActionItem(
                                                    label = "Scan QR",
                                                    icon = Icons.Rounded.QrCodeScanner,
                                                    prominent = true,
                                                    onClick = pair,
                                                ),
                                            )
                                            if (deck.pairing != null) {
                                                add(
                                                    DialogActionItem(
                                                        label = "Forget PC",
                                                        icon = Icons.Rounded.LinkOff,
                                                        destructive = true,
                                                        onClick = { forgetHostId = deck.pairing.hostId },
                                                    ),
                                                )
                                            }
                                        },
                                    )
                                }
                                if (deck.hosts.isNotEmpty()) {
                                    SettingsGroup("Saved PCs") {
                                        Column(
                                            modifier = Modifier.padding(16.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            deck.hosts.forEach { host ->
                                                val active = host.pairing.hostId == deck.pairing?.hostId
                                                val subtitle = if (host.pairing.usbOnly) "USB" else host.pairing.addresses.firstOrNull() ?: "LAN"
                                                Surface(
                                                    onClick = { if (!active) model.selectHost(host.pairing.hostId) },
                                                    shape = MaterialTheme.shapes.medium,
                                                    color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                                    contentColor = if (active) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.fillMaxWidth(),
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                    ) {
                                                        Icon(Icons.Rounded.Computer, null)
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = host.displayName(),
                                                                style = MaterialTheme.typography.titleSmall,
                                                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                            )
                                                            Text(
                                                                text = if (active) "$subtitle · Active" else subtitle,
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = if (active) MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                                            )
                                                        }
                                                        IconButton(
                                                            onClick = {
                                                                renameHostId = host.pairing.hostId
                                                                renameText = host.displayName()
                                                            },
                                                        ) {
                                                            Icon(Icons.Rounded.Edit, "Rename PC")
                                                        }
                                                        IconButton(onClick = { forgetHostId = host.pairing.hostId }) {
                                                            Icon(Icons.Rounded.DeleteOutline, "Forget PC")
                                                        }
                                                    }
                                                }
                                            }
                                        }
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
            title = "Replace deck?",
            dismiss = { confirmImport = false },
            icon = { Icon(Icons.Rounded.FileDownload, null, tint = MaterialTheme.colorScheme.primary) },
            sideActions = {
                val exit = rememberDialogExit()
                ConjoinedActionStack(
                    items = listOf(
                        DialogActionItem(
                            label = "Choose file",
                            icon = Icons.Rounded.FolderOpen,
                            prominent = true,
                            onClick = {
                                exit {
                                    confirmImport = false
                                    import.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                                }
                            },
                        ),
                        DialogActionItem(
                            label = "Cancel",
                            icon = Icons.Rounded.Close,
                            onClick = { exit { confirmImport = false } },
                        ),
                    ),
                )
            },
        ) {
            Text(
                text = "Importing a JSON file replaces all existing profiles on this device.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    val targetForgetHost = forgetHostId?.let { id -> deck.hosts.firstOrNull { it.pairing.hostId == id } }
    if (forgetHostId != null) {
        DektaDialog(
            title = "Forget ${targetForgetHost?.displayName() ?: "paired PC"}?",
            dismiss = { forgetHostId = null },
            icon = { Icon(Icons.Rounded.LinkOff, null, tint = MaterialTheme.colorScheme.error) },
            sideActions = {
                val exit = rememberDialogExit()
                ConjoinedActionStack(
                    items = listOf(
                        DialogActionItem(
                            label = "Forget PC",
                            icon = Icons.Rounded.LinkOff,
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
                            icon = Icons.Rounded.Close,
                            onClick = { exit { forgetHostId = null } },
                        ),
                    ),
                )
            },
        ) {
            Text(
                text = "You will need to scan a new QR code from this PC to reconnect.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (renameHostId != null) {
        DektaDialog(
            title = "Rename PC",
            dismiss = { renameHostId = null },
            icon = { Icon(Icons.Rounded.Edit, null, tint = MaterialTheme.colorScheme.primary) },
            sideActions = {
                val exit = rememberDialogExit()
                ConjoinedActionStack(
                    items = listOf(
                        DialogActionItem(
                            label = "Save",
                            icon = Icons.Rounded.Check,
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
                            icon = Icons.Rounded.Close,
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
