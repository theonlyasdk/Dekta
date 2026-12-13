package app.dekta

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun PcConnectionDialog(
    link: Link,
    foreground: String,
    local: LocalDeck,
    dismiss: () -> Unit,
    onScan: () -> Unit,
    onRequestNetwork: () -> Unit,
    onRetry: () -> Unit,
    onSelectHost: (String) -> Unit,
) {
    val problem = link.problem
    val status = problem ?: when (link.status) {
        LinkStatus.Offline -> "Disconnected"
        LinkStatus.Connecting -> "Connecting"
        LinkStatus.Waiting -> "Approve on PC"
        LinkStatus.Online -> "Connected"
    }
    val statusIcon = when {
        problem != null -> Icons.Rounded.Warning
        link.status == LinkStatus.Online -> Icons.Rounded.CheckCircle
        link.status == LinkStatus.Waiting -> Icons.Rounded.HourglassTop
        link.status == LinkStatus.Connecting -> Icons.Rounded.Sync
        else -> Icons.Rounded.LinkOff
    }
    val statusPalette = (when {
        problem != null -> Tint.Red
        link.status == LinkStatus.Online -> Tint.Lime
        link.status == LinkStatus.Waiting -> Tint.Amber
        link.status == LinkStatus.Connecting -> Tint.Aqua
        else -> Tint.Red
    }).palette()
    Dialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .padding(horizontal = pageHorizontalPadding(), vertical = Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconAction(Icons.AutoMirrored.Outlined.ArrowBack, "Close PC connection", dismiss)
                    Text("PC connection", style = DektaText.pageTitle)
                }
                Column(
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxWidth()
                        .align(Alignment.CenterHorizontally)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = statusPalette.container,
                        contentColor = statusPalette.onContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(Spacing.lg),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                        ) {
                            Box(
                                Modifier.size(44.dp).background(statusPalette.onContainer.copy(alpha = 0.12f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(statusIcon, null, Modifier.size(24.dp))
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                                Text(status, style = DektaText.rowTitle)
                                if (link.status == LinkStatus.Online && foreground.isNotBlank()) {
                                    Text("Active window: $foreground", style = DektaText.caption)
                                }
                            }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        Button(onClick = onScan) {
                            Icon(Icons.Rounded.QrCodeScanner, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(Spacing.sm))
                            Text("Scan QR")
                        }
                        if (link.needsLanPermission) {
                            FilledTonalButton(onClick = onRequestNetwork) {
                                Icon(Icons.Outlined.Wifi, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(Spacing.sm))
                                Text("Allow LAN")
                            }
                        } else if (link.status != LinkStatus.Waiting && local.pairing != null) {
                            FilledTonalButton(onClick = onRetry) {
                                Icon(Icons.Outlined.Refresh, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(Spacing.sm))
                                Text("Reconnect")
                            }
                        }
                    }
                    if (local.hosts.isNotEmpty()) {
                        Text(
                            text = "Saved PCs",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            local.hosts.forEach { host ->
                                val active = host.pairing.hostId == local.pairing?.hostId
                                val subtitle = if (host.pairing.usbOnly) "USB" else host.pairing.addresses.firstOrNull() ?: "LAN"
                                Surface(
                                    onClick = { if (!active) onSelectHost(host.pairing.hostId) },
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
                                        Icon(Icons.Rounded.Computer, null, modifier = Modifier.size(18.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = host.displayName(),
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = subtitle,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (active) MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (active) {
                                            Icon(Icons.Rounded.Check, "Active", modifier = Modifier.size(18.dp))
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

@Composable
internal fun PageEditorDialog(
    current: Page,
    pages: List<Page>,
    dismiss: () -> Unit,
    onRename: (String) -> Unit,
    onDuplicate: () -> Unit,
    onMove: (Int) -> Unit,
    onDelete: () -> Unit,
) {
    var name by remember(current.id) { mutableStateOf(current.name) }
    var confirmDelete by remember(current.id) { mutableStateOf(false) }
    val nameError = pageNameError(name, pages, current.id)
    DektaDialog(
        title = "Edit page",
        dismiss = dismiss,
        sideActions = {
            val exit = rememberDialogExit()
            ConjoinedActionStack(
                items = buildList {
                    add(
                        DialogActionItem(
                            label = if (nameError == null) "Save" else "Save (invalid)",
                            icon = Icons.Rounded.Check,
                            prominent = true,
                            enabled = nameError == null,
                            onClick = {
                                if (nameError != null) return@DialogActionItem
                                exit { onRename(name.trim()) }
                            },
                        ),
                    )
                    if (pages.size < 32) {
                        add(
                            DialogActionItem(
                                label = "Duplicate",
                                icon = Icons.Outlined.ContentCopy,
                                onClick = { exit { onDuplicate() } },
                            ),
                        )
                    }
                    val pageIdx = pages.indexOfFirst { it.id == current.id }
                    if (pageIdx > 0) {
                        add(
                            DialogActionItem(
                                label = "Move earlier",
                                icon = Icons.Outlined.ArrowUpward,
                                onClick = { exit { onMove(-1) } },
                            ),
                        )
                    }
                    if (pageIdx >= 0 && pageIdx < pages.lastIndex) {
                        add(
                            DialogActionItem(
                                label = "Move later",
                                icon = Icons.Outlined.ArrowDownward,
                                onClick = { exit { onMove(+1) } },
                            ),
                        )
                    }
                    if (pages.size > 1) {
                        add(
                            DialogActionItem(
                                label = if (confirmDelete) "Confirm delete" else "Delete",
                                icon = Icons.Rounded.DeleteOutline,
                                destructive = true,
                                onClick = {
                                    if (confirmDelete) {
                                        exit { onDelete() }
                                    } else {
                                        confirmDelete = true
                                    }
                                },
                            ),
                        )
                    }
                    add(
                        DialogActionItem(
                            label = "Cancel",
                            icon = Icons.Rounded.Close,
                            onClick = { exit { dismiss() } },
                        ),
                    )
                },
            )
        },
    ) {
        DektaTextField(
            label = "Page name",
            value = name,
            onValueChange = { name = it.take(32) },
            modifier = Modifier.fillMaxWidth(),
        )
        if (nameError != null) {
            Text(
                text = nameError,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
internal fun PowerActionDialog(
    dismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    DektaDialog(
        title = "Confirm power action",
        dismiss = dismiss,
        icon = { Icon(Icons.Rounded.PowerSettingsNew, null, tint = MaterialTheme.colorScheme.error) },
        sideActions = {
            val exit = rememberDialogExit()
            ConjoinedActionStack(
                items = listOf(
                    DialogActionItem(
                        label = "Run",
                        icon = Icons.Rounded.PowerSettingsNew,
                        destructive = true,
                        onClick = { exit { onConfirm() } },
                    ),
                    DialogActionItem(
                        label = "Cancel",
                        icon = Icons.Rounded.Close,
                        onClick = { exit { dismiss() } },
                    ),
                ),
            )
        },
    ) {
        Text(
            text = "This action will lock or sleep your connected PC.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

internal fun collectReusableTiles(
    local: LocalDeck,
    profile: Profile,
    depth: Int,
    presetPaths: List<PagePath>,
): List<Tile> {
    val presetKeys = TilePresets.all(
        depth = depth,
        defaultDestination = presetPaths.firstOrNull()?.id,
    ).map { it.tile.kind to it.tile.label.trim().lowercase() }.toSet()
    val seen = HashSet<String>()
    return buildList {
        fun walk(pages: List<Page>, sameProfile: Boolean) {
            for (p in pages) {
                for (t in p.tiles) {
                    if (t.id == ADD_TILE || t.id == BACK_TILE) continue
                    if (t.kind == TileKind.Folder && depth >= 8) continue
                    if (t.kind == TileKind.Page && !sameProfile) continue
                    val key = "${t.kind}:${t.label.trim().lowercase()}:${t.action}:${t.widget}:${t.cols}x${t.rows}:${t.tint}"
                    val presetMatch = (t.kind to t.label.trim().lowercase()) in presetKeys &&
                        t.cols == 1 && t.rows == 1
                    if (!presetMatch && seen.add(key)) {
                        add(t)
                    }
                    if (t.kind == TileKind.Folder) walk(t.children, sameProfile)
                }
            }
        }
        walk(profile.pages, sameProfile = true)
        local.profiles.filterNot { it.id == profile.id }.forEach { other ->
            walk(other.pages, sameProfile = false)
        }
    }
}

internal fun Action.containsPower(): Boolean =
    this is Action.Power || (this is Action.Sequence && steps.any { it is Action.Power })
