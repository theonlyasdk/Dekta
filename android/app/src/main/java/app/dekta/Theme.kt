@file:OptIn(ExperimentalMaterial3Api::class)

package app.dekta

import android.animation.ValueAnimator
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.Check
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
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.launch

val LiquidSpring = spring<Float>(dampingRatio = 0.58f, stiffness = 440f)
val LiquidSpatialSpring = spring<Float>(dampingRatio = 0.74f, stiffness = 380f)
val LiquidFastSpring = spring<Float>(dampingRatio = 0.64f, stiffness = 620f)
private val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0.0f, 0.8f, 0.15f)

private val DektaDarkColors = darkColorScheme(
    primary = Color(0xFF4CC2FF),
    onPrimary = Color(0xFF00293E),
    primaryContainer = Color(0xFF004B70),
    onPrimaryContainer = Color(0xFFCDE9FF),
    secondary = Color(0xFFB4C9D8),
    onSecondary = Color(0xFF1F333E),
    secondaryContainer = Color(0xFF28282D),
    onSecondaryContainer = Color(0xFFEAECEF),
    tertiary = Color(0xFFC5C0FF),
    onTertiary = Color(0xFF2B2660),
    tertiaryContainer = Color(0xFF3E3878),
    onTertiaryContainer = Color(0xFFE5E0FF),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF4F0006),
    errorContainer = Color(0xFF54181C),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF2F3F5),
    surface = Color(0xFF000000),
    onSurface = Color(0xFFF2F3F5),
    surfaceVariant = Color(0xFF2C2C30),
    onSurfaceVariant = Color(0xFFA0A3AB),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF121214),
    surfaceContainer = Color(0xFF19191C),
    surfaceContainerHigh = Color(0xFF222226),
    surfaceContainerHighest = Color(0xFF2B2B30),
    outline = Color(0xFF55575E),
    outlineVariant = Color(0xFF2C2C32),
)

private val DektaLightColors = lightColorScheme(
    primary = Color(0xFF0077CC),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD6EAFF),
    onPrimaryContainer = Color(0xFF00203A),
    secondary = Color(0xFF4D606E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE3E6EC),
    onSecondaryContainer = Color(0xFF181B20),
    tertiary = Color(0xFF595296),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFE6E0FF),
    onTertiaryContainer = Color(0xFF17104C),
    error = Color(0xFFD32F2F),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFE1DF),
    onErrorContainer = Color(0xFF4C0808),
    background = Color(0xFFF4F5F7),
    onBackground = Color(0xFF121316),
    surface = Color(0xFFF4F5F7),
    onSurface = Color(0xFF121316),
    surfaceVariant = Color(0xFFE2E4EA),
    onSurfaceVariant = Color(0xFF5A5D66),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFECEEF2),
    surfaceContainerHigh = Color(0xFFE4E7EC),
    surfaceContainerHighest = Color(0xFFDADEE5),
    outline = Color(0xFF7B7E87),
    outlineVariant = Color(0xFFD5D8E0),
)

private val DektaShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

val LocalDarkTheme = staticCompositionLocalOf { true }
val LocalAnimationsEnabled = staticCompositionLocalOf { true }
private val LocalDialogExit = staticCompositionLocalOf<((() -> Unit) -> Unit)> { { it() } }

@Composable
fun rememberDialogExit(): (() -> Unit) -> Unit = LocalDialogExit.current

@Composable
fun rememberMotionEnabled(): Boolean = ValueAnimator.areAnimatorsEnabled() && LocalAnimationsEnabled.current

/**
 * Interruption-safe C1 continuous parallel spring tracker.
 * Preserves instantaneous velocity when retargeted mid-flight.
 */
@Composable
fun rememberParallelFloat(
    target: Float,
    spec: AnimationSpec<Float> = spring(dampingRatio = 0.86f, stiffness = 440f),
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
    dynamicColor: Boolean = true,
    oledBlack: Boolean = true,
    animations: Boolean = true,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
    }
    val context = LocalContext.current
    val base = if (dynamicColor && Build.VERSION.SDK_INT >= 31) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else if (dark) {
        DektaDarkColors
    } else {
        DektaLightColors
    }
    val colors = if (dark) {
        if (oledBlack) {
            base.copy(
                background = Color.Black,
                surface = Color.Black,
                surfaceContainerLowest = Color.Black,
                surfaceContainerLow = Color(0xFF121214),
                surfaceContainer = Color(0xFF19191C),
                surfaceContainerHigh = Color(0xFF222226),
                surfaceContainerHighest = Color(0xFF2B2B30),
                outlineVariant = Color(0xFF2C2C32),
            )
        } else {
            base.copy(
                background = Color(0xFF111216),
                surface = Color(0xFF111216),
                surfaceContainerLowest = Color(0xFF0C0D10),
                surfaceContainerLow = Color(0xFF17181D),
                surfaceContainer = Color(0xFF1D1E24),
                surfaceContainerHigh = Color(0xFF25272E),
                surfaceContainerHighest = Color(0xFF2F3139),
                outlineVariant = Color(0xFF353740),
            )
        }
    } else {
        base.copy(
            background = Color(0xFFF4F5F7),
            surface = Color(0xFFF4F5F7),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFFFFFFF),
            surfaceContainer = Color(0xFFECEEF2),
            surfaceContainerHigh = Color(0xFFE4E7EC),
            surfaceContainerHighest = Color(0xFFDADEE5),
            outlineVariant = Color(0xFFD5D8E0),
        )
    }

    CompositionLocalProvider(
        LocalDarkTheme provides dark,
        LocalAnimationsEnabled provides animations,
    ) {
        MaterialTheme(
            colorScheme = colors,
            shapes = DektaShapes,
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
                    val closeSpring = spring<Float>(dampingRatio = 0.92f, stiffness = 620f)
                    launch { progress.animateTo(0f, closeSpring, initialVelocity = progress.velocity) }
                    alphaAnim.animateTo(0f, closeSpring, initialVelocity = alphaAnim.velocity)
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
            launch { alphaAnim.animateTo(1f, spring(dampingRatio = 0.88f, stiffness = 560f), initialVelocity = alphaAnim.velocity) }
            progress.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 460f), initialVelocity = progress.velocity)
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
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shadowElevation = 16.dp,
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
        shape = MaterialTheme.shapes.medium,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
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
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
            ),
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = MaterialTheme.shapes.large,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            shadowElevation = 12.dp,
        ) {
            values.forEach { item ->
                val isSelected = item == selected
                DropdownMenuItem(
                    text = {
                        Text(
                            text = name(item),
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = leadingIcon?.let { icon -> { icon(item) } },
                    trailingIcon = if (isSelected) {
                        { Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) }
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
    val selectedIndex = options.indexOf(selected).coerceAtLeast(0)
    val motion = rememberMotionEnabled()
    val animatedIndex by rememberParallelFloat(
        target = selectedIndex.toFloat(),
        spec = if (motion) LiquidSpring else snap(),
    )
    Surface(
        modifier = modifier.height(44.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .padding(4.dp),
        ) {
            val count = options.size.coerceAtLeast(1)
            val segmentWidth = maxWidth / count
            val density = LocalDensity.current
            val segmentPx = with(density) { segmentWidth.toPx() }
            Box(
                Modifier
                    .width(segmentWidth)
                    .fillMaxHeight()
                    .graphicsLayer { translationX = animatedIndex * segmentPx }
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
            )
            Row(Modifier.fillMaxSize()) {
                options.forEachIndexed { idx, option ->
                    val isSelected = option == selected
                    val activeFraction = (1f - kotlin.math.abs(animatedIndex - idx)).coerceIn(0f, 1f)
                    val textColor = lerp(
                        MaterialTheme.colorScheme.onSurfaceVariant,
                        MaterialTheme.colorScheme.onPrimaryContainer,
                        activeFraction,
                    )
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Tab,
                            ) { onSelect(option) }
                            .padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        icon?.let { getIcon ->
                            Icon(
                                imageVector = getIcon(option),
                                contentDescription = null,
                                tint = textColor,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                        Text(
                            text = label(option),
                            color = textColor,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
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
    horizontalPadding: Dp = 14.dp,
) {
    val (interaction, pressScale) = rememberLiquidPress()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = pressScale.value
                scaleY = pressScale.value
            }
            .clip(MaterialTheme.shapes.medium)
            .clickable(
                interactionSource = interaction,
                indication = ripple(),
                role = Role.Switch,
            ) { onCheckedChange(!checked) }
            .padding(horizontal = horizontalPadding, vertical = 13.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                uncheckedBorderColor = Color.Transparent,
                uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ),
        )
    }
}
