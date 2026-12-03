package app.dekta

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
    Text(label, color = SoftInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    Pick("Action", choices, { it.caption }, form.type.takeIf { it in choices }, Modifier.fillMaxWidth()) {
        if (form.type != it) update(ActionForm(type = it, volume = if (fader) VolumeOperation.Set else VolumeOperation.Mute))
    }
    when (form.type) {
        ActionType.Hotkey -> Field("Keys (Ctrl + A)", form.a, { update(form.copy(a = it.take(100))) }, Modifier.fillMaxWidth())
        ActionType.Text -> Field("Text", form.a, { update(form.copy(a = it.take(2048))) }, Modifier.fillMaxWidth(), lines = 2)
        ActionType.Launch -> Field("App, file or URL", form.a, { update(form.copy(a = it.take(2048))) }, Modifier.fillMaxWidth())
        ActionType.Media -> Pick("Media", MediaOperation.entries, { it.caption() }, form.media, Modifier.fillMaxWidth()) { update(form.copy(media = it)) }
        ActionType.Volume, ActionType.AppVolume -> {
            if (form.type == ActionType.AppVolume) {
                Field("Windows app (.exe)", form.a, { update(form.copy(a = it.take(260))) }, Modifier.fillMaxWidth())
                if (audio.apps.isNotEmpty()) Pick("Active apps", audio.apps.map { it.app }, { it }, form.a.takeIf { it.isNotBlank() }, Modifier.fillMaxWidth()) {
                    update(form.copy(a = it))
                }
            }
            if (!fader) {
                Pick("Volume", VolumeOperation.entries, { it.caption() }, form.volume, Modifier.fillMaxWidth()) { update(form.copy(volume = it)) }
                if (form.volume != VolumeOperation.Mute) Field("Level (0–1)", form.b, { update(form.copy(b = it.take(12))) },
                    Modifier.fillMaxWidth(), keyboard = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            }
        }
        ActionType.Output -> {
            if (audio.outputs.isNotEmpty()) Pick("Output device", audio.outputs, { it.name }, audio.outputs.firstOrNull { it.id == form.a }, Modifier.fillMaxWidth()) {
                update(form.copy(a = it.id))
            }
            Field("Endpoint ID", form.a, { update(form.copy(a = it.take(512))) }, Modifier.fillMaxWidth())
        }
        ActionType.Command -> {
            Field("Program", form.a, { update(form.copy(a = it.take(2048))) }, Modifier.fillMaxWidth())
            Field("Arguments (one per line)", form.b, { update(form.copy(b = it)) }, Modifier.fillMaxWidth(), lines = 3)
        }
        ActionType.Window -> Pick("Window", WindowOperation.entries, { it.caption() }, form.window, Modifier.fillMaxWidth()) { update(form.copy(window = it)) }
        ActionType.Power -> Pick("Power", PowerOperation.entries, { it.caption() }, form.power, Modifier.fillMaxWidth()) { update(form.copy(power = it)) }
        ActionType.Sequence -> SequenceFields(form.steps, audio) { update(form.copy(steps = it)) }
        ActionType.Delay -> Field("Delay (ms)", form.a, { update(form.copy(a = it.filter(Char::isDigit).take(5))) },
            Modifier.fillMaxWidth(), keyboard = KeyboardOptions(keyboardType = KeyboardType.Number))
        ActionType.Mic -> Unit
    }
}

@Composable
private fun SequenceFields(steps: List<Action>, audio: Event.State, change: (List<Action>) -> Unit) {
    var selected by remember { mutableStateOf<Int?>(null) }
    steps.forEachIndexed { index, step ->
        val item = ActionForm.of(step)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Control(if (step is Action.Delay) item.a + " ms" else item.type.caption, Modifier.weight(1f)) { selected = index }
            if (index > 0) IconControl(Icons.Rounded.ArrowUpward, "Move up") {
                change(steps.toMutableList().apply { add(index - 1, removeAt(index)) })
            }
            IconControl(Icons.Rounded.Close, "Remove step") { change(steps.filterIndexed { i, _ -> i != index }) }
        }
    }
    if (steps.size < 32) IconControl(Icons.Rounded.Add, "Add step", tint = Aqua) { selected = steps.size }
    selected?.let { index ->
        var draft by remember(index) { mutableStateOf(ActionForm.of(steps.getOrNull(index))) }
        val value = draft.build(nested = true)
        AeroDialog("Step", { selected = null }, actions = {
            DialogAction("Cancel") { selected = null }
            DialogAction("Save", enabled = value != null, tint = Aqua) {
                if (value != null) change(steps.toMutableList().apply { if (index < size) set(index, value) else add(value) })
                selected = null
            }
        }) { ActionFields(draft, { draft = it }, audio, nested = true) }
    }
}

@Composable
fun TileEditor(
    initial: Tile?,
    paths: List<PagePath>,
    depth: Int,
    audio: Event.State,
    dismiss: () -> Unit,
    save: (Tile) -> Unit,
    delete: (() -> Unit)? = null,
    duplicate: (() -> Unit)? = null,
    openFolder: (() -> Unit)? = null,
) {
    val base = remember(initial) { initial ?: Tile() }
    var tile by remember(base) { mutableStateOf(base) }
    var action by remember(base) { mutableStateOf(ActionForm.of(base.action)) }
    var offAction by remember(base) { mutableStateOf(ActionForm.of(base.offAction)) }
    var hasOff by remember(base) { mutableStateOf(base.offAction != null) }
    val fader = tile.kind == TileKind.Fader || tile.kind == TileKind.Knob
    val actionable = fader || tile.kind == TileKind.Toggle || tile.kind == TileKind.Button
    val resolved = tile.copy(
        action = if (actionable) action.build(fader) else null,
        offAction = if (tile.kind == TileKind.Toggle && hasOff) offAction.build() else null,
        children = if (tile.kind == TileKind.Folder) tile.children else emptyList(),
    )
    val actionableSize = (resolved.action == null || WireJson.encodeToString<Request>(Request.Press(resolved.id, resolved.action)).encodeToByteArray().size <= 65_536) &&
        (resolved.offAction == null || WireJson.encodeToString<Request>(Request.Press(resolved.id, resolved.offAction)).encodeToByteArray().size <= 65_536)
    val valid = resolved.valid() && actionableSize && (!hasOff || tile.kind != TileKind.Toggle || resolved.offAction != null)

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

    AeroDialog(if (initial == null) "Add tile" else "Edit tile", dismiss, wide = true, actions = {
        if (delete != null) IconControl(Icons.Rounded.DeleteOutline, "Delete tile", tint = Tint.Red.color, onClick = delete)
        if (duplicate != null) IconControl(Icons.Rounded.ContentCopy, "Duplicate tile", onClick = duplicate)
        if (openFolder != null) IconControl(Icons.Rounded.FolderOpen, "Open folder", onClick = openFolder)
        Spacer(Modifier.weight(1f))
        DialogAction("Cancel", onClick = dismiss)
        DialogAction("Save", enabled = valid, tint = Aqua) { if (valid) save(resolved) }
    }) {
        @Composable fun Identity() {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Field("Label", tile.label, { tile = tile.copy(label = it.take(40)) }, Modifier.weight(1f))
                DeckIcon(tile.icon, tile.tint.color)
            }
            Pick("Type", TileKind.entries.filter { (it != TileKind.Folder || depth < 8) && (it != TileKind.Page || paths.isNotEmpty()) },
                TileKind::label, tile.kind, Modifier.fillMaxWidth(), ::selectKind)
            Row(Modifier.fillMaxWidth().deckScroll(rememberScrollState(), horizontal = true), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Tint.entries.forEach { tint ->
                    Box(Modifier.size(36.dp).padding(3.dp).gel(tint.color, 11f, lit = tint == tile.tint)
                        .then(if (tint == tile.tint) Modifier.border(1.dp, Ink, CircleShape) else Modifier)
                        .semantics { contentDescription = tint.label }.clickable(role = Role.RadioButton) { tile = tile.copy(tint = tint) })
                }
            }
            Pick("Icon", Glyph.entries, Glyph::label, tile.icon.glyph, Modifier.fillMaxWidth()) { glyph ->
                if (glyph == Glyph.Image) picker.launch("image/*")
                else tile = tile.copy(icon = tile.icon.copy(glyph = glyph))
            }
            if (tile.icon.glyph == Glyph.Emoji) Field("Emoji", tile.icon.emoji, {
                tile = tile.copy(icon = tile.icon.copy(emoji = it.take(24)))
            }, Modifier.fillMaxWidth())
            if (tile.icon.glyph == Glyph.Image) Control("Change image", Modifier.fillMaxWidth()) { picker.launch("image/*") }
            if (imageError) Text("Image unavailable", color = Tint.Red.color, fontSize = 12.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pick("Width", (1..4).toList(), { "$it wide" }, tile.cols, Modifier.weight(1f)) { tile = tile.copy(cols = it) }
                Pick("Height", (1..3).toList(), { "$it tall" }, tile.rows, Modifier.weight(1f)) { tile = tile.copy(rows = it) }
            }
        }
        @Composable fun Behavior() {
            when {
                actionable -> {
                    ActionFields(action, { action = it }, audio, fader, label = if (tile.kind == TileKind.Toggle) "On action" else "Action")
                    if (tile.kind == TileKind.Toggle) {
                        Flip("Separate off action", hasOff) { hasOff = it }
                        if (hasOff) ActionFields(offAction, { offAction = it }, audio, label = "Off action")
                    }
                }
                tile.kind == TileKind.Meter -> Pick("Metric", Widget.entries, Widget::label, tile.widget, Modifier.fillMaxWidth()) {
                    tile = tile.copy(widget = it)
                }
                tile.kind == TileKind.Page -> Pick("Destination", paths, PagePath::name, paths.firstOrNull { it.id == tile.destination }, Modifier.fillMaxWidth()) {
                    tile = tile.copy(destination = it.id)
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth >= 490.dp) Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { Identity() }
                if (actionable || tile.kind in listOf(TileKind.Meter, TileKind.Page)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { Behavior() }
                }
            } else Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Identity(); Behavior() }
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
