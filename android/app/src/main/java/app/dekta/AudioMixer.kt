package app.dekta

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.VolumeOff
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun AudioMixerDialog(connection: Connection, online: Boolean, dismiss: () -> Unit) {
    val audio by connection.audio.collectAsStateWithLifecycle()
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        AudioMixerScreen(
            audio = audio,
            online = online,
            dismiss = dismiss,
            onSlide = connection::slider,
            onPress = { id, action -> connection.press(id, action) },
        )
    }
}

@Composable
internal fun AudioMixerScreen(
    audio: Event.State,
    online: Boolean,
    dismiss: () -> Unit,
    onSlide: (String, Action, Float, Boolean) -> Unit,
    onPress: (String, Action) -> Unit,
) {
    val enabled = online && !audio.paused
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = Spacing.lg),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 1060.dp).fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconAction(Icons.AutoMirrored.Outlined.ArrowBack, "Close audio mixer", dismiss)
                    Text("Audio mixer", style = DektaText.pageTitle)
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    if (maxWidth >= 560.dp) {
                        val stretchHardware = maxHeight >= 280.dp
                        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                            MixerHardware(
                                audio, enabled, stacked = true, onSlide, onPress,
                                expanded = stretchHardware,
                                modifier = Modifier.width(222.dp).fillMaxHeight().padding(bottom = Spacing.sm)
                                    .then(if (stretchHardware) Modifier else Modifier.verticalScroll(rememberScrollState())),
                            )
                            MixerApplications(audio.apps, online, enabled, onSlide, onPress, Modifier.weight(1f))
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                            MixerHardware(audio, enabled, stacked = false, onSlide, onPress)
                            MixerApplications(audio.apps, online, enabled, onSlide, onPress, Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MixerHardware(
    audio: Event.State,
    enabled: Boolean,
    stacked: Boolean,
    onSlide: (String, Action, Float, Boolean) -> Unit,
    onPress: (String, Action) -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean = false,
) {
    @Composable
    fun Master(cardModifier: Modifier) {
        MixerChannel(
            label = "Master",
            icon = if (audio.muted == true) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
            level = audio.volume,
            muted = audio.muted == true,
            enabled = enabled,
            modifier = cardModifier,
            expanded = expanded,
            onLevelChange = { value, final -> onSlide("mixer-master", Action.Volume(VolumeOperation.Set), value, final) },
            onToggleMute = { onPress("mixer-master-mute", Action.Volume(VolumeOperation.Mute)) },
        ) {
            MixerDevicePicker("Output", audio.outputs, audio.outputId, enabled) { device ->
                onPress("mixer-out", Action.Output(device.id))
            }
        }
    }
    @Composable
    fun Microphone(cardModifier: Modifier) {
        MixerChannel(
            label = "Microphone",
            icon = if (audio.micMuted == true) Icons.Outlined.MicOff else Icons.Outlined.Mic,
            level = audio.micVolume,
            muted = audio.micMuted == true,
            enabled = enabled,
            modifier = cardModifier,
            expanded = expanded,
            onLevelChange = { value, final -> onSlide("mixer-mic", Action.MicVolume(VolumeOperation.Set), value, final) },
            onToggleMute = { onPress("mixer-mic-mute", Action.MicMute()) },
        ) {
            MixerDevicePicker("Input", audio.inputs, audio.inputId, enabled) { device ->
                onPress("mixer-in", Action.Input(device.id))
            }
        }
    }
    if (stacked) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            val card = if (expanded) Modifier.weight(1f).fillMaxWidth() else Modifier.fillMaxWidth()
            Master(card)
            Microphone(card)
        }
    } else {
        Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Master(Modifier.weight(1f))
            Microphone(Modifier.weight(1f))
        }
    }
}

@Composable
private fun MixerApplications(
    apps: List<AppAudio>,
    online: Boolean,
    enabled: Boolean,
    onSlide: (String, Action, Float, Boolean) -> Unit,
    onPress: (String, Action) -> Unit,
    modifier: Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Text(
            "Applications",
            style = DektaText.sectionLabel,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val status = when {
            !online -> "Connect to your PC to control its audio."
            !enabled -> "PC controls are paused."
            apps.isEmpty() -> "No active audio apps."
            else -> null
        }
        if (status != null) {
            Text(status, style = DektaText.supporting, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (apps.isEmpty()) return@Column
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val fit = ((maxWidth + Spacing.sm) / (150.dp + Spacing.sm)).toInt().coerceIn(1, 3)
            val columns = minOf(fit, apps.size.coerceAtLeast(2))
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                contentPadding = PaddingValues(bottom = Spacing.md),
            ) {
                items(apps, key = { it.app }) { app ->
                    MixerChannel(
                        label = app.app,
                        icon = if (app.muted) Icons.AutoMirrored.Outlined.VolumeOff else Icons.AutoMirrored.Outlined.VolumeUp,
                        level = app.volume,
                        muted = app.muted,
                        enabled = enabled,
                        onLevelChange = { value, final ->
                            onSlide("mixer-app-${app.app}", Action.AppVolume(app.app, VolumeOperation.Set), value, final)
                        },
                        onToggleMute = {
                            onPress("mixer-app-mute-${app.app}", Action.AppVolume(app.app, VolumeOperation.Mute))
                        },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MixerChannel(
    label: String,
    icon: ImageVector,
    level: Float?,
    muted: Boolean,
    enabled: Boolean,
    onLevelChange: (Float, Boolean) -> Unit,
    onToggleMute: () -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean = false,
    device: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    var preview by remember(label) { mutableFloatStateOf(0f) }
    var dragging by remember(label) { mutableStateOf(false) }
    var submitted by remember(label) { mutableStateOf<Float?>(null) }
    LaunchedEffect(level, submitted, enabled) {
        val target = submitted
        if (!enabled) {
            dragging = false
            submitted = null
        } else if (target != null) {
            if (level == null || abs(level - target) > 0.008f) delay(650)
            submitted = null
        }
    }
    val displayed = (if (dragging) preview else submitted ?: level)?.coerceIn(0f, 1f)
    val sliderColors = SliderDefaults.colors(
        thumbColor = colors.primary,
        activeTrackColor = colors.primary,
        inactiveTrackColor = colors.surfaceContainerHighest,
        disabledInactiveTrackColor = colors.surfaceContainerHighest,
    )
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainer,
    ) {
        Column(Modifier.padding(start = Spacing.md, end = Spacing.sm, bottom = Spacing.xs)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    label,
                    Modifier.weight(1f),
                    style = DektaText.supporting,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (muted) "Muted" else displayed?.let { "${(it * 100).roundToInt()}%" } ?: "—",
                    style = DektaText.caption.copy(fontFeatureSettings = "tnum"),
                    color = if (muted) colors.error else colors.onSurfaceVariant,
                )
                IconButton(onClick = onToggleMute, enabled = enabled) {
                    Icon(
                        icon,
                        contentDescription = if (muted) "Unmute $label" else "Mute $label",
                        modifier = Modifier.size(18.dp),
                        tint = if (enabled && muted) colors.error else LocalContentColor.current,
                    )
                }
            }
            Box(
                modifier = if (expanded) Modifier.weight(1f) else Modifier,
                contentAlignment = Alignment.Center,
            ) {
                Slider(
                    value = displayed ?: 0f,
                    onValueChange = { value ->
                        dragging = true
                        preview = value
                        onLevelChange(value, false)
                    },
                    onValueChangeFinished = {
                        if (dragging) {
                            dragging = false
                            submitted = preview
                            onLevelChange(preview, true)
                        }
                    },
                    enabled = enabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                        .padding(end = Spacing.xs)
                        .semantics { contentDescription = "$label volume" },
                    colors = sliderColors,
                    thumb = {
                        Box(
                            Modifier.size(12.dp, 20.dp).background(
                                if (enabled) sliderColors.thumbColor else sliderColors.disabledThumbColor,
                                CircleShape,
                            ),
                        )
                    },
                    track = { state ->
                        SliderDefaults.Track(
                            sliderState = state,
                            modifier = Modifier.height(6.dp),
                            enabled = enabled,
                            colors = sliderColors,
                            thumbTrackGapSize = 2.dp,
                            drawStopIndicator = null,
                        )
                    },
                )
            }
            device()
        }
    }
}

@Composable
private fun MixerDevicePicker(
    label: String,
    devices: List<OutputDevice>,
    selectedId: String?,
    enabled: Boolean,
    onSelect: (OutputDevice) -> Unit,
) {
    if (devices.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) { if (!enabled) expanded = false }
    val name = devices.firstOrNull { it.id == selectedId }?.name ?: "Select ${label.lowercase()}"
    Box(Modifier.fillMaxWidth().padding(end = Spacing.sm)) {
        TextButton(
            onClick = { expanded = true },
            enabled = enabled,
            modifier = Modifier.fillMaxWidth().height(40.dp)
                .semantics { contentDescription = "$label device, $name" },
            contentPadding = PaddingValues(horizontal = Spacing.xs),
        ) {
            Text(
                name,
                Modifier.weight(1f),
                style = DektaText.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.Outlined.ArrowDropDown, null, Modifier.size(18.dp))
        }
        DropdownMenu(
            expanded = expanded && enabled,
            onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(max = 280.dp),
        ) {
            devices.forEach { device ->
                DropdownMenuItem(
                    text = { Text(device.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    trailingIcon = if (device.id == selectedId) {
                        { Icon(Icons.Outlined.Check, "Selected") }
                    } else null,
                    onClick = {
                        expanded = false
                        onSelect(device)
                    },
                )
            }
        }
    }
}
