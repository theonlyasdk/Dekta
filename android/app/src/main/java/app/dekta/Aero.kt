package app.dekta

import android.animation.ValueAnimator
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.launch

val Midnight = Color(0xFF080E1D)
val Ink = Color(0xFFF0F7FF)
val SoftInk = Color(0xFFAAC0D9)
val Aqua = Color(0xFF80FFF0)
private val Edge = Color(0x42ACCFED)
private val PanelShape = RoundedCornerShape(24.dp)
private val ButtonShape = RoundedCornerShape(12.dp)
private val AeroEase = CubicBezierEasing(.23f, 1f, .32f, 1f)
private val DialogClose = staticCompositionLocalOf<((() -> Unit) -> Unit)> { { it() } }

val Tint.color: Color get() = when (this) {
    Tint.Aqua -> Aqua
    Tint.Lime -> Color(0xFFBCF878)
    Tint.Magenta -> Color(0xFFF678DB)
    Tint.Amber -> Color(0xFFFFC979)
    Tint.Violet -> Color(0xFFB9A1FF)
    Tint.Red -> Color(0xFFFF8698)
}

@Composable
fun DektaTheme(content: @Composable () -> Unit) {
    val openSans = remember {
        FontFamily(Font(R.font.open_sans, FontWeight.Normal), Font(R.font.open_sans_semibold, FontWeight.SemiBold))
    }
    val base = Typography()
    val typography = remember(openSans) {
        Typography(
            displayLarge = base.displayLarge.copy(fontFamily = openSans),
            displayMedium = base.displayMedium.copy(fontFamily = openSans),
            displaySmall = base.displaySmall.copy(fontFamily = openSans),
            headlineLarge = base.headlineLarge.copy(fontFamily = openSans),
            headlineMedium = base.headlineMedium.copy(fontFamily = openSans),
            headlineSmall = base.headlineSmall.copy(fontFamily = openSans),
            titleLarge = base.titleLarge.copy(fontFamily = openSans),
            titleMedium = base.titleMedium.copy(fontFamily = openSans),
            titleSmall = base.titleSmall.copy(fontFamily = openSans),
            bodyLarge = base.bodyLarge.copy(fontFamily = openSans),
            bodyMedium = base.bodyMedium.copy(fontFamily = openSans),
            bodySmall = base.bodySmall.copy(fontFamily = openSans),
            labelLarge = base.labelLarge.copy(fontFamily = openSans),
            labelMedium = base.labelMedium.copy(fontFamily = openSans),
            labelSmall = base.labelSmall.copy(fontFamily = openSans),
        )
    }
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Aqua, onPrimary = Midnight,
            secondary = Tint.Violet.color, onSecondary = Midnight,
            surface = Color(0xFF111C30), onSurface = Ink, onSurfaceVariant = SoftInk,
            background = Midnight, onBackground = Ink,
            outline = Edge, error = Tint.Red.color,
        ),
        typography = typography,
        shapes = Shapes(small = ButtonShape, medium = PanelShape, large = PanelShape),
        content = content,
    )
}

@Composable
fun AeroBackground(modifier: Modifier = Modifier) {
    val motion = ValueAnimator.areAnimatorsEnabled()
    val drift = if (motion) rememberInfiniteTransition(label = "Ambient").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(22_000), RepeatMode.Reverse), label = "Glow drift",
    ) else remember { mutableFloatStateOf(0.5f) }
    Box(modifier.fillMaxSize().background(Midnight)) {
        Canvas(Modifier.fillMaxSize().graphicsLayer {
            if (Build.VERSION.SDK_INT >= 31) renderEffect = BlurEffect(26.dp.toPx(), 26.dp.toPx(), TileMode.Clamp)
        }.drawWithCache {
            val span = size.maxDimension
            val a = Offset(size.width * .13f, size.height * .19f)
            val b = Offset(size.width * .77f, size.height * .80f)
            val c = Offset(size.width * .94f, size.height * .18f)
            val aqua = Brush.radialGradient(listOf(Color(0x433096A9), Color.Transparent), a, span * .39f)
            val violet = Brush.radialGradient(listOf(Color(0x425D50A6), Color.Transparent), b, span * .43f)
            val red = Brush.radialGradient(listOf(Color(0x275B557E), Color.Transparent), c, span * .29f)
            onDrawBehind {
                val shift = drift.value - .5f
                with(drawContext.transform) { translate(shift * size.width * .13f, shift * size.height * .17f) }
                drawCircle(aqua, span * .39f, a)
                with(drawContext.transform) { translate(-shift * size.width * .23f, -shift * size.height * .32f) }
                drawCircle(violet, span * .43f, b)
                drawCircle(red, span * .29f, c)
                with(drawContext.transform) { translate(shift * size.width * .10f, shift * size.height * .15f) }
            }
        }) {}
    }
}

fun Modifier.glass(shape: RoundedCornerShape = PanelShape): Modifier =
    clip(shape).background(Brush.verticalGradient(listOf(Color(0xE0243650), Color(0xEC0F182A))))
        .border(1.dp, Brush.verticalGradient(listOf(Color(0x6FA8C8EB), Edge, Color(0x1C9AC5F0))), shape)

fun Modifier.deckScroll(state: ScrollState, horizontal: Boolean = false): Modifier {
    val edgeMask = if (state.maxValue in 1 until Int.MAX_VALUE) {
        Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithCache {
            val fade = 19.dp.toPx().coerceAtMost((if (horizontal) size.width else size.height) / 3)
            onDrawWithContent {
                drawContent()
                val near = state.value.coerceAtMost(fade.toInt()).toFloat()
                val far = (state.maxValue - state.value).coerceIn(0, fade.toInt()).toFloat()
                if (near > 0f) {
                    val brush = if (horizontal) Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), endX = near)
                    else Brush.verticalGradient(listOf(Color.Transparent, Color.Black), endY = near)
                    drawRect(brush, size = if (horizontal) Size(near, size.height) else Size(size.width, near), blendMode = BlendMode.DstIn)
                }
                if (far > 0f) {
                    val brush = if (horizontal) Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), size.width - far, size.width)
                    else Brush.verticalGradient(listOf(Color.Black, Color.Transparent), size.height - far, size.height)
                    val start = if (horizontal) Offset(size.width - far, 0f) else Offset(0f, size.height - far)
                    drawRect(brush, topLeft = start, size = if (horizontal) Size(far, size.height) else Size(size.width, far), blendMode = BlendMode.DstIn)
                }
            }
        }
    } else Modifier
    return then(edgeMask).then(if (horizontal) Modifier.horizontalScroll(state) else Modifier.verticalScroll(state))
}

fun Modifier.gel(tint: Color, radius: Float = 18f, dim: Boolean = false, lit: Boolean = false, press: () -> Float = { 0f }): Modifier =
    drawWithCache {
        val r = radius.dp.toPx().coerceAtMost(size.minDimension * .28f)
        val corners = CornerRadius(r)
        val rim = 1.dp.toPx()
        val glow = 7.dp.toPx()
        val neutral = Color(0xFF0C1429)
        val strength = when { lit -> .98f; dim -> .53f; else -> .78f }
        val gradient = Brush.verticalGradient(
            0f to lerp(neutral, tint, strength * .40f),
            .36f to lerp(neutral, tint, strength * .20f),
            .63f to lerp(neutral, tint, strength * .10f),
            1f to lerp(neutral, tint, strength * .30f),
        )
        val sheen = Brush.verticalGradient(listOf(Color.White.copy(alpha = .32f * strength), tint.copy(alpha = .018f)), endY = size.height * .63f)
        val edge = Brush.verticalGradient(listOf(Color.White.copy(alpha = .43f * strength), tint.copy(alpha = .32f * strength), tint.copy(alpha = .58f * strength)))
        val bottom = Brush.radialGradient(listOf(tint.copy(alpha = .36f * strength), Color.Transparent),
            Offset(size.width * .5f, size.height * 1.07f), size.width * .61f)
        val beam = Brush.verticalGradient(listOf(Color.White.copy(alpha = .37f), tint.copy(alpha = .21f), Color.Transparent))
        val mask = Path().apply {
            addRoundRect(androidx.compose.ui.geometry.RoundRect(androidx.compose.ui.geometry.Rect(Offset.Zero, size), corners))
        }
        onDrawBehind {
            val pressure = press().coerceIn(0f, 1f)
            for (ring in 3 downTo 1) {
                val spread = glow * ring / 3f
                drawRoundRect(
                    tint.copy(alpha = (.034f + pressure * .24f + if (lit) .044f else 0f) / ring),
                    Offset(-spread, -spread), Size(size.width + spread * 2, size.height + spread * 2),
                    CornerRadius(r + spread),
                )
            }
            drawRoundRect(gradient, cornerRadius = corners)
            clipPath(mask) {
                drawRect(bottom)
                drawOval(sheen, Offset(-size.width * .18f, -size.height * (.86f + pressure * .07f)),
                    Size(size.width * 1.36f, size.height * 1.42f), alpha = 1f - pressure * .18f)
                if (pressure > 0f) drawRect(beam, alpha = pressure)
            }
            drawRoundRect(edge, Offset(rim / 2, rim / 2), Size(size.width - rim, size.height - rim), corners, style = Stroke(rim))
        }
    }

@Composable
fun Control(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, tint: Color? = null, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressure = animateFloatAsState(if (pressed) 1f else 0f, tween(if (pressed) 100 else 140, easing = AeroEase), label = "Control press")
    Box(
        modifier.heightIn(min = 38.dp).graphicsLayer {
            scaleX = 1f - .04f * pressure.value
            scaleY = scaleX
        }.then(if (tint != null) Modifier.gel(tint, 11f, dim = !enabled, press = { pressure.value })
            else Modifier.glass(ButtonShape).pressLight(Aqua) { pressure.value })
            .clip(ButtonShape).clickable(interaction, null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (enabled) Ink else SoftInk.copy(alpha = .48f),
            style = MaterialTheme.typography.labelLarge, fontSize = 13.sp, letterSpacing = 0.sp,
            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun IconControl(icon: ImageVector, description: String, modifier: Modifier = Modifier, tint: Color? = null, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val pressure = animateFloatAsState(if (pressed) 1f else 0f, tween(if (pressed) 100 else 140, easing = AeroEase), label = "Icon press")
    Box(modifier.size(40.dp).graphicsLayer {
        scaleX = 1f - .04f * pressure.value
        scaleY = scaleX
    }.then(if (tint != null) Modifier.gel(tint, 12f, press = { pressure.value })
        else Modifier.glass(ButtonShape).pressLight(Aqua) { pressure.value }).clip(ButtonShape)
        .clickable(interaction, null, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, description, tint = tint?.let { lerp(it, Ink, .45f) } ?: SoftInk, modifier = Modifier.size(19.dp))
    }
}

fun Modifier.pressLight(color: Color, pressure: () -> Float): Modifier = drawWithCache {
    val light = Brush.radialGradient(listOf(color.copy(alpha = .38f), Color.Transparent), Offset(size.width / 2f, size.height / 2f), size.maxDimension * .52f)
    onDrawBehind {
        val level = pressure()
        if (level > 0f) drawRect(light, alpha = level.coerceIn(0f, 1f))
    }
}

@Composable
fun DialogAction(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, tint: Color? = null, onClick: () -> Unit) {
    val exit = DialogClose.current
    Control(text, modifier, enabled = enabled, tint = tint) { exit(onClick) }
}

@Composable
fun dialogExit(): (() -> Unit) -> Unit = DialogClose.current

@Composable
fun Field(
    label: String,
    value: String,
    change: (String) -> Unit,
    modifier: Modifier = Modifier,
    lines: Int = 1,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
) {
    OutlinedTextField(value, change, modifier, singleLine = lines == 1, minLines = lines, maxLines = lines,
        keyboardOptions = keyboard, label = { Text(label) }, shape = ButtonShape,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Midnight.copy(alpha = .78f), unfocusedContainerColor = Midnight.copy(alpha = .55f),
            focusedBorderColor = Aqua.copy(alpha = .74f), unfocusedBorderColor = Edge,
            focusedLabelColor = Aqua, unfocusedLabelColor = SoftInk, focusedTextColor = Ink, unfocusedTextColor = Ink,
        ))
}

@Composable
fun <T> Pick(label: String, values: List<T>, name: (T) -> String, selected: T?, modifier: Modifier = Modifier, change: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var mounted by remember { mutableStateOf(false) }
    val progress = remember { Animatable(0f) }
    val motion = ValueAnimator.areAnimatorsEnabled()
    val margin = with(LocalDensity.current) { 8.dp.roundToPx() }
    val position = remember(margin) { AnchoredMenu(margin) }
    LaunchedEffect(expanded) {
        if (expanded) mounted = true
        progress.animateTo(if (expanded) 1f else 0f, tween(if (!motion) 0 else if (expanded) 165 else 110, easing = AeroEase))
        if (!expanded) mounted = false
    }
    Box(modifier) {
        Control(selected?.let(name) ?: label, Modifier.fillMaxWidth(), enabled = values.isNotEmpty()) { expanded = true }
        if (mounted) Popup(position, onDismissRequest = { expanded = false }, properties = PopupProperties(focusable = true)) {
            Column(
                Modifier.widthIn(min = 152.dp, max = 280.dp).heightIn(max = 240.dp)
                    .graphicsLayer {
                        alpha = progress.value
                        val scale = if (motion) .97f + .03f * progress.value else 1f
                        scaleX = scale
                        scaleY = scale
                    }.glass(ButtonShape).padding(4.dp).deckScroll(rememberScrollState()),
            ) {
                values.forEach { item ->
                    val active = item == selected
                    Box(Modifier.fillMaxWidth().heightIn(min = 42.dp).clip(ButtonShape)
                        .background(if (active) Aqua.copy(alpha = .10f) else Color.Transparent)
                        .clickable(role = Role.Button) { expanded = false; change(item) }
                        .padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                        Text(name(item), color = if (active) Aqua else Ink, fontSize = 14.sp, letterSpacing = 0.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

private class AnchoredMenu(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val aligned = if (layoutDirection == LayoutDirection.Ltr) anchorBounds.left else anchorBounds.right - popupContentSize.width
        val x = aligned.coerceIn(gap, (windowSize.width - popupContentSize.width - gap).coerceAtLeast(gap))
        val below = anchorBounds.bottom + gap
        val above = anchorBounds.top - gap - popupContentSize.height
        val y = when {
            below + popupContentSize.height + gap <= windowSize.height -> below
            above >= gap -> above
            else -> (windowSize.height - popupContentSize.height - gap).coerceAtLeast(gap)
        }
        return IntOffset(x, y)
    }
}

@Composable
fun AeroDialog(
    title: String,
    dismiss: () -> Unit,
    actions: (@Composable RowScope.() -> Unit)? = null,
    wide: Boolean = false,
    scrollContent: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val motion = ValueAnimator.areAnimatorsEnabled()
    var closing by remember { mutableStateOf(false) }
    var panelBounds by remember { mutableStateOf(Rect.Zero) }
    val exit: (() -> Unit) -> Unit = { after ->
        if (!closing) {
            closing = true
            scope.launch {
                progress.animateTo(0f, tween(if (motion) 140 else 0, easing = AeroEase))
                after()
                closing = false
            }
        }
    }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(if (motion) 200 else 0, easing = AeroEase)) }
    Dialog(onDismissRequest = { exit(dismiss) }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
        SideEffect {
            dialogWindow?.apply {
                setWindowAnimations(0)
                setDimAmount(0f)
            }
        }
        val dismissLatest by rememberUpdatedState { exit(dismiss) }
        CompositionLocalProvider(DialogClose provides exit) {
            BoxWithConstraints(Modifier.fillMaxSize()
                .drawBehind { drawRect(Color.Black, alpha = .62f * progress.value) }
                .pointerInput(Unit) { detectTapGestures { if (!panelBounds.contains(it)) dismissLatest() } }
                .padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
                val height = maxHeight
                Column(Modifier.widthIn(max = if (wide) 720.dp else 520.dp).fillMaxWidth().heightIn(max = height)
                    .graphicsLayer {
                        alpha = progress.value
                        val scale = if (motion) .96f + .04f * progress.value else 1f
                        scaleX = scale
                        scaleY = scale
                    }.onGloballyPositioned { panelBounds = it.boundsInRoot() }
                    .glass().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(title, color = Ink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Column(Modifier.weight(1f, fill = false).then(if (scrollContent) Modifier.deckScroll(rememberScrollState()) else Modifier),
                        verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
                    if (actions != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), content = actions)
                }
            }
        }
    }
}

@Composable
fun Flip(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 42.dp).clickable(
        interactionSource = remember { MutableInteractionSource() }, indication = null,
        role = Role.Switch, onClick = { change(!checked) }),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Ink, fontSize = 14.sp)
        Switch(checked, onCheckedChange = null, colors = SwitchDefaults.colors(
            checkedTrackColor = Color(0xFF255258), checkedThumbColor = Aqua, checkedBorderColor = Aqua.copy(alpha = .72f),
            uncheckedTrackColor = Midnight, uncheckedThumbColor = SoftInk.copy(alpha = .72f), uncheckedBorderColor = Edge,
        ))
    }
}
