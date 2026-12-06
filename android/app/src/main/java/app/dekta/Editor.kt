package app.dekta

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

private enum class ActionType(val caption: String) {
    Hotkey("Hotkey"), Text("Text snippet"), Launch("Launch"), Media("Media"),
    Volume("Volume"), AppVolume("App volume"), Mic("Mic mute"), Output("Output"),
    Command("Command / script"), Window("Window"), Power("Power"), Sequence("Sequence"), Delay("Delay"),
}

private data class ActionForm(
    val type: ActionType = ActionType.Hotkey,
    val a: String = "",
    val b: String = "",
    val media: MediaOperation = MediaOperation.PlayPause,
    val volume: VolumeOperation = VolumeOperation.Mute,
    val window: WindowOperation = WindowOperation.Minimize,
    val power: PowerOperation = PowerOperation.Lock,
    val steps: List<Action> = emptyList(),
) {
    fun build(asFader: Boolean = false, nested: Boolean = false): Action? {
        val operation = if (asFader) VolumeOperation.Set else volume
        val level = b.trim().takeUnless { it.isEmpty() }?.toFloatOrNull()
        if (type in setOf(ActionType.Volume, ActionType.AppVolume) && b.isNotBlank() && level == null) return null
        val action = when (type) {
            ActionType.Hotkey -> Action.Hotkey(parseKeys(a) ?: return null)
            ActionType.Text -> Action.Text(a)
            ActionType.Launch -> Action.Launch(a.trim())
            ActionType.Media -> Action.Media(media)
            ActionType.Volume -> Action.Volume(operation, level)
            ActionType.AppVolume -> Action.AppVolume(a.trim(), operation, level)
            ActionType.Mic -> Action.MicMute
            ActionType.Output -> Action.Output(a.trim())
            ActionType.Command -> Action.Command(a.trim(), if (b.isEmpty()) emptyList() else b.lines())
            ActionType.Window -> Action.Window(window)
            ActionType.Power -> Action.Power(power)
            ActionType.Sequence -> Action.Sequence(steps)
            ActionType.Delay -> Action.Delay(a.toIntOrNull() ?: return null)
        }
        return action.takeIf { it.valid(nested) }
    }

    companion object {
        fun of(value: Action?): ActionForm = when (value) {
            is Action.Hotkey -> ActionForm(ActionType.Hotkey, formatKeys(value.keys))
            is Action.Text -> ActionForm(ActionType.Text, value.text)
            is Action.Launch -> ActionForm(ActionType.Launch, value.target)
            is Action.Media -> ActionForm(ActionType.Media, media = value.operation)
            is Action.Volume -> ActionForm(ActionType.Volume, b = value.value?.toString().orEmpty(), volume = value.operation)
            is Action.AppVolume -> ActionForm(ActionType.AppVolume, value.app, value.value?.toString().orEmpty(), volume = value.operation)
            Action.MicMute -> ActionForm(ActionType.Mic)
            is Action.Output -> ActionForm(ActionType.Output, value.device)
            is Action.Command -> ActionForm(ActionType.Command, value.program, value.args.joinToString("\n"))
            is Action.Window -> ActionForm(ActionType.Window, window = value.operation)
            is Action.Power -> ActionForm(ActionType.Power, power = value.operation)
            is Action.Sequence -> ActionForm(ActionType.Sequence, steps = value.steps)
            is Action.Delay -> ActionForm(ActionType.Delay, value.ms.toString())
            null -> ActionForm()
        }
    }
}

private val namedKeys = mapOf(
    "CTRL" to 0x11, "SHIFT" to 0x10, "ALT" to 0x12, "WIN" to 0x5B, "ENTER" to 0x0D,
    "ESC" to 0x1B, "TAB" to 0x09, "SPACE" to 0x20, "BACKSPACE" to 0x08, "DELETE" to 0x2E, "INSERT" to 0x2D,
    "LEFT" to 0x25, "UP" to 0x26, "RIGHT" to 0x27, "DOWN" to 0x28, "HOME" to 0x24, "END" to 0x23,
    "PAGEUP" to 0x21, "PAGEDOWN" to 0x22, "PLUS" to 0xBB, "MINUS" to 0xBD,
) + (1..24).associate { "F$it" to (0x6F + it) }

private fun parseKeys(value: String): List<Int>? =
    value.split('+').map { item ->
        val name = item.trim().uppercase()
        namedKeys[name] ?: when {
            name.startsWith("0X") -> name.drop(2).toIntOrNull(16)
            name.length == 1 && (name[0] in 'A'..'Z' || name[0] in '0'..'9') -> name[0].code
            else -> name.toIntOrNull()
        } ?: return null
    }

private fun formatKeys(keys: List<Int>): String =
    keys.joinToString(" + ") { code ->
        namedKeys.entries.firstOrNull { it.value == code }?.key
            ?: if (code in 0x30..0x39 || code in 0x41..0x5A) code.toChar().toString() else "0x" + code.toString(16)
    }

private fun <T : Enum<T>> T.caption() = when (name) {
    "PlayPause" -> "Play / Pause"
    else -> name.replace(Regex("([a-z])([A-Z])"), "$1 $2")
}

@Composable
private fun ActionFields(
    form: ActionForm,
    update: (ActionForm) -> Unit,
    audio: Event.State,
    fader: Boolean = false,
    nested: Boolean = false,
    label: String = "Action",
) {
    val choices = when {
        fader -> listOf(ActionType.Volume, ActionType.AppVolume)
        nested -> ActionType.entries.filterNot { it == ActionType.Sequence }
        else -> ActionType.entries.filterNot { it == ActionType.Delay }
    }
    Text(
        text = label,
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
    )
    DektaDropdown("Action", choices, { it.caption }, form.type.takeIf { it in choices }, Modifier.fillMaxWidth()) {
        if (form.type != it) update(ActionForm(type = it, volume = if (fader) VolumeOperation.Set else VolumeOperation.Mute))
    }
    when (form.type) {
        ActionType.Hotkey -> DektaTextField("Keys (Ctrl + A)", form.a, { update(form.copy(a = it.take(100))) }, Modifier.fillMaxWidth())
        ActionType.Text -> DektaTextField("Text", form.a, { update(form.copy(a = it.take(2048))) }, Modifier.fillMaxWidth(), lines = 2)
        ActionType.Launch -> DektaTextField("App, file or URL", form.a, { update(form.copy(a = it.take(2048))) }, Modifier.fillMaxWidth())
        ActionType.Media -> DektaDropdown("Media", MediaOperation.entries, { it.caption() }, form.media, Modifier.fillMaxWidth()) {
            update(form.copy(media = it))
        }
        ActionType.Volume, ActionType.AppVolume -> {
            if (form.type == ActionType.AppVolume) {
                DektaTextField("Windows app (.exe)", form.a, { update(form.copy(a = it.take(260))) }, Modifier.fillMaxWidth())
                if (audio.apps.isNotEmpty()) {
                    DektaDropdown("Active apps", audio.apps.map { it.app }, { it }, form.a.takeIf { it.isNotBlank() }, Modifier.fillMaxWidth()) {
                        update(form.copy(a = it))
                    }
                }
            }
            if (!fader) {
                DektaDropdown("Volume", VolumeOperation.entries, { it.caption() }, form.volume, Modifier.fillMaxWidth()) {
                    update(form.copy(volume = it))
                }
                if (form.volume != VolumeOperation.Mute) {
                    DektaTextField(
                        label = "Level (0–1)",
                        value = form.b,
                        onValueChange = { update(form.copy(b = it.take(12))) },
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                }
            }
        }
        ActionType.Output -> {
            if (audio.outputs.isNotEmpty()) {
                DektaDropdown("Output device", audio.outputs, { it.name }, audio.outputs.firstOrNull { it.id == form.a }, Modifier.fillMaxWidth()) {
                    update(form.copy(a = it.id))
                }
            }
            DektaTextField("Endpoint ID", form.a, { update(form.copy(a = it.take(512))) }, Modifier.fillMaxWidth())
        }
        ActionType.Command -> {
            DektaTextField("Program", form.a, { update(form.copy(a = it.take(2048))) }, Modifier.fillMaxWidth())
            DektaTextField("Arguments (one per line)", form.b, { update(form.copy(b = it)) }, Modifier.fillMaxWidth(), lines = 3)
        }
        ActionType.Window -> DektaDropdown("Window", WindowOperation.entries, { it.caption() }, form.window, Modifier.fillMaxWidth()) {
            update(form.copy(window = it))
        }
        ActionType.Power -> DektaDropdown("Power", PowerOperation.entries, { it.caption() }, form.power, Modifier.fillMaxWidth()) {
            update(form.copy(power = it))
        }
        ActionType.Sequence -> SequenceFields(form.steps, audio) { update(form.copy(steps = it)) }
        ActionType.Delay -> DektaTextField(
            label = "Delay (ms)",
            value = form.a,
            onValueChange = { update(form.copy(a = it.filter(Char::isDigit).take(5))) },
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        ActionType.Mic -> Unit
    }
}

@Composable
private fun SequenceFields(steps: List<Action>, audio: Event.State, change: (List<Action>) -> Unit) {
    var selected by remember { mutableStateOf<Int?>(null) }
    Column(
        modifier = Modifier.animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        steps.forEachIndexed { index, step ->
            val item = ActionForm.of(step)
            val (stepInteraction, stepScale) = rememberLiquidPress()
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        scaleX = stepScale.value
                        scaleY = stepScale.value
                    },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(interactionSource = stepInteraction, indication = ripple()) { selected = index }
                        .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (step is Action.Delay) "${item.a} ms" else item.type.caption,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    if (index > 0) {
                        IconButton(onClick = { change(steps.toMutableList().apply { add(index - 1, removeAt(index)) }) }) {
                            Icon(Icons.Rounded.ArrowUpward, "Move up")
                        }
                    }
                    IconButton(onClick = { change(steps.filterIndexed { i, _ -> i != index }) }) {
                        Icon(Icons.Rounded.Close, "Remove step")
                    }
                }
            }
        }
        if (steps.size < 32) {
            FilledTonalButton(onClick = { selected = steps.size }, shape = CircleShape) {
                Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Add step")
            }
        }
    }
    selected?.let { index ->
        var draft by remember(index) { mutableStateOf(ActionForm.of(steps.getOrNull(index))) }
        val value = draft.build(nested = true)
        DektaDialog(
            title = "Step",
            dismiss = { selected = null },
            actions = {
                val exit = rememberDialogExit()
                TextButton(onClick = { exit { selected = null } }) { Text("Cancel") }
                Button(
                    enabled = value != null,
                    onClick = {
                        exit {
                            if (value != null) change(steps.toMutableList().apply { if (index < size) set(index, value) else add(value) })
                            selected = null
                        }
                    },
                ) { Text("Save") }
            },
        ) {
            ActionFields(draft, { draft = it }, audio, nested = true)
        }
    }
}

@Composable
fun TilePresetScreen(
    paths: List<PagePath>,
    depth: Int,
    dismiss: () -> Unit,
    onSelectPreset: (TilePreset) -> Unit,
    onCustomizePreset: (TilePreset) -> Unit,
    onCustomTile: () -> Unit,
) {
    BackHandler(onBack = dismiss)
    val presets = remember(depth, paths) {
        TilePresets.all(depth = depth, defaultDestination = paths.firstOrNull()?.id)
    }
    val groups = remember(presets) { presets.groupBy { it.category } }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val (backInteraction, backScale) = rememberLiquidPress()
                Surface(
                    onClick = dismiss,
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
                Column {
                    Text(
                        text = "Add tile",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Choose a preset",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                val columns = if (maxWidth >= 540.dp) 2 else 1
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    groups.forEach { (category, items) ->
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = category,
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 4.dp),
                            )
                            items.chunked(columns).forEach { rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    rowItems.forEach { preset ->
                                        TilePresetCard(
                                            preset = preset,
                                            modifier = Modifier.weight(1f),
                                            onClick = { onSelectPreset(preset) },
                                            onCustomize = { onCustomizePreset(preset) },
                                        )
                                    }
                                    repeat(columns - rowItems.size) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                    )

                    val (customInteraction, customScale) = rememberLiquidPress()
                    Surface(
                        onClick = onCustomTile,
                        interactionSource = customInteraction,
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .graphicsLayer {
                                scaleX = customScale.value
                                scaleY = customScale.value
                            },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(40.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Add, null, Modifier.size(22.dp))
                                }
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = "Add custom tile",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = "Create a button, toggle, fader, or widget from scratch",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(Icons.Rounded.ChevronRight, null, Modifier.size(22.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TilePresetCard(
    preset: TilePreset,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onCustomize: () -> Unit,
) {
    val palette = preset.tile.tint.palette()
    val (interaction, scale) = rememberLiquidPress()
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(13.dp),
                color = palette.container,
                contentColor = palette.onContainer,
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    DeckIcon(preset.tile.icon, palette.onContainer, size = 20.dp)
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = preset.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ) {
                        Text(
                            text = "${preset.tile.cols}×${preset.tile.rows}",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                        )
                    }
                }
                Text(
                    text = preset.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onCustomize) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "Customize ${preset.name}",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
fun TileEditorScreen(
    initial: Tile?,
    isNew: Boolean = initial == null,
    paths: List<PagePath>,
    depth: Int,
    audio: Event.State,
    disks: List<Event.DiskInfo> = emptyList(),
    cornerRadiusDp: Int = 24,
    dismiss: () -> Unit,
    save: (Tile) -> Unit,
    delete: (() -> Unit)? = null,
    duplicate: (() -> Unit)? = null,
    openFolder: (() -> Unit)? = null,
) {
    BackHandler(onBack = dismiss)

    // Key the draft on the tile's identity, not its value: a live deck refresh hands
    // over a new Tile instance/value, which used to reset every unsaved edit mid-session.
    val base = remember(initial?.id) { initial ?: Tile() }
    var tile by remember(initial?.id) { mutableStateOf(base) }
    var action by remember(initial?.id) { mutableStateOf(ActionForm.of(base.action)) }
    var offAction by remember(initial?.id) { mutableStateOf(ActionForm.of(base.offAction)) }
    var hasOff by remember(initial?.id) { mutableStateOf(base.offAction != null) }
    val fader = tile.kind == TileKind.Fader || tile.kind == TileKind.Knob
    val actionable = fader || tile.kind == TileKind.Toggle || tile.kind == TileKind.Button
    val resolved = tile.copy(
        action = if (actionable) action.build(fader) else null,
        offAction = if (tile.kind == TileKind.Toggle && hasOff) offAction.build() else null,
        children = if (tile.kind == TileKind.Folder) tile.children else emptyList(),
    )
    val actionableSize = (resolved.action == null || WireJson.encodeToString<Request>(Request.Press(resolved.id, resolved.action)).encodeToByteArray().size <= 65_536) &&
        (resolved.offAction == null || WireJson.encodeToString<Request>(Request.Press(resolved.id, resolved.offAction)).encodeToByteArray().size <= 65_536)
    val labelError = tileLabelError(tile.label)
    val valid = resolved.valid() && actionableSize && labelError == null &&
        (!hasOff || tile.kind != TileKind.Toggle || resolved.offAction != null)

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var imageError by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val image = withContext(Dispatchers.IO) { loadIcon(context.contentResolver, uri) }
            if (image == null) imageError = true
            else {
                imageError = false
                tile = tile.copy(icon = tile.icon.copy(glyph = Glyph.Image, image = image))
            }
        }
    }

    fun selectKind(kind: TileKind) {
        tile = tile.copy(kind = kind, children = if (kind == TileKind.Folder) tile.children.ifEmpty { listOf(Page()) } else tile.children)
        if ((kind == TileKind.Fader || kind == TileKind.Knob) && action.type !in setOf(ActionType.Volume, ActionType.AppVolume)) {
            action = ActionForm(ActionType.Volume, volume = VolumeOperation.Set)
        }
        if (kind == TileKind.Page && tile.destination == null) tile = tile.copy(destination = paths.firstOrNull()?.id)
    }

    val motion = rememberMotionEnabled()

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Top Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val (backInteraction, backScale) = rememberLiquidPress()
                    Surface(
                        onClick = dismiss,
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
                    Text(
                        text = if (isNew) "Add tile" else "Edit tile",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }

                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Row(
                        modifier = Modifier
                            .height(48.dp)
                            .padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (delete != null) {
                            IconButton(
                                onClick = delete,
                                colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            ) { Icon(Icons.Rounded.DeleteOutline, "Delete tile") }
                        }
                        if (duplicate != null) {
                            IconButton(onClick = duplicate) { Icon(Icons.Rounded.ContentCopy, "Duplicate tile") }
                        }
                        if (openFolder != null) {
                            FilledTonalIconButton(onClick = openFolder) { Icon(Icons.Rounded.FolderOpen, "Open folder") }
                        }
                        Button(
                            enabled = valid,
                            onClick = { if (valid) save(resolved) },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 20.dp),
                            // Makes the dump an explicit oracle: reads "invalid" while the title is blank.
                            modifier = Modifier
                                .height(36.dp)
                                .semantics { stateDescription = if (valid) "valid" else "invalid" },
                        ) {
                            // Dump-visible oracle: a plain text node uiautomator always reports.
                            Text(if (valid) "Save" else "Save (invalid)")
                        }
                    }
                }
            }

            @Composable
            fun PreviewCard() {
                val previewPalette = tile.tint.palette()
                Surface(
                    shape = RoundedCornerShape(cornerRadiusDp.coerceIn(6, 36).dp),
                    color = previewPalette.container,
                    contentColor = previewPalette.onContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        DeckIcon(tile.icon, previewPalette.onContainer)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = tile.label.ifBlank { tile.kind.label },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${tile.kind.label} · ${tile.cols} × ${tile.rows}",
                                style = MaterialTheme.typography.labelMedium,
                                color = previewPalette.onContainer.copy(alpha = 0.78f),
                            )
                        }
                    }
                }
            }

            @Composable
            fun AppearancePane(modifier: Modifier = Modifier) {
                Column(
                    modifier = modifier,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PreviewCard()
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Text(
                                text = "Appearance",
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                            DektaTextField("Label", tile.label, { tile = tile.copy(label = it.take(40)) }, Modifier.fillMaxWidth())
                            if (labelError != null) {
                                Text(
                                    text = labelError,
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                            DektaDropdown(
                                label = "Type",
                                values = TileKind.entries.filter { (it != TileKind.Folder || depth < 8) && (it != TileKind.Page || paths.isNotEmpty()) },
                                name = TileKind::label,
                                selected = tile.kind,
                                modifier = Modifier.fillMaxWidth(),
                                onSelect = ::selectKind,
                            )
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Tint.entries.forEach { tint ->
                                    val swatch = tint.palette()
                                    val selected = tint == tile.tint
                                    val scale by animateFloatAsState(
                                        targetValue = if (selected) 1.12f else 1f,
                                        animationSpec = if (motion) LiquidSpring else tween(0),
                                        label = "Swatch scale",
                                    )
                                    Surface(
                                        onClick = { tile = tile.copy(tint = tint) },
                                        shape = CircleShape,
                                        color = swatch.container,
                                        contentColor = swatch.onContainer,
                                        modifier = Modifier
                                            .size(38.dp)
                                            .graphicsLayer {
                                                scaleX = scale
                                                scaleY = scale
                                            }
                                            .semantics { contentDescription = tint.label },
                                    ) {
                                        if (selected) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = swatch.onContainer)
                                            }
                                        }
                                    }
                                }
                            }
                            DektaDropdown(
                                label = "Icon",
                                values = Glyph.entries,
                                name = Glyph::label,
                                selected = tile.icon.glyph,
                                modifier = Modifier.fillMaxWidth(),
                                leadingIcon = { glyph -> Icon(glyph.vector, null, Modifier.size(18.dp)) },
                            ) { glyph ->
                                if (glyph == Glyph.Image) picker.launch("image/*")
                                else tile = tile.copy(icon = tile.icon.copy(glyph = glyph))
                            }
                            if (tile.icon.glyph == Glyph.Emoji) {
                                DektaTextField("Emoji", tile.icon.emoji, { tile = tile.copy(icon = tile.icon.copy(emoji = it.take(24))) }, Modifier.fillMaxWidth())
                            }
                            if (tile.icon.glyph == Glyph.Image) {
                                FilledTonalButton(onClick = { picker.launch("image/*") }, modifier = Modifier.fillMaxWidth(), shape = CircleShape) {
                                    Icon(Icons.Rounded.Image, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Change image")
                                }
                            }
                            if (imageError) {
                                Text("Image unavailable", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Width", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                                    DektaSegmentedControl(
                                        options = (1..4).toList(),
                                        selected = tile.cols,
                                        label = { it.toString() },
                                        onSelect = { tile = tile.copy(cols = it) },
                                    )
                                }
                                Column(Modifier.weight(0.8f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Height", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                                    DektaSegmentedControl(
                                        options = (1..3).toList(),
                                        selected = tile.rows,
                                        label = { it.toString() },
                                        onSelect = { tile = tile.copy(rows = it) },
                                    )
                                }
                            }
                            if (tile.kind == TileKind.Fader) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Slider orientation", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                                    DektaSegmentedControl(
                                        options = listOf(true, false),
                                        selected = tile.vertical,
                                        label = { if (it) "Vertical" else "Horizontal" },
                                        icon = { if (it) Icons.Rounded.SwapVert else Icons.Rounded.SwapHoriz },
                                        onSelect = { tile = tile.copy(vertical = it) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            @Composable
            fun BehaviorPane(modifier: Modifier = Modifier) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        when {
                            actionable -> {
                                ActionFields(action, { action = it }, audio, fader, label = if (tile.kind == TileKind.Toggle) "On action" else "Action")
                                if (tile.kind == TileKind.Toggle) {
                                    DektaSwitchRow("Separate off action", hasOff, { hasOff = it }, horizontalPadding = 0.dp)
                                    if (hasOff) ActionFields(offAction, { offAction = it }, audio, label = "Off action")
                                }
                            }
                            tile.kind == TileKind.Meter -> {
                                Text(
                                    text = "System widget",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                DektaDropdown("Metric", Widget.entries, Widget::label, tile.widget, Modifier.fillMaxWidth()) {
                                    tile = tile.copy(widget = it, disk = if (it == Widget.Disk) tile.disk else "")
                                }
                                if (tile.widget == Widget.Disk) {
                                    val diskOptions = (listOf("") + disks.map { it.mount } +
                                        listOfNotNull(tile.disk.takeIf { it.isNotBlank() }))
                                        .distinctBy { it.uppercase() }
                                    DektaDropdown(
                                        label = "Disk",
                                        values = diskOptions,
                                        name = { mount ->
                                            if (mount.isBlank()) "All disks"
                                            else disks.firstOrNull { it.mount.equals(mount, true) }?.let { d ->
                                                if (d.name.isNotBlank()) "${d.mount} (${d.name})" else d.mount
                                            } ?: mount
                                        },
                                        selected = tile.disk,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        tile = tile.copy(disk = it)
                                    }
                                    if (disks.isEmpty()) {
                                        Text(
                                            text = "Connect your PC to pick a specific drive, or keep All disks.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            tile.kind == TileKind.Page -> {
                                Text(
                                    text = "Navigation",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                DektaDropdown("Destination", paths, PagePath::name, paths.firstOrNull { it.id == tile.destination }, Modifier.fillMaxWidth()) {
                                    tile = tile.copy(destination = it.id)
                                }
                            }
                            tile.kind == TileKind.Folder -> {
                                Text(
                                    text = "Folder",
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = "Folders hold nested pages of tiles. Open this folder to add and arrange tiles inside.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (openFolder != null) {
                                    FilledTonalButton(onClick = openFolder, shape = CircleShape) {
                                        Icon(Icons.Rounded.FolderOpen, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Open folder")
                                    }
                                }
                            }
                            else -> {
                                Text(
                                    text = tile.kind.label,
                                    color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = if (tile.kind == TileKind.Clock) {
                                        "Shows the current local time on your deck."
                                    } else {
                                        "Shows the active track title, artist, and album art from your PC, and taps toggle play or pause."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                if (maxWidth >= 560.dp) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        AppearancePane(
                            Modifier
                                .weight(0.46f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState()),
                        )
                        BehaviorPane(
                            Modifier
                                .weight(0.54f)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState()),
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        AppearancePane()
                        BehaviorPane()
                    }
                }
            }
        }
    }
}

private fun loadIcon(resolver: ContentResolver, uri: Uri): String? = runCatching {
    val bitmap = if (Build.VERSION.SDK_INT >= 28) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            val scale = (224f / maxOf(info.size.width, info.size.height)).coerceAtMost(1f)
            decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / sample > 224 || bounds.outHeight / sample > 224) sample *= 2
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            ?: error("Image unavailable")
    }
    ByteArrayOutputStream().use {
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        if (it.size() > 88_000) {
            it.reset()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 86, it)
        }
        Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP)
    }
}.getOrNull()
