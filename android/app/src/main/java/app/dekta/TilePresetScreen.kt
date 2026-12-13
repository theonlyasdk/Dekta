package app.dekta

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
fun TilePresetScreen(
    paths: List<PagePath>,
    depth: Int,
    connection: Connection,
    customTiles: List<Tile> = emptyList(),
    cornerRadiusDp: Int = 24,
    showLabels: Boolean = true,
    gapDp: Int = 12,
    dismiss: () -> Unit,
    onSelectPreset: (TilePreset) -> Unit,
    onCustomizePreset: (TilePreset) -> Unit,
    onSelectTile: (Tile) -> Unit = {},
    onCustomizeTile: (Tile) -> Unit = {},
    onCustomTile: () -> Unit,
) {
    BackHandler(onBack = dismiss)
    val tokens = LocalDektaColors.current
    val context = LocalContext.current
    val link by connection.link.collectAsStateWithLifecycle()
    val previewConnection = remember(context) { Connection.preview(context) }
    val widgetConnection = if (link.status == LinkStatus.Online) connection else previewConnection
    val presets = remember(depth, paths) {
        TilePresets.all(depth = depth, defaultDestination = paths.firstOrNull()?.id)
    }
    var query by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("All") }
    val allCategories = remember(presets, customTiles) {
        buildList {
            add("All")
            if (customTiles.isNotEmpty()) add("Your tiles")
            presets.map { it.category }.distinct().forEach { add(it) }
        }
    }
    LaunchedEffect(allCategories) {
        if (selectedCategory !in allCategories) selectedCategory = "All"
    }
    val trimmedQuery = query.trim()
    fun tileMatchesQuery(tile: Tile, q: String): Boolean =
        q.isBlank() ||
            tile.label.contains(q, ignoreCase = true) ||
            tile.kind.label.contains(q, ignoreCase = true) ||
            tile.widget.label.contains(q, ignoreCase = true)

    fun presetMatchesQuery(preset: TilePreset, q: String): Boolean =
        q.isBlank() ||
            preset.name.contains(q, ignoreCase = true) ||
            preset.detail.contains(q, ignoreCase = true) ||
            preset.tile.kind.label.contains(q, ignoreCase = true) ||
            preset.category.contains(q, ignoreCase = true)

    val matchingCustomTiles = remember(customTiles, trimmedQuery) {
        customTiles.filter { tileMatchesQuery(it, trimmedQuery) }
    }
    val matchingPresets = remember(presets, trimmedQuery) {
        presets.filter { presetMatchesQuery(it, trimmedQuery) }
    }
    val categoryCounts = remember(allCategories, matchingCustomTiles, matchingPresets) {
        val byCat = matchingPresets.groupingBy { it.category }.eachCount()
        allCategories.associateWith { cat ->
            when (cat) {
                "All" -> matchingCustomTiles.size + matchingPresets.size
                "Your tiles" -> matchingCustomTiles.size
                else -> byCat[cat] ?: 0
            }
        }
    }
    val filteredCustomTiles = remember(matchingCustomTiles, selectedCategory) {
        if (selectedCategory == "All" || selectedCategory == "Your tiles") matchingCustomTiles else emptyList()
    }
    val filteredGroups = remember(matchingPresets, selectedCategory) {
        matchingPresets
            .filter { selectedCategory == "All" || it.category == selectedCategory }
            .groupBy { it.category }
    }
    val pageNames = remember(paths) { paths.associate { it.id to it.name } }

    @Composable
    fun SearchInput(modifier: Modifier = Modifier) {
        Surface(
            shape = RoundedCornerShape(DektaRadii.control),
            color = tokens.surface,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            modifier = modifier.heightIn(min = 42.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.md, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = tokens.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = "Search tiles…",
                            style = DektaText.supporting,
                            color = tokens.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it.take(40) },
                        singleLine = true,
                        textStyle = DektaText.supporting.copy(color = tokens.onSurface),
                        cursorBrush = SolidColor(tokens.accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = { query = "" },
                        modifier = Modifier.size(24.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Clear search",
                            tint = tokens.onSurfaceVariant,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }

    @Composable
    fun CustomTileButton(compact: Boolean, modifier: Modifier = Modifier) {
        Surface(
            onClick = onCustomTile,
            shape = RoundedCornerShape(if (compact) DektaRadii.control else DektaRadii.card),
            color = tokens.accentContainer,
            contentColor = tokens.accent,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            modifier = modifier.fillMaxWidth(),
        ) {
            if (compact) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 42.dp)
                        .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.AddCircleOutline, null, tint = tokens.accent, modifier = Modifier.size(18.dp))
                    Text(
                        text = "Add custom tile",
                        style = DektaText.supporting,
                        fontWeight = FontWeight.Medium,
                        color = tokens.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.lg, vertical = Spacing.md),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.AddCircleOutline, null, tint = tokens.accent, modifier = Modifier.size(24.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "Add custom tile",
                            style = DektaText.rowTitle,
                            fontWeight = FontWeight.Medium,
                            color = tokens.onSurface,
                        )
                        Text(
                            text = "Create a button, toggle, fader, or widget from scratch",
                            style = DektaText.supporting,
                            color = tokens.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(Icons.Outlined.ChevronRight, null, tint = tokens.accent, modifier = Modifier.size(22.dp))
                }
            }
        }
    }

    @Composable
    fun TileGridContent(
        includeCustomBanner: Boolean,
        modifier: Modifier = Modifier,
    ) {
        BoxWithConstraints(modifier = modifier) {
            val gap = gapDp.coerceIn(6, 16).dp
            val columns = (maxWidth.value / 116f).toInt().coerceIn(2, 6)
            val cellWidth = (maxWidth - gap * (columns - 1)) / columns
            val cellHeight = (cellWidth * 0.82f).coerceIn(84.dp, 128.dp)
            val gridScroll = rememberScrollState()

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .fadingScrollEdges(gridScroll, tokens.background)
                    .verticalScroll(gridScroll)
                    .padding(bottom = Spacing.xl),
                verticalArrangement = Arrangement.spacedBy(Spacing.lg),
            ) {
                if (includeCustomBanner) {
                    CustomTileButton(compact = false)
                }

                if (filteredCustomTiles.isNotEmpty()) {
                    WidgetBentoSection(
                        title = "Your tiles",
                        tiles = filteredCustomTiles,
                        columns = columns,
                        cellWidth = cellWidth,
                        cellHeight = cellHeight,
                        gap = gap,
                        connection = widgetConnection,
                        showLabels = showLabels,
                        cornerRadiusDp = cornerRadiusDp,
                        pageNames = pageNames,
                        onSelect = { index -> onSelectTile(filteredCustomTiles[index]) },
                        onCustomize = { index -> onCustomizeTile(filteredCustomTiles[index]) },
                    )
                }

                filteredGroups.forEach { (category, items) ->
                    val tiles = remember(items) { items.map { it.tile } }
                    WidgetBentoSection(
                        title = category,
                        tiles = tiles,
                        columns = columns,
                        cellWidth = cellWidth,
                        cellHeight = cellHeight,
                        gap = gap,
                        connection = widgetConnection,
                        showLabels = showLabels,
                        cornerRadiusDp = cornerRadiusDp,
                        pageNames = pageNames,
                        onSelect = { index -> onSelectPreset(items[index]) },
                        onCustomize = { index -> onCustomizePreset(items[index]) },
                    )
                }

                if (filteredCustomTiles.isEmpty() && filteredGroups.isEmpty()) {
                    Text(
                        text = if (trimmedQuery.isNotEmpty()) "No matching tiles for \"$trimmedQuery\"" else "No tiles in $selectedCategory",
                        style = DektaText.supporting,
                        color = tokens.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = Spacing.lg),
                    )
                }
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = tokens.background,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(horizontal = pageHorizontalPadding(), vertical = Spacing.md),
        ) {
            if (maxWidth >= 560.dp) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
                ) {
                    Column(
                        modifier = Modifier
                            .width(212.dp)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconAction(
                                icon = Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = "Back",
                                onClick = dismiss,
                            )
                            Text(
                                text = "Add tile",
                                modifier = Modifier.weight(1f),
                                style = DektaText.pageTitle,
                                color = tokens.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        SearchInput(Modifier.fillMaxWidth())

                        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 36.dp) {
                            val categoryScroll = rememberScrollState()
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                                    .fadingScrollEdges(categoryScroll, tokens.background)
                                    .verticalScroll(categoryScroll),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                allCategories.forEach { cat ->
                                    val active = cat == selectedCategory
                                    val count = categoryCounts[cat] ?: 0
                                    val textColor = when {
                                        active -> tokens.accent
                                        count == 0 -> tokens.onSurfaceVariant.copy(alpha = 0.5f)
                                        else -> tokens.onSurfaceVariant
                                    }
                                    Surface(
                                        onClick = { selectedCategory = cat },
                                        shape = RoundedCornerShape(DektaRadii.control),
                                        color = if (active) tokens.accentContainer else Color.Transparent,
                                        tonalElevation = 0.dp,
                                        shadowElevation = 0.dp,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 36.dp)
                                                .padding(horizontal = Spacing.md, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = cat,
                                                style = DektaText.supporting,
                                                fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                                color = if (active) tokens.accent else if (count == 0) textColor else tokens.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            Text(
                                                text = count.toString(),
                                                style = DektaText.caption,
                                                color = textColor,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        CustomTileButton(compact = true)
                    }

                    TileGridContent(
                        includeCustomBanner = false,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(Spacing.md),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.md),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconAction(
                            icon = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back",
                            onClick = dismiss,
                        )
                        Text(
                            text = "Add tile",
                            modifier = Modifier.weight(1f),
                            style = DektaText.pageTitle,
                            color = tokens.onSurface,
                        )
                    }

                    SearchInput(Modifier.fillMaxWidth())

                    val categoryScroll = rememberScrollState()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fadingScrollEdges(categoryScroll, tokens.background, horizontal = true)
                            .horizontalScroll(categoryScroll),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        allCategories.forEach { cat ->
                            val active = cat == selectedCategory
                            FilterChip(
                                selected = active,
                                onClick = { selectedCategory = cat },
                                label = { Text(cat, style = DektaText.caption) },
                                shape = RoundedCornerShape(DektaRadii.control),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = tokens.accentContainer,
                                    selectedLabelColor = tokens.accent,
                                    containerColor = tokens.surface,
                                    labelColor = tokens.onSurfaceVariant,
                                ),
                                border = null,
                            )
                        }
                    }

                    TileGridContent(
                        includeCustomBanner = true,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun WidgetBentoSection(
    title: String,
    tiles: List<Tile>,
    columns: Int,
    cellWidth: Dp,
    cellHeight: Dp,
    gap: Dp,
    connection: Connection,
    showLabels: Boolean,
    cornerRadiusDp: Int,
    pageNames: Map<String, String>,
    onSelect: (Int) -> Unit,
    onCustomize: (Int) -> Unit,
) {
    val tokens = LocalDektaColors.current
    val layout = remember(tiles, columns) { positionTiles(tiles, columns) }
    val rows = layout.maxOfOrNull { it.y + it.h } ?: 1
    val totalHeight = cellHeight * rows + gap * (rows - 1)
    val indexByTileId = remember(tiles) {
        tiles.mapIndexed { index, tile -> tile.id to index }.toMap()
    }

    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        SectionLabel(title, topPadding = Spacing.xs)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(totalHeight),
        ) {
            layout.forEach { entry ->
                val index = indexByTileId[entry.tile.id] ?: return@forEach
                val x = (cellWidth + gap) * entry.x
                val y = (cellHeight + gap) * entry.y
                val w = cellWidth * entry.w + gap * (entry.w - 1)
                val h = cellHeight * entry.h + gap * (entry.h - 1)
                Box(
                    modifier = Modifier
                        .offset(x = x, y = y)
                        .size(w, h),
                ) {
                    DeckTile(
                        tile = entry.tile,
                        connection = connection,
                        localToggle = false,
                        modifier = Modifier.fillMaxSize(),
                        editing = false,
                        dragging = false,
                        showLabels = showLabels,
                        cornerRadiusDp = cornerRadiusDp,
                        pageNames = pageNames,
                        preview = true,
                        click = { onSelect(index) },
                        longClick = { onCustomize(index) },
                        feedback = {},
                    )
                    val isInstrument = entry.tile.kind in setOf(
                        TileKind.Fader, TileKind.Knob, TileKind.Meter, TileKind.Clock, TileKind.NowPlaying,
                    )
                    val tuneTint = if (isInstrument) {
                        tokens.onSurfaceVariant.copy(alpha = 0.72f)
                    } else {
                        entry.tile.tint.palette().onContainer.copy(alpha = 0.75f)
                    }
                    IconAction(
                        icon = Icons.Outlined.Tune,
                        contentDescription = "Customize ${entry.tile.label}",
                        tint = tuneTint,
                        onClick = { onCustomize(index) },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(32.dp),
                    )
                }
            }
        }
    }
}
