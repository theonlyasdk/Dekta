package app.dekta

import android.Manifest
import android.app.Application
import android.content.Intent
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
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.compose.runtime.saveable.rememberSaveable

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
    private var dimmed = false
    private var awake = false
    private var visible = false
    private val dim = Runnable {
        if (visible && dimEnabled) {
            dimmed = true
            window.attributes = window.attributes.apply { screenBrightness = .12f }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        immersive()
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
        if (hasFocus) immersive()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        scheduleDim()
    }

    private fun immersive() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    protected fun applyPower(keepAwake: Boolean, dimOnIdle: Boolean) {
        if (awake != keepAwake) {
            awake = keepAwake
            if (awake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        if (dimEnabled != dimOnIdle) {
            dimEnabled = dimOnIdle
            scheduleDim()
        }
    }

    private fun scheduleDim() {
        handler.removeCallbacks(dim)
        if (dimmed) {
            dimmed = false
            window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        }
        if (visible && dimEnabled) handler.postDelayed(dim, 90_000)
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
            DektaTheme {
                deck?.let {
                    DeckHome(model, it, requestNetwork = {
                        if (Build.VERSION.SDK_INT >= 37) {
                            if (hasLocalPermission()) {
                                model.retry()
                            } else request.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                        }
                    }, awake = ::applyPower, openSettings = {
                        settings.launch(Intent(context, SettingsActivity::class.java))
                    }, pairingRequest = pairFromSettings)
                } ?: AeroBackground()
            }
        }
    }

    private fun hasLocalPermission() = Build.VERSION.SDK_INT < 37 ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
}
