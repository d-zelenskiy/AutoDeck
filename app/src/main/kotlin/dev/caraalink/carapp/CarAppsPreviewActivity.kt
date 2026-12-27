package dev.caraalink.carapp

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import dev.caraalink.ui.applyImmersiveFullscreen

/**
 * On-phone Car Apps preview: the standalone host without a car, Android Auto or gearhead.
 * Lets the driver check the UI and hosted Car App Library apps directly on the phone.
 */
class CarAppsPreviewActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(dev.caraalink.settings.AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyImmersiveFullscreen(window)
        val cfg = resources.configuration
        setContent {
            val runtime = remember {
                CarAppsRuntime(
                    context = applicationContext,
                    screenWidthDp = cfg.screenWidthDp,
                    screenHeightDp = cfg.screenHeightDp,
                    densityDpi = cfg.densityDpi,
                    night = (cfg.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                        android.content.res.Configuration.UI_MODE_NIGHT_YES,
                )
            }
            DisposableEffect(runtime) {
                onDispose { runtime.releaseAll() }
            }
            CarAppsTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    CarAppsScreen(runtime, onExit = { finish() })
                }
            }
        }
    }
}
