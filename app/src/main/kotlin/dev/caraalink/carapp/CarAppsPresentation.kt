package dev.caraalink.carapp

import android.app.Presentation
import android.content.Context
import android.os.Bundle
import android.view.Display
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import dev.caraalink.carapp.fauto.Settings
import dev.caraalink.carapp.fauto.host.CarRuntime
import dev.caraalink.carapp.fauto.media.MediaHub
import dev.caraalink.carapp.fauto.ui.car.CarScreen
import dev.caraalink.media.PlaybackStopper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.math.roundToInt

/**
 * Car screen in standalone Car Apps mode. A Presentation is not an Activity, so Compose gets
 * its lifecycle/saved-state/view-model/back-dispatcher owners from this class.
 */
class CarAppsPresentation(
    context: Context,
    display: Display,
    private val onExit: () -> Unit,
) : Presentation(context, display), LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner,
    OnBackPressedDispatcherOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)
    private val backDispatcher = OnBackPressedDispatcher()

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val onBackPressedDispatcher: OnBackPressedDispatcher get() = backDispatcher

    private var runtime: CarRuntime? = null
    private var hostEnv: CarAppsHostEnvironment? = null
    private var scope: CoroutineScope? = null
    private var composeView: ComposeView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        val cfg = resources.configuration
        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = appScope
        val media = MediaHub(context, appScope)
        val settings = Settings(context)
        val rt = CarRuntime(
            context = context.applicationContext,
            scope = appScope,
            settings = settings,
            media = media,
            ownsMedia = true,
            primary = true,
            phoneScreenAllowed = false,
        )
        val initial = readDisplayConfig()
        rt.updateDisplayConfig(initial.widthDp, initial.heightDp, initial.densityDpi)
        rt.carNightMode((cfg.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES)
        rt.start()
        // Real-car host environment: microphone, GPS location/heading/speed, sensors, night mode.
        hostEnv = CarAppsHostEnvironment(context, rt)
        runtime = rt
        rt.onCarAttached()
        val view = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool)
            setViewTreeLifecycleOwner(this@CarAppsPresentation)
            setViewTreeViewModelStoreOwner(this@CarAppsPresentation)
            setViewTreeSavedStateRegistryOwner(this@CarAppsPresentation)
            setViewTreeOnBackPressedDispatcherOwner(this@CarAppsPresentation)
            setContent {
                val configuration = LocalConfiguration.current
                val density = LocalDensity.current
                // Configuration/density are keys so window/display changes recompose; the config
                // itself comes from the same helper as onDisplayChanged()/CarDisplay's sync.
                LaunchedEffect(configuration.screenWidthDp, configuration.screenHeightDp, configuration.densityDpi, density.density) {
                    syncDisplayConfig()
                }
                rt.Root(Modifier.fillMaxSize())
            }
        }
        composeView = view
        setContentView(view)
    }

    override fun onDisplayChanged() {
        super.onDisplayChanged()
        syncDisplayConfig()
    }

    private data class DisplayConfig(val widthDp: Int, val heightDp: Int, val densityDpi: Int)

    /** Single source for the Presentation display's metrics, rounded the same way in every caller. */
    private fun readDisplayConfig(): DisplayConfig {
        val dm = resources.displayMetrics
        val cfg = resources.configuration
        val baseDensity = dm.density.takeIf { it > 0f } ?: 1f
        val widthDp = (dm.widthPixels / baseDensity).roundToInt().takeIf { it > 0 } ?: cfg.screenWidthDp
        val heightDp = (dm.heightPixels / baseDensity).roundToInt().takeIf { it > 0 } ?: cfg.screenHeightDp
        val dpi = dm.densityDpi.takeIf { it > 0 } ?: cfg.densityDpi
        return DisplayConfig(widthDp, heightDp, dpi)
    }

    /** Reads the Presentation display's current metrics and pushes them to the runtime. */
    fun syncDisplayConfig() {
        val rt = runtime ?: return
        val current = readDisplayConfig()
        rt.updateDisplayConfig(current.widthDp, current.heightDp, current.densityDpi)
    }

    override fun onStart() {
        super.onStart()
        hostEnv?.start()
        if (lifecycleRegistry.currentState == Lifecycle.State.CREATED) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        }
        if (lifecycleRegistry.currentState == Lifecycle.State.STARTED) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
    }

    override fun onStop() {
        hostEnv?.stop()
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        }
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
        super.onStop()
    }

    override fun dismiss() {
        runCatching { composeView?.disposeComposition() }
        composeView = null
        runCatching { hostEnv?.stop() }
        hostEnv = null
        runCatching { runtime?.stop() }
        runtime = null
        // Detaching the car presentation silences whatever was still playing (all media sessions,
        // like the AA session's disconnect hook).
        runCatching { PlaybackStopper.pauseActiveMedia(context.applicationContext) }
        scope?.cancel()
        scope = null
        runCatching { lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY) }
        runCatching { store.clear() }
        super.dismiss()
    }

    /** Car's hardware Back key: pops the hosted app/screen, or exits via [onExit] from home. */
    fun handleBack() {
        // Give Compose screens (media back stack/queue/overflow panels) the first chance.
        if (backDispatcher.hasEnabledCallbacks()) {
            backDispatcher.onBackPressed()
            return
        }
        val rt = runtime ?: return
        if (rt.ui.screen == CarScreen.Dashboard && rt.ui.assistantAppId == null && !rt.ui.assistantVoice) {
            onExit()
            return
        }
        rt.back()
    }

    /** Car's hardware HOME key: returns to the Car Apps home screen. */
    fun handleHome(): Boolean {
        val rt = runtime ?: return false
        rt.actions.goHome()
        return true
    }
}
