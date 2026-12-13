package app.dekta

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

internal enum class ActionType(val caption: String) {
    Hotkey("Hotkey"), Text("Text snippet"), Launch("Launch"), Media("Media"),
    Volume("Volume"), AppVolume("App volume"), Mic("Mic mute"), MicVolume("Mic volume"),
    Output("Output"), Input("Input"), Command("Command / script"), Window("Window"),
    Focus("Focus app"), Desktop("Virtual desktop"), Clipboard("Clipboard"),
    Brightness("Brightness"), Webhook("Webhook"), Power("Power"), Sequence("Sequence"), Delay("Delay"),
}

internal data class ActionForm(
    val type: ActionType = ActionType.Hotkey,
    val a: String = "",
    val b: String = "",
    val c: String = "",
    val media: MediaOperation = MediaOperation.PlayPause,
    val volume: VolumeOperation = VolumeOperation.Mute,
    val window: WindowOperation = WindowOperation.Minimize,
    val desktop: DesktopOperation = DesktopOperation.Next,
    val power: PowerOperation = PowerOperation.Lock,
    val webhookMethod: WebhookMethod = WebhookMethod.Get,
    val hold: Boolean = false,
    val steps: List<Action> = emptyList(),
) {
    fun build(asFader: Boolean = false, nested: Boolean = false): Action? {
        val operation = if (asFader) VolumeOperation.Set else volume
        val level = b.trim().takeUnless { it.isEmpty() }?.toFloatOrNull()
        if (type in setOf(ActionType.Volume, ActionType.AppVolume, ActionType.MicVolume, ActionType.Brightness) && b.isNotBlank() && level == null) return null
        val action = when (type) {
            ActionType.Hotkey -> Action.Hotkey(parseKeys(a) ?: return null, hold = hold && !nested)
            ActionType.Text -> Action.Text(a)
            ActionType.Launch -> Action.Launch(a.trim())
            ActionType.Media -> Action.Media(media)
            ActionType.Volume -> Action.Volume(operation, level)
            ActionType.AppVolume -> Action.AppVolume(a.trim(), operation, level)
            ActionType.Mic -> Action.MicMute(pushToTalk = hold && !nested)
            ActionType.MicVolume -> Action.MicVolume(operation, level)
            ActionType.Output -> Action.Output(a.trim())
            ActionType.Input -> Action.Input(a.trim())
            ActionType.Command -> Action.Command(
                program = a.trim(),
                args = if (b.isEmpty()) emptyList() else b.lines(),
                cwd = c.trim().takeUnless { it.isEmpty() },
            )
            ActionType.Window -> Action.Window(window)
            ActionType.Focus -> Action.Focus(a.trim())
            ActionType.Desktop -> Action.Desktop(desktop)
            ActionType.Clipboard -> Action.Clipboard(a)
            ActionType.Brightness -> Action.Brightness(operation, level)
            ActionType.Webhook -> Action.Webhook(a.trim(), webhookMethod)
            ActionType.Power -> Action.Power(power)
            ActionType.Sequence -> Action.Sequence(steps)
            ActionType.Delay -> Action.Delay(a.toIntOrNull() ?: return null)
        }
        return action.takeIf { it.valid(nested) }
    }

    companion object {
        fun of(value: Action?): ActionForm = when (value) {
            is Action.Hotkey -> ActionForm(ActionType.Hotkey, formatKeys(value.keys), hold = value.hold)
            is Action.Text -> ActionForm(ActionType.Text, value.text)
            is Action.Launch -> ActionForm(ActionType.Launch, value.target)
            is Action.Media -> ActionForm(ActionType.Media, media = value.operation)
            is Action.Volume -> ActionForm(ActionType.Volume, b = value.value?.toString().orEmpty(), volume = value.operation)
            is Action.AppVolume -> ActionForm(ActionType.AppVolume, value.app, value.value?.toString().orEmpty(), volume = value.operation)
            is Action.MicMute -> ActionForm(ActionType.Mic, hold = value.pushToTalk)
            is Action.MicVolume -> ActionForm(ActionType.MicVolume, b = value.value?.toString().orEmpty(), volume = value.operation)
            is Action.Output -> ActionForm(ActionType.Output, value.device)
            is Action.Input -> ActionForm(ActionType.Input, value.device)
            is Action.Command -> ActionForm(
                type = ActionType.Command,
                a = value.program,
                b = value.args.joinToString("\n"),
                c = value.cwd.orEmpty(),
            )
            is Action.Window -> ActionForm(ActionType.Window, window = value.operation)
            is Action.Focus -> ActionForm(ActionType.Focus, value.app)
            is Action.Desktop -> ActionForm(ActionType.Desktop, desktop = value.operation)
            is Action.Clipboard -> ActionForm(ActionType.Clipboard, value.text)
            is Action.Brightness -> ActionForm(ActionType.Brightness, b = value.value?.toString().orEmpty(), volume = value.operation)
            is Action.Webhook -> ActionForm(ActionType.Webhook, value.url, webhookMethod = value.method)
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

internal fun <T : Enum<T>> T.caption() = when (name) {
    "PlayPause" -> "Play / Pause"
    else -> name.replace(Regex("([a-z])([A-Z])"), "$1 $2")
}

@Composable
internal fun ActionFields(
    form: ActionForm,
    update: (ActionForm) -> Unit,
    audio: Event.State,
    fader: Boolean = false,
    nested: Boolean = false,
    label: String = "Action",
) {
    val choices = when {
        fader -> listOf(ActionType.Volume, ActionType.AppVolume, ActionType.MicVolume, ActionType.Brightness)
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
        if (form.type != it) {
            val defaultOp = when {
                fader -> VolumeOperation.Set
                it == ActionType.Brightness -> VolumeOperation.Up
                else -> VolumeOperation.Mute
            }
            update(ActionForm(type = it, volume = defaultOp))
        }
    }
    when (form.type) {
        ActionType.Hotkey -> {
            DektaTextField("Keys (Ctrl + A)", form.a, { update(form.copy(a = it.take(100))) }, Modifier.fillMaxWidth())
            if (!nested) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Hold while pressed", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = form.hold, onCheckedChange = { update(form.copy(hold = it)) })
                }
            }
        }
        ActionType.Text -> DektaTextField("Text", form.a, { update(form.copy(a = it.take(2048))) }, Modifier.fillMaxWidth(), lines = 2)
        ActionType.Launch -> DektaTextField("App, file or URL", form.a, { update(form.copy(a = it.take(2048))) }, Modifier.fillMaxWidth())
        ActionType.Media -> DektaDropdown("Media", MediaOperation.entries, { it.caption() }, form.media, Modifier.fillMaxWidth()) {
            update(form.copy(media = it))
        }
        ActionType.Volume, ActionType.AppVolume, ActionType.MicVolume, ActionType.Brightness -> {
            if (form.type == ActionType.AppVolume) {
                DektaTextField("Windows app (.exe)", form.a, { update(form.copy(a = it.take(260))) }, Modifier.fillMaxWidth())
                if (audio.apps.isNotEmpty()) {
                    DektaDropdown("Active apps", audio.apps.map { it.app }, { it }, form.a.takeIf { it.isNotBlank() }, Modifier.fillMaxWidth()) {
                        update(form.copy(a = it))
                    }
                }
            }
            if (!fader) {
                val ops = if (form.type == ActionType.Brightness) {
                    VolumeOperation.entries.filterNot { it == VolumeOperation.Mute }
                } else {
                    VolumeOperation.entries
                }
                val opLabel = if (form.type == ActionType.Brightness) "Brightness" else "Volume"
                DektaDropdown(opLabel, ops, { it.caption() }, form.volume.takeIf { it in ops } ?: ops.first(), Modifier.fillMaxWidth()) {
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
        ActionType.Input -> {
            if (audio.inputs.isNotEmpty()) {
                DektaDropdown("Input device", audio.inputs, { it.name }, audio.inputs.firstOrNull { it.id == form.a }, Modifier.fillMaxWidth()) {
                    update(form.copy(a = it.id))
                }
            }
            DektaTextField("Endpoint ID", form.a, { update(form.copy(a = it.take(512))) }, Modifier.fillMaxWidth())
        }
        ActionType.Command -> {
            DektaTextField("Program", form.a, { update(form.copy(a = it.take(2048))) }, Modifier.fillMaxWidth())
            DektaTextField("Arguments (one per line)", form.b, { update(form.copy(b = it)) }, Modifier.fillMaxWidth(), lines = 3)
            DektaTextField("Working directory (optional)", form.c, { update(form.copy(c = it.take(2048))) }, Modifier.fillMaxWidth())
        }
        ActionType.Window -> DektaDropdown("Window", WindowOperation.entries, { it.caption() }, form.window, Modifier.fillMaxWidth()) {
            update(form.copy(window = it))
        }
        ActionType.Focus -> {
            DektaTextField("Windows app (.exe)", form.a, { update(form.copy(a = it.take(260))) }, Modifier.fillMaxWidth())
            if (audio.apps.isNotEmpty()) {
                DektaDropdown("Active apps", audio.apps.map { it.app }, { it }, form.a.takeIf { it.isNotBlank() }, Modifier.fillMaxWidth()) {
                    update(form.copy(a = it))
                }
            }
        }
        ActionType.Desktop -> DektaDropdown("Desktop", DesktopOperation.entries, { it.caption() }, form.desktop, Modifier.fillMaxWidth()) {
            update(form.copy(desktop = it))
        }
        ActionType.Clipboard -> DektaTextField("Clipboard text", form.a, { update(form.copy(a = it.take(8192))) }, Modifier.fillMaxWidth(), lines = 3)
        ActionType.Webhook -> {
            DektaTextField("URL (http/https)", form.a, { update(form.copy(a = it.take(2048))) }, Modifier.fillMaxWidth())
            DektaDropdown("Method", WebhookMethod.entries, { it.name }, form.webhookMethod, Modifier.fillMaxWidth()) {
                update(form.copy(webhookMethod = it))
            }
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
        ActionType.Mic -> {
            if (!nested) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Push-to-talk", style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = form.hold, onCheckedChange = { update(form.copy(hold = it)) })
                }
            }
        }
    }
}

@Composable
internal fun SequenceFields(steps: List<Action>, audio: Event.State, change: (List<Action>) -> Unit) {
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
