@file:OptIn(ExperimentalMaterial3Api::class)

package app.dekta

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.launch

private val EaseOut = CubicBezierEasing(0.0f, 0.0f, 0.2f, 1.0f)
val LiquidSpring = tween<Float>(durationMillis = 200, easing = EaseOut)
val LiquidSpatialSpring = tween<Float>(durationMillis = 220, easing = EaseOut)
val LiquidFastSpring = tween<Float>(durationMillis = 150, easing = EaseOut)

val LocalDarkTheme = staticCompositionLocalOf { true }
val LocalAnimationsEnabled = staticCompositionLocalOf { true }
private val LocalDialogExit = staticCompositionLocalOf<((() -> Unit) -> Unit)> { { it() } }

@Composable
fun rememberDialogExit(): (() -> Unit) -> Unit = LocalDialogExit.current

@Composable
fun rememberMotionEnabled(): Boolean = ValueAnimator.areAnimatorsEnabled() && LocalAnimationsEnabled.current

/**
 * Interruption-safe C1 continuous parallel tracker.
 */
@Composable
fun rememberParallelFloat(
    target: Float,
    spec: AnimationSpec<Float> = LiquidSpring,
): State<Float> {
    val motion = rememberMotionEnabled()
    val anim = remember { Animatable(target) }
    LaunchedEffect(target, motion) {
        if (!motion) {
            anim.snapTo(target)
        } else {
            anim.animateTo(
                targetValue = target,
                animationSpec = spec,
                initialVelocity = anim.velocity,
            )
        }
    }
    return anim.asState()
}

data class TilePalette(
    val container: Color,
    val onContainer: Color,
    val accent: Color,
)

private val palettes = arrayOfNulls<TilePalette>(Tint.entries.size * 2)

@Composable
fun Tint.palette(): TilePalette {
    val dark = LocalDarkTheme.current
    val slot = ordinal * 2 + if (dark) 1 else 0
    return palettes[slot] ?: buildPalette(dark).also { palettes[slot] = it }
}

private fun Tint.buildPalette(dark: Boolean): TilePalette =
    when (this) {
        Tint.Aqua -> if (dark) {
            TilePalette(Color(0xFF0A3A47), Color(0xFFC5F4FF), Color(0xFF3FD2F7))
        } else {
            TilePalette(Color(0xFFD0F3FC), Color(0xFF00323E), Color(0xFF0086A8))
        }
        Tint.Lime -> if (dark) {
            TilePalette(Color(0xFF1C3F19), Color(0xFFD1F8C8), Color(0xFF6CE268))
        } else {
            TilePalette(Color(0xFFD8F7CE), Color(0xFF0E340B), Color(0xFF288225))
        }
        Tint.Magenta -> if (dark) {
            TilePalette(Color(0xFF4B1D3F), Color(0xFFFFD8F0), Color(0xFFF472C4))
        } else {
            TilePalette(Color(0xFFFFDCF1), Color(0xFF460B35), Color(0xFFB52B82))
        }
        Tint.Amber -> if (dark) {
            TilePalette(Color(0xFF473308), Color(0xFFFFE5AC), Color(0xFFFFB830))
        } else {
            TilePalette(Color(0xFFFFEBC2), Color(0xFF3C2800), Color(0xFFB87900))
        }
        Tint.Violet -> if (dark) {
            TilePalette(Color(0xFF312B5B), Color(0xFFE7E2FF), Color(0xFF9F92FF))
        } else {
            TilePalette(Color(0xFFE8E3FF), Color(0xFF211A50), Color(0xFF5B4CD9))
        }
        Tint.Red -> if (dark) {
            TilePalette(Color(0xFF4E1B20), Color(0xFFFFD9DC), Color(0xFFFF6D78))
        } else {
            TilePalette(Color(0xFFFFDDE0), Color(0xFF4B0911), Color(0xFFC6323F))
        }
    }

@Composable
fun DektaTheme(
    themeMode: ThemeMode = ThemeMode.System,
    dynamicColor: Boolean = false,
    oledBlack: Boolean = false,
    animations: Boolean = true,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
    }
    val tokens = if (dark) DarkDektaTokens else LightDektaTokens
    val colors = if (dark) DektaDarkColorScheme else DektaLightColorScheme

    CompositionLocalProvider(
        LocalDarkTheme provides dark,
        LocalAnimationsEnabled provides animations,
        LocalDektaColors provides tokens,
    ) {
        MaterialTheme(
            colorScheme = colors,
            shapes = DektaShapes,
            typography = DektaTypography,
            content = content,
        )
    }
}

@Composable
fun rememberLiquidPress(): Pair<MutableInteractionSource, State<Float>> {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val motion = rememberMotionEnabled()
    val scale = animateFloatAsState(
        targetValue = if (pressed) 0.93f else 1f,
        animationSpec = if (!motion) tween(0) else if (pressed) LiquidFastSpring else LiquidSpring,
        label = "Liquid press",
    )
    return interaction to scale
}

data class DialogActionItem(
    val label: String,
    val icon: ImageVector,
    val prominent: Boolean = false,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

@Composable
fun ConjoinedActionStack(
    items: List<DialogActionItem>,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        items.forEachIndexed { index, item ->
            val shape = when {
                items.size == 1 -> CircleShape
                index == 0 -> RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 6.dp, bottomEnd = 6.dp)
                index == items.lastIndex -> RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 22.dp, bottomEnd = 22.dp)
                else -> RoundedCornerShape(6.dp)
            }
            val heightModifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
            val content: @Composable RowScope.() -> Unit = {
                Icon(item.icon, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(item.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            when {
                item.prominent && !item.destructive -> Button(
                    enabled = item.enabled,
                    onClick = item.onClick,
                    shape = shape,
                    modifier = heightModifier,
                    content = content,
                )
                item.destructive -> FilledTonalButton(
                    enabled = item.enabled,
                    onClick = item.onClick,
                    shape = shape,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                    modifier = heightModifier,
                    content = content,
                )
                index == items.lastIndex && !item.prominent -> FilledTonalButton(
                    enabled = item.enabled,
                    onClick = item.onClick,
                    shape = shape,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                    modifier = heightModifier,
                    content = content,
                )
                else -> FilledTonalButton(
                    enabled = item.enabled,
                    onClick = item.onClick,
                    shape = shape,
                    modifier = heightModifier,
                    content = content,
                )
            }
        }
    }
}

@Composable
fun DektaDialog(
    title: String,
    dismiss: () -> Unit,
    wide: Boolean = false,
    scrollContent: Boolean = true,
    icon: (@Composable () -> Unit)? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    sideActions: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val progress = remember { Animatable(0f) }
    val alphaAnim = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val motion = rememberMotionEnabled()
    var closing by remember { mutableStateOf(false) }
    var panelBounds by remember { mutableStateOf(Rect.Zero) }

    val exit: (() -> Unit) -> Unit = { after ->
        if (!closing) {
            closing = true
            scope.launch {
                if (motion) {
                    val closeAnim = tween<Float>(durationMillis = 160, easing = EaseOut)
                    launch { progress.animateTo(0f, closeAnim) }
                    alphaAnim.animateTo(0f, closeAnim)
                } else {
                    progress.snapTo(0f)
                    alphaAnim.snapTo(0f)
                }
                after()
                closing = false
            }
        }
    }

    LaunchedEffect(Unit) {
        if (motion) {
            val openAnim = tween<Float>(durationMillis = 200, easing = EaseOut)
            launch { alphaAnim.animateTo(1f, openAnim) }
            progress.animateTo(1f, openAnim)
        } else {
            alphaAnim.snapTo(1f)
            progress.snapTo(1f)
        }
    }

    Dialog(
        onDismissRequest = { exit(dismiss) },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            dialogWindow?.apply {
                setWindowAnimations(0)
                setDimAmount(0f)
            }
        }
        val dismissLatest by rememberUpdatedState { exit(dismiss) }
        CompositionLocalProvider(LocalDialogExit provides exit) {
            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .drawBehind { drawRect(Color.Black, alpha = 0.62f * alphaAnim.value.coerceIn(0f, 1f)) }
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            if (!panelBounds.contains(offset)) dismissLatest()
                        }
                    }
                    .windowInsetsPadding(WindowInsets.displayCutout)
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                val maxDialogHeight = maxHeight
                val dialogMaxWidth = if (wide) 720.dp else if (sideActions != null) 540.dp else 500.dp
                Surface(
                    modifier = Modifier
                        .widthIn(min = 280.dp, max = dialogMaxWidth)
                        .fillMaxWidth()
                        .heightIn(max = maxDialogHeight)
                        .graphicsLayer {
                            transformOrigin = TransformOrigin.Center
                            alpha = alphaAnim.value.coerceIn(0f, 1f)
                            val scale = if (motion) 0.86f + 0.14f * progress.value else 1f
                            scaleX = scale
                            scaleY = scale
                        }
                        .onGloballyPositioned { panelBounds = it.boundsInRoot() },
                    shape = RoundedCornerShape(DektaRadii.sheet),
                    color = LocalDektaColors.current.surface,
                    shadowElevation = 0.dp,
                ) {
                    Column(Modifier.padding(22.dp)) {
                        if (sideActions != null) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(20.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(max = maxDialogHeight - 44.dp)
                                        .then(if (scrollContent) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (icon != null) icon()
                                        Text(
                                            text = title,
                                            style = MaterialTheme.typography.headlineSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    content()
                                }
                                Column(
                                    modifier = Modifier.width(188.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp),
                                    content = sideActions,
                                )
                            }
                        } else {
                            if (icon != null) {
                                Box(
                                    Modifier
                                        .align(Alignment.CenterHorizontally)
                                        .padding(bottom = 14.dp),
                                ) {
                                    icon()
                                }
                            }
                            Text(
                                text = title,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = if (icon != null) Modifier.align(Alignment.CenterHorizontally) else Modifier,
                            )
                            Spacer(Modifier.height(16.dp))
                            Column(
                                Modifier
                                    .weight(1f, fill = false)
                                    .then(if (scrollContent) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                content = content,
                            )
                            if (actions != null) {
                                Spacer(Modifier.height(20.dp))
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                    verticalAlignment = Alignment.CenterVertically,
                                    content = actions,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DektaTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    lines: Int = 1,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    TextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = lines == 1,
        minLines = lines,
        maxLines = lines,
        keyboardOptions = keyboardOptions,
        shape = RoundedCornerShape(DektaRadii.control),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = LocalDektaColors.current.surfacePressed,
            unfocusedContainerColor = LocalDektaColors.current.surfacePressed,
            disabledContainerColor = LocalDektaColors.current.surfacePressed,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            disabledIndicatorColor = Color.Transparent,
        ),
        modifier = modifier,
    )
}

@Composable
fun <T> DektaDropdown(
    label: String,
    values: List<T>,
    name: (T) -> String,
    selected: T?,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable (T) -> Unit)? = null,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { if (values.isNotEmpty()) expanded = it },
        modifier = modifier,
    ) {
        TextField(
            value = selected?.let(name) ?: "",
            onValueChange = {},
            readOnly = true,
            enabled = values.isNotEmpty(),
            singleLine = true,
            label = { Text(label) },
            leadingIcon = selected?.let { item -> leadingIcon?.let { icon -> { icon(item) } } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            colors = TextFieldDefaults.colors(
                focusedContainerColor = LocalDektaColors.current.surfacePressed,
                unfocusedContainerColor = LocalDektaColors.current.surfacePressed,
                disabledContainerColor = LocalDektaColors.current.surfacePressed,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
            ),
            shape = RoundedCornerShape(DektaRadii.control),
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = RoundedCornerShape(DektaRadii.control),
            containerColor = LocalDektaColors.current.surface,
            shadowElevation = 0.dp,
        ) {
            values.forEach { item ->
                val isSelected = item == selected
                DropdownMenuItem(
                    text = {
                        Text(
                            text = name(item),
                            style = DektaText.rowTitle,
                            fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = leadingIcon?.let { icon -> { icon(item) } },
                    trailingIcon = if (isSelected) {
                        { Icon(Icons.Outlined.Check, null, Modifier.size(18.dp), tint = LocalDektaColors.current.accent) }
                    } else null,
                    onClick = {
                        expanded = false
                        onSelect(item)
                    },
                    contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
                )
            }
        }
    }
}

@Composable
fun <T> DektaSegmentedControl(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    icon: ((T) -> ImageVector)? = null,
) {
    val tokens = LocalDektaColors.current
    SingleChoiceSegmentedButtonRow(
        modifier = modifier.heightIn(min = 40.dp),
    ) {
        options.forEachIndexed { index, option ->
            val isSelected = option == selected
            SegmentedButton(
                selected = isSelected,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                border = BorderStroke(1.dp, tokens.outline),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = tokens.accentContainer,
                    activeContentColor = tokens.accent,
                    activeBorderColor = tokens.outline,
                    inactiveContainerColor = Color.Transparent,
                    inactiveContentColor = tokens.onSurfaceVariant,
                    inactiveBorderColor = tokens.outline,
                ),
                icon = {},
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    icon?.let { getIcon ->
                        Icon(
                            imageVector = getIcon(option),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                    Text(
                        text = label(option),
                        style = DektaText.supporting,
                        fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun DektaSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    horizontalPadding: Dp = Spacing.lg,
) {
    val tokens = LocalDektaColors.current
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (subtitle != null) Spacing.rowMinHeightWithSupporting else Spacing.rowMinHeight)
            .clickable(
                interactionSource = interaction,
                indication = ripple(),
                role = Role.Switch,
            ) { onCheckedChange(!checked) }
            .padding(horizontal = horizontalPadding, vertical = Spacing.md),
        horizontalArrangement = Arrangement.spacedBy(Spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = label,
                style = DektaText.rowTitle,
                color = tokens.onSurface,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = DektaText.supporting,
                    color = tokens.onSurfaceVariant,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = tokens.onAccent,
                checkedTrackColor = tokens.accent,
                checkedBorderColor = Color.Transparent,
                uncheckedBorderColor = Color.Transparent,
                uncheckedTrackColor = tokens.outline,
                uncheckedThumbColor = tokens.surface,
            ),
        )
    }
}
