package app.dekta

import android.animation.ValueAnimator
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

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

    DektaDialog(
        title = "Profiles",
        dismiss = dismiss,
        wide = true,
        scrollContent = false,
        actions = {
            val exit = rememberDialogExit()
            if (profiles.size < 32) {
                FilledTonalButton(onClick = { editor = Profile(name = "") }) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("New profile")
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { exit(dismiss) }) { Text("Close") }
        },
    ) {
        val exit = rememberDialogExit()
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val split = maxWidth >= 430.dp
            val railHeight = maxHeight.coerceAtMost(260.dp).coerceAtLeast(64.dp)

            @Composable
            fun ProfilesList(modifier: Modifier) {
                Column(
                    modifier = modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    profiles.forEachIndexed { index, profile ->
                        val chosen = profile.id == selected
                        val tint = profile.pages.firstOrNull()?.tiles?.firstOrNull()?.tint
                            ?: Tint.entries[index % Tint.entries.size]
                        val palette = tint.palette()
                        val (rowInteraction, rowScale) = rememberLiquidPress()
                        val rowBg by animateColorAsState(
                            targetValue = if (chosen) palette.container else MaterialTheme.colorScheme.surfaceContainerHighest,
                            animationSpec = tween(if (ValueAnimator.areAnimatorsEnabled()) 180 else 0),
                            label = "Profile bg",
                        )
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = rowBg,
                            contentColor = if (chosen) palette.onContainer else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    scaleX = rowScale.value
                                    scaleY = rowScale.value
                                },
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp)
                                    .clickable(
                                        interactionSource = rowInteraction,
                                        indication = ripple(),
                                        role = Role.Button,
                                    ) { exit { select(profile.id) } }
                                    .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (chosen) palette.accent.copy(alpha = 0.22f) else palette.container,
                                    contentColor = palette.onContainer,
                                    modifier = Modifier.size(36.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = if (profile.app.isBlank()) Icons.Rounded.Dashboard else Icons.Rounded.Window,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = profile.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (profile.app.isNotBlank()) {
                                        Text(
                                            text = profile.app,
                                            color = if (chosen) palette.onContainer.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (chosen) {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = "Active profile",
                                        tint = palette.accent,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                IconButton(onClick = { editor = profile }) {
                                    Icon(Icons.Rounded.MoreHoriz, "Edit " + profile.name)
                                }
                            }
                        }
                    }
                }
            }

            if (split) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    ProfilesList(Modifier.weight(0.95f).heightIn(max = railHeight))
                    ProfilePreview(active, Modifier.weight(1.05f).heightIn(max = railHeight))
                }
            } else {
                ProfilesList(Modifier.fillMaxWidth().heightIn(max = railHeight))
            }
        }
    }

    editor?.let { original ->
        var label by remember(original.id) { mutableStateOf(original.name) }
        var app by remember(original.id) { mutableStateOf(original.app) }
        var confirmDelete by remember(original.id) { mutableStateOf(false) }
        DektaDialog(
            title = if (original.name.isBlank()) "New profile" else "Edit profile",
            dismiss = { editor = null },
            actions = {
                val exit = rememberDialogExit()
                if (profiles.size > 1 && profiles.any { it.id == original.id }) {
                    TextButton(
                        onClick = {
                            if (confirmDelete) {
                                exit {
                                    delete(original.id)
                                    editor = null
                                }
                            } else confirmDelete = true
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) {
                        Text(if (confirmDelete) "Confirm delete" else "Delete")
                    }
                    Spacer(Modifier.weight(1f))
                }
                TextButton(onClick = { exit { editor = null } }) { Text("Cancel") }
                Button(
                    enabled = label.isNotBlank(),
                    onClick = {
                        exit {
                            save(original.copy(name = label.trim(), app = app.trim().substringAfterLast('\\').substringAfterLast('/')))
                            editor = null
                        }
                    },
                ) { Text("Save") }
            },
        ) {
            DektaTextField(
                label = "Name",
                value = label,
                onValueChange = { label = it.take(32) },
                modifier = Modifier.fillMaxWidth(),
            )
            DektaTextField(
                label = "Windows app (.exe)",
                value = app,
                onValueChange = { app = it.take(260) },
                modifier = Modifier.fillMaxWidth(),
            )
            if (foreground.isNotBlank()) {
                FilledTonalButton(
                    onClick = { app = foreground.take(260) },
                    shape = CircleShape,
                ) {
                    Icon(Icons.Rounded.Window, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Use $foreground")
                }
            }
        }
    }
}

@Composable
private fun ProfilePreview(profile: Profile, modifier: Modifier) {
    val first = profile.pages.firstOrNull()
    val tiles = first?.tiles.orEmpty().take(8)
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = profile.name,
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (first != null) {
                    Text(
                        text = first.name + if (profile.pages.size > 1) " · " + profile.pages.size + " pages" else "",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val preview = tiles.ifEmpty { listOf(Tile(icon = TileIcon(Glyph.Plus))) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                preview.chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { tile ->
                            val palette = tile.tint.palette()
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp),
                                shape = RoundedCornerShape(12.dp),
                                color = palette.container,
                                contentColor = palette.onContainer,
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(tile.icon.glyph.vector, null, Modifier.size(18.dp))
                                }
                            }
                        }
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}
