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
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

internal fun Modifier.fadingScrollEdges(state: ScrollState, surface: Color, horizontal: Boolean = false) =
    drawWithCache {
        val length = 16.dp.toPx().coerceAtMost((if (horizontal) size.width else size.height) / 2)
        val rtl = horizontal && layoutDirection == LayoutDirection.Rtl
        val transparent = surface.copy(alpha = 0f)
        val start = if (horizontal) Brush.horizontalGradient(listOf(surface, transparent), 0f, length)
            else Brush.verticalGradient(listOf(surface, transparent), 0f, length)
        val end = if (horizontal) Brush.horizontalGradient(listOf(transparent, surface), size.width - length, size.width)
            else Brush.verticalGradient(listOf(transparent, surface), size.height - length, size.height)
        val strip = if (horizontal) Size(length, size.height) else Size(size.width, length)
        val endOffset = if (horizontal) Offset(size.width - length, 0f) else Offset(0f, size.height - length)
        onDrawWithContent {
            drawContent()
            if (length > 0f) {
                val before = if (state.canScrollBackward) (state.value / length).coerceIn(0f, 1f) else 0f
                val after = if (state.canScrollForward) ((state.maxValue - state.value) / length).coerceIn(0f, 1f) else 0f
                val startAlpha = if (rtl) after else before
                val endAlpha = if (rtl) before else after
                if (startAlpha > 0f) drawRect(start, size = strip, alpha = startAlpha)
                if (endAlpha > 0f) drawRect(end, topLeft = endOffset, size = strip, alpha = endAlpha)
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
    pagesOnLevel: List<Page> = emptyList(),
    onMoveOrCopyToPage: ((String, Boolean) -> Unit)? = null,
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
        if ((kind == TileKind.Fader || kind == TileKind.Knob) && action.type !in setOf(ActionType.Volume, ActionType.AppVolume, ActionType.MicVolume, ActionType.Brightness)) {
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
                            if (!isNew) {
                                Text(
                                    text = "${tile.kind.label} · ${tile.cols} × ${tile.rows}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = previewPalette.onContainer.copy(alpha = 0.78f),
                                )
                            }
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
                        if (onMoveOrCopyToPage != null && pagesOnLevel.isNotEmpty()) {
                            var targetPage by remember(pagesOnLevel) { mutableStateOf(pagesOnLevel.first()) }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                            Text(
                                text = "Page placement",
                                color = LocalDektaColors.current.onSurfaceVariant,
                                style = DektaText.sectionLabel,
                            )
                            DektaDropdown(
                                label = "Target page",
                                values = pagesOnLevel,
                                name = Page::name,
                                selected = targetPage,
                                modifier = Modifier.fillMaxWidth(),
                                onSelect = { targetPage = it },
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = { onMoveOrCopyToPage(targetPage.id, false) },
                                    shape = RoundedCornerShape(DektaRadii.control),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("Copy to page", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Button(
                                    onClick = { onMoveOrCopyToPage(targetPage.id, true) },
                                    shape = RoundedCornerShape(DektaRadii.control),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("Move to page", maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                                    val soleMount = disks.singleOrNull()?.mount
                                    val diskOptions = ((if (soleMount == null) listOf("") else emptyList()) + disks.map { it.mount } +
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
                                        selected = tile.disk.ifBlank { soleMount.orEmpty() },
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
                        if (onMoveOrCopyToPage != null && pagesOnLevel.isNotEmpty()) {
                            var targetPage by remember(pagesOnLevel) { mutableStateOf(pagesOnLevel.first()) }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                            Text(
                                text = "Page placement",
                                color = LocalDektaColors.current.onSurfaceVariant,
                                style = DektaText.sectionLabel,
                            )
                            DektaDropdown(
                                label = "Target page",
                                values = pagesOnLevel,
                                name = Page::name,
                                selected = targetPage,
                                modifier = Modifier.fillMaxWidth(),
                                onSelect = { targetPage = it },
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedButton(
                                    onClick = { onMoveOrCopyToPage(targetPage.id, false) },
                                    shape = RoundedCornerShape(DektaRadii.control),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("Copy to page", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Button(
                                    onClick = { onMoveOrCopyToPage(targetPage.id, true) },
                                    shape = RoundedCornerShape(DektaRadii.control),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    Text("Move to page", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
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
