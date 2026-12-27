package dev.caraalink.carapp

import android.app.Presentation
import android.content.Context
import android.os.Bundle
import android.view.Display
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.ui.platform.ComposeView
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

    private var runtime: CarAppsRuntime? = null
    private var composeView: ComposeView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        val cfg = resources.configuration
        val rt = CarAppsRuntime(
            context = context,
            screenWidthDp = cfg.screenWidthDp,
            screenHeightDp = cfg.screenHeightDp,
            densityDpi = cfg.densityDpi,
            night = (cfg.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES,
        )
        runtime = rt
        val view = ComposeView(context).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindowOrReleasedFromPool)
            setViewTreeLifecycleOwner(this@CarAppsPresentation)
            setViewTreeViewModelStoreOwner(this@CarAppsPresentation)
            setViewTreeSavedStateRegistryOwner(this@CarAppsPresentation)
            setViewTreeOnBackPressedDispatcherOwner(this@CarAppsPresentation)
            setContent {
                CarAppsTheme {
                    CarAppsScreen(rt, onExit)
                }
            }
        }
        composeView = view
        setContentView(view)
    }

    override fun onStart() {
        super.onStart()
        if (lifecycleRegistry.currentState == Lifecycle.State.CREATED) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        }
        if (lifecycleRegistry.currentState == Lifecycle.State.STARTED) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
    }

    override fun onStop() {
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
        runtime?.releaseAll()
        runtime = null
        runCatching { lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY) }
        runCatching { store.clear() }
        super.dismiss()
    }

    /** Car's hardware Back key: pops the hosted app/list, or exits via [onExit]. */
    fun handleBack() {
        backDispatcher.onBackPressed()
    }

    /** Car's hardware HOME key: returns to the Car Apps home screen. */
    fun handleHome(): Boolean = runtime?.onHomeKey?.invoke() ?: false
}
