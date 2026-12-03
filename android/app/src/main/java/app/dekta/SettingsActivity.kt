package app.dekta

import android.animation.ValueAnimator
import android.app.Activity
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

class SettingsActivity : DektaActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val model = deckModel
            val local by model.deck.collectAsStateWithLifecycle()
            val link by model.connection.link.collectAsStateWithLifecycle()
            val scope = rememberCoroutineScope()
            val motion = ValueAnimator.areAnimatorsEnabled()
            val visibility = remember { Animatable(0f) }
            var closing by remember { mutableStateOf(false) }

            fun close(pair: Boolean) {
                if (closing) return
                closing = true
                scope.launch {
                    visibility.animateTo(0f, tween(if (motion) 135 else 0))
                    if (pair) setResult(PAIR_PC)
                    finish()
                }
            }

            LaunchedEffect(Unit) { visibility.animateTo(1f, tween(if (motion) 185 else 0)) }
            BackHandler { close(false) }
            DektaTheme {
                Box(Modifier.fillMaxSize()) {
                    AeroBackground()
                    local?.let { deck ->
                        SideEffect { applyPower(link.status == LinkStatus.Online && deck.preferences.keepAwake, deck.preferences.dimIdle) }
                        SettingsScreen(model, deck, link, { close(false) }, { close(true) },
                            Modifier.graphicsLayer {
                                alpha = visibility.value
                                translationX = if (motion) 8.dp.toPx() * (1f - visibility.value) else 0f
                            })
                    }
                }
            }
        }
    }

    companion object { const val PAIR_PC = Activity.RESULT_FIRST_USER }
}

private enum class SettingsTab(val label: String, val glyph: ImageVector) {
    Feedback("Feedback", Icons.Rounded.Tune),
    Display("Display", Icons.Rounded.Brightness6),
    Deck("Deck files", Icons.Rounded.Dashboard),
    PC("PC", Icons.Rounded.Monitor),
}

@Composable
private fun SettingsScreen(
    model: DeckViewModel,
    deck: LocalDeck,
    link: Link,
    close: () -> Unit,
    pair: () -> Unit,
    modifier: Modifier,
) {
    var selected by rememberSaveable { mutableStateOf(SettingsTab.Feedback) }
    var confirmImport by rememberSaveable { mutableStateOf(false) }
    var confirmForget by rememberSaveable { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(model::exportTo) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(model::importFrom) }

    BoxWithConstraints(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(12.dp)) {
        val railWidth = (maxWidth * .26f).coerceIn(116.dp, 192.dp)
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.width(railWidth).fillMaxHeight()
                .background(Color(0x66152136), RoundedCornerShape(20.dp)).padding(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    ToolbarIcon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onClick = close)
                    Text("Settings", color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(10.dp))
                Column(Modifier.fillMaxWidth().selectableGroup().deckScroll(rememberScrollState())) {
                    SettingsTab.entries.forEach { tab ->
                        SettingsTabRow(tab, selected == tab) {
                            selected = tab
                            confirmForget = false
                            confirmImport = false
                        }
                    }
                }
            }

            AnimatedContent(selected, Modifier.weight(1f).fillMaxHeight(), transitionSpec = {
                fadeIn(tween(155, delayMillis = 25)) togetherWith fadeOut(tween(90))
            }, label = "Settings tab") { tab ->
                Column(Modifier.fillMaxSize().glass().padding(18.dp).deckScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text(tab.label, color = Ink, fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-.35).sp)
                    when (tab) {
                        SettingsTab.Feedback -> {
                            Flip("Haptics", deck.preferences.haptics) { value -> model.settings { it.copy(haptics = value) } }
                            Flip("Click sound", deck.preferences.sound) { value -> model.settings { it.copy(sound = value) } }
                        }
                        SettingsTab.Display -> {
                            Flip("Keep awake", deck.preferences.keepAwake) { value -> model.settings { it.copy(keepAwake = value) } }
                            Flip("Dim on idle", deck.preferences.dimIdle) { value -> model.settings { it.copy(dimIdle = value) } }
                        }
                        SettingsTab.Deck -> {
                            Control("Export JSON") { export.launch("dekta.json") }
                            Control(if (confirmImport) "Replace deck…" else "Import JSON") {
                                if (confirmImport) {
                                    confirmImport = false
                                    import.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                                } else confirmImport = true
                            }
                        }
                        SettingsTab.PC -> {
                            val status = when (link.status) {
                                LinkStatus.Online -> "Connected"
                                LinkStatus.Connecting -> "Connecting"
                                LinkStatus.Waiting -> "Approve on PC"
                                LinkStatus.Offline -> link.problem ?: "Disconnected"
                            }
                            Text(status, fontSize = 13.sp, color = if (link.status == LinkStatus.Online) Tint.Lime.color else SoftInk)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Control("Scan QR", tint = Aqua, onClick = pair)
                                if (deck.pairing != null) Control(
                                    if (confirmForget) "Confirm forget" else "Forget PC", tint = Tint.Red.color,
                                ) {
                                    if (confirmForget) { model.forget(); confirmForget = false } else confirmForget = true
                                }
                            }
                        }
                    }
                }
            }
        }
        Notice(model, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
    }
}

@Composable
private fun SettingsTabRow(tab: SettingsTab, active: Boolean, select: () -> Unit) {
    val signal = animateFloatAsState(if (active) 1f else 0f, tween(145), label = "Tab indicator")
    Row(Modifier.fillMaxWidth().heightIn(min = 47.dp).selectable(active, role = Role.Tab, onClick = select),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(2.dp).height(23.dp).graphicsLayer { alpha = signal.value }
            .background(Aqua, RoundedCornerShape(2.dp)))
        Spacer(Modifier.width(10.dp))
        Icon(tab.glyph, null, Modifier.size(16.dp), tint = if (active) Aqua else SoftInk)
        Spacer(Modifier.width(8.dp))
        Text(tab.label, color = if (active) Ink else SoftInk, fontSize = 13.sp, letterSpacing = 0.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
