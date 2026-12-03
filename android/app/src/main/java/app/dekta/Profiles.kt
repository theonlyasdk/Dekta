package app.dekta

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun ProfilePicker(
    profiles: List<Profile>,
    selected: String,
    foreground: String,
    dismiss: () -> Unit,
    select: (String) -> Unit,
    save: (Profile) -> Unit,
    delete: (String) -> Unit,
) {
    var editor by remember { mutableStateOf<Profile?>(null) }
    val active = profiles.firstOrNull { it.id == selected } ?: profiles.first()

    AeroDialog("Profiles", dismiss, wide = true, scrollContent = false, actions = {
        if (profiles.size < 32) {
            Control("New profile", tint = Aqua) { editor = Profile(name = "") }
        }
        Spacer(Modifier.weight(1f))
        DialogAction("Close", onClick = dismiss)
    }) {
        val exit = dialogExit()
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val split = maxWidth >= 430.dp
            val railHeight = maxHeight.coerceAtMost(250.dp).coerceAtLeast(54.dp)
            @Composable fun ProfilesList(modifier: Modifier) {
                Column(modifier.deckScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    profiles.forEachIndexed { index, profile ->
                        val chosen = profile.id == selected
                        val tint = profile.pages.firstOrNull()?.tiles?.firstOrNull()?.tint?.color
                            ?: Tint.entries[index % Tint.entries.size].color
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp))
                            .background(if (chosen) tint.copy(alpha = .10f) else Color.Transparent),
                            verticalAlignment = Alignment.CenterVertically) {
                            Row(Modifier.weight(1f).heightIn(min = 52.dp)
                                .clickable(role = Role.Button) { exit { select(profile.id) } }
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(34.dp).background(tint.copy(alpha = .16f), RoundedCornerShape(10.dp)),
                                    contentAlignment = Alignment.Center) {
                                    Icon(if (profile.app.isBlank()) Icons.Rounded.Dashboard else Icons.Rounded.Window,
                                        null, Modifier.size(17.dp), tint = tint)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(profile.name, color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                                        letterSpacing = 0.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (profile.app.isNotBlank()) Text(profile.app, color = SoftInk,
                                        fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (chosen) Box(Modifier.size(6.dp).background(tint, CircleShape))
                            }
                            ToolbarIcon(Icons.Rounded.MoreHoriz, "Edit " + profile.name) { editor = profile }
                        }
                    }
                }
            }

            if (split) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                ProfilesList(Modifier.weight(.9f).heightIn(max = railHeight))
                ProfilePreview(active, Modifier.weight(1.1f).heightIn(max = railHeight))
            } else ProfilesList(Modifier.fillMaxWidth().heightIn(max = railHeight))
        }
    }

    editor?.let { original ->
        var label by remember(original.id) { mutableStateOf(original.name) }
        var app by remember(original.id) { mutableStateOf(original.app) }
        var confirmDelete by remember(original.id) { mutableStateOf(false) }
        AeroDialog(if (original.name.isBlank()) "New profile" else "Edit profile", { editor = null }, actions = {
            if (profiles.size > 1 && profiles.any { it.id == original.id }) {
                if (confirmDelete) DialogAction("Delete profile", tint = Tint.Red.color) { delete(original.id); editor = null }
                else Control("Delete", tint = Tint.Red.color) { confirmDelete = true }
            }
            DialogAction("Cancel") { editor = null }
            DialogAction("Save", enabled = label.isNotBlank(), tint = Aqua) {
                save(original.copy(name = label.trim(), app = app.trim().substringAfterLast('\\').substringAfterLast('/')))
                editor = null
            }
        }) {
            Field("Name", label, { label = it.take(32) }, Modifier.fillMaxWidth())
            Field("Windows app (.exe)", app, { app = it.take(260) }, Modifier.fillMaxWidth())
            if (foreground.isNotBlank()) Control("Use " + foreground) { app = foreground.take(260) }
        }
    }
}

@Composable
private fun ProfilePreview(profile: Profile, modifier: Modifier) {
    val first = profile.pages.firstOrNull()
    val tiles = first?.tiles.orEmpty().take(8)
    val tint = tiles.firstOrNull()?.tint?.color ?: Aqua
    Column(modifier
        .background(Brush.linearGradient(listOf(tint.copy(alpha = .17f), Midnight.copy(alpha = .86f))), RoundedCornerShape(19.dp))
        .padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text(profile.name, color = Ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-.4).sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (first != null) Text(first.name + if (profile.pages.size > 1) "  ·  " + profile.pages.size + " pages" else "",
            color = SoftInk, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val preview = tiles.ifEmpty { listOf(Tile(icon = TileIcon(Glyph.Plus))) }
        preview.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { tile ->
                    Box(Modifier.weight(1f).height(42.dp).gel(tile.tint.color, radius = 9f,
                        dim = tile.kind == TileKind.Toggle), contentAlignment = Alignment.Center) {
                        Icon(tile.icon.glyph.vector, null, Modifier.size(16.dp), tint = tile.tint.color)
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
