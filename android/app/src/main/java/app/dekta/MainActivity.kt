package app.dekta

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class DektaApplication : Application(), ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
    val deckModel by lazy {
        ViewModelProvider(this, ViewModelProvider.AndroidViewModelFactory.getInstance(this))[DeckViewModel::class.java]
    }

    override fun onCreate() {
        super.onCreate()
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = deckModel.resumed(true)
            override fun onStop(owner: LifecycleOwner) = deckModel.resumed(false)
        })
    }
}

abstract class DektaActivity : ComponentActivity() {
    protected val deckModel get() = (application as DektaApplication).deckModel
    private val handler = Handler(Looper.getMainLooper())
    private var dimEnabled = false
    private var dimDelayMs = IdleDelay.Medium.ms
    private var dimmed = false
    private var awake = false
    private var visible = false
    private var lightBars = false
    private var immersiveEnabled = true
    private var portraitAllowed: Boolean? = null
    private val dim = Runnable {
        if (visible && dimEnabled) {
            dimmed = true
            window.attributes = window.attributes.apply { screenBrightness = .12f }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        applySystemBars()
    }

    override fun onStart() {
        super.onStart()
        visible = true
        scheduleDim()
    }

    override fun onStop() {
        visible = false
        scheduleDim()
        super.onStop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applySystemBars()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        scheduleDim()
    }

    private fun applySystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = lightBars
            isAppearanceLightNavigationBars = lightBars
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (immersiveEnabled) hide(WindowInsetsCompat.Type.systemBars())
            else show(WindowInsetsCompat.Type.systemBars())
        }
    }

    protected fun applyDisplayPreferences(
        darkTheme: Boolean,
        immersive: Boolean,
        allowPortrait: Boolean?,
    ) {
        val light = !darkTheme
        if (lightBars != light || immersiveEnabled != immersive) {
            lightBars = light
            immersiveEnabled = immersive
            applySystemBars()
        }
        if (allowPortrait != null && portraitAllowed != allowPortrait) {
            portraitAllowed = allowPortrait
            requestedOrientation = if (allowPortrait) {
                ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            } else {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            }
        }
    }

    protected fun applyPower(keepAwake: Boolean, dimOnIdle: Boolean, delayMs: Long = IdleDelay.Medium.ms) {
        if (awake != keepAwake) {
            awake = keepAwake
            if (awake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        if (dimEnabled != dimOnIdle || dimDelayMs != delayMs) {
            dimEnabled = dimOnIdle
            dimDelayMs = delayMs
            scheduleDim()
        }
    }

    private fun scheduleDim() {
        handler.removeCallbacks(dim)
        if (dimmed) {
            dimmed = false
            window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
        if (visible && dimEnabled) handler.postDelayed(dim, dimDelayMs)
    }
}

class MainActivity : DektaActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val model = deckModel
            val deck by model.deck.collectAsStateWithLifecycle()
            val context = LocalContext.current
            var pairFromSettings by rememberSaveable { mutableIntStateOf(0) }
            val settings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                if (result.resultCode == SettingsActivity.PAIR_PC) pairFromSettings++
            }
            val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (granted) model.retry() else model.showNotice("LAN permission denied")
            }
            val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner, model) {
                val listener = object : DefaultLifecycleObserver {
                    override fun onResume(owner: LifecycleOwner) {
                        model.resumed(true)
                        if (model.connection.link.value.needsLanPermission && hasLocalPermission()) model.retry()
                    }
                }
                lifecycleOwner.lifecycle.addObserver(listener)
                onDispose { lifecycleOwner.lifecycle.removeObserver(listener) }
            }
            val preferences = deck?.preferences ?: Preferences()
            val systemDark = isSystemInDarkTheme()
            val darkTheme = when (preferences.theme) {
                ThemeMode.System -> systemDark
                ThemeMode.Dark -> true
                ThemeMode.Light -> false
            }
            SideEffect {
                applyDisplayPreferences(darkTheme, preferences.immersive, deck?.preferences?.allowPortrait)
            }
            DektaTheme(
                themeMode = preferences.theme,
                dynamicColor = preferences.dynamicColor,
                oledBlack = preferences.oledBlack,
                animations = preferences.animations,
            ) {
                deck?.let {
                    DeckHome(model, it, requestNetwork = {
                        if (Build.VERSION.SDK_INT >= 37) {
                            if (hasLocalPermission()) {
                                model.retry()
                            } else request.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                        }
                    }, awake = { keep, dim ->
                        applyPower(keep, dim, it.preferences.idleDelay.ms)
                    }, openSettings = {
                        settings.launch(Intent(context, SettingsActivity::class.java))
                    }, pairingRequest = pairFromSettings)
                } ?: Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {}
            }
        }
    }

    private fun hasLocalPermission() = Build.VERSION.SDK_INT < 37 ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
}
