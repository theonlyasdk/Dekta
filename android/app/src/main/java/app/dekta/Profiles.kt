package app.dekta

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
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
    duplicate: ((String) -> Unit)? = null,
    delete: (String) -> Unit,
) {
    BackHandler(onBack = dismiss)
    val tokens = LocalDektaColors.current
    var editor by remember { mutableStateOf<Profile?>(null) }
    var search by remember { mutableStateOf("") }
    val active = profiles.firstOrNull { it.id == selected } ?: profiles.first()
    val filteredProfiles = remember(profiles, search) {
        val q = search.trim()
        if (q.isBlank()) profiles
        else profiles.filter {
            it.name.contains(q, ignoreCase = true) || it.app.contains(q, ignoreCase = true)
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = tokens.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(horizontal = pageHorizontalPadding(), vertical = Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconAction(
                        icon = Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = "Back",
                        onClick = dismiss,
                    )
                    Text(
                        text = "Profiles",
                        style = DektaText.pageTitle,
                        color = tokens.onSurface,
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (profiles.size > 4) {
                        TextField(
                            value = search,
                            onValueChange = { search = it.take(32) },
                            placeholder = { Text("Search…", style = DektaText.supporting) },
                            leadingIcon = { Icon(Icons.Outlined.Search, null, tint = tokens.onSurfaceVariant, modifier = Modifier.size(18.dp)) },
                            singleLine = true,
                            shape = RoundedCornerShape(DektaRadii.control),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = tokens.surface,
                                unfocusedContainerColor = tokens.surface,
                                focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                                unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                            ),
                            modifier = Modifier.widthIn(min = 140.dp, max = 200.dp),
                        )
                    }
                    if (profiles.size < 32) {
                        Button(
                            onClick = { editor = Profile(name = "") },
                            shape = RoundedCornerShape(DektaRadii.control),
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            modifier = Modifier.height(40.dp),
                        ) {
                            Icon(Icons.Outlined.Add, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("New profile", style = DektaText.supporting)
                        }
                    }
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                val split = maxWidth >= 560.dp

                @Composable
                fun ProfilesList(modifier: Modifier) {
                    Column(
                        modifier = modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        filteredProfiles.forEachIndexed { index, profile ->
                            val chosen = profile.id == selected
                            val tint = profile.pages.firstOrNull()?.tiles?.firstOrNull()?.tint
                                ?: Tint.entries[index % Tint.entries.size]
                            val palette = tint.palette()
                            val (rowInteraction, rowScale) = rememberLiquidPress()
                            val rowBg by animateColorAsState(
                                targetValue = if (chosen) palette.container else MaterialTheme.colorScheme.surfaceContainerLow,
                                animationSpec = tween(if (ValueAnimator.areAnimatorsEnabled()) 180 else 0),
                                label = "Profile bg",
                            )
                            Surface(
                                shape = RoundedCornerShape(20.dp),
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
                                        .heightIn(min = 60.dp)
                                        .clickable(
                                            interactionSource = rowInteraction,
                                            indication = ripple(),
                                            role = Role.Button,
                                        ) { select(profile.id) }
                                        .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (chosen) palette.accent.copy(alpha = 0.22f) else palette.container,
                                        contentColor = palette.onContainer,
                                        modifier = Modifier.size(38.dp),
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
                    Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        ProfilesList(Modifier.weight(0.46f).fillMaxHeight())
                        ProfilePreview(
                            profile = active,
                            modifier = Modifier.weight(0.54f).fillMaxHeight(),
                            onEdit = { editor = active },
                        )
                    }
                } else {
                    ProfilesList(Modifier.fillMaxSize())
                }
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
                val isExisting = profiles.any { it.id == original.id }
                if (isExisting && duplicate != null && profiles.size < 32) {
                    TextButton(
                        onClick = {
                            exit {
                                duplicate(original.id)
                                editor = null
                            }
                        },
                    ) {
                        Text("Duplicate")
                    }
                }
                if (profiles.size > 1 && isExisting) {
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
private fun ProfilePreview(profile: Profile, modifier: Modifier, onEdit: () -> Unit) {
    val first = profile.pages.firstOrNull()
    val tiles = first?.tiles.orEmpty().take(12)
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
                FilledTonalButton(onClick = onEdit, shape = CircleShape) {
                    Icon(Icons.Rounded.Edit, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Edit")
                }
            }
            if (profile.app.isNotBlank()) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Window, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                        Text(
                            text = "Auto-switches on ${profile.app}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            val preview = tiles.ifEmpty { listOf(Tile(icon = TileIcon(Glyph.Plus))) }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                preview.chunked(4).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { tile ->
                            val palette = tile.tint.palette()
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(56.dp),
                                shape = RoundedCornerShape(14.dp),
                                color = palette.container,
                                contentColor = palette.onContainer,
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(tile.icon.glyph.vector, null, Modifier.size(20.dp))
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
