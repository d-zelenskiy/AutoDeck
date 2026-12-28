package dev.caraalink.carapp

import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import dev.caraalink.carapp.fauto.Settings
import dev.caraalink.carapp.fauto.host.CarRuntime
import dev.caraalink.carapp.fauto.media.MediaHub
import dev.caraalink.carapp.fauto.ui.car.CarScreen
import dev.caraalink.ui.AutoPermissionPrompt
import dev.caraalink.carapp.fauto.ui.theme.PhoneTheme
import dev.caraalink.ui.applyImmersiveFullscreen

/**
 * On-phone standalone car shell preview: the whole F-Auto-style launcher, media, notifications
 * and Car App Library host without a car, Android Auto or gearhead.
 */
class CarAppsPreviewActivity : ComponentActivity() {
    private lateinit var runtime: CarRuntime

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(dev.caraalink.settings.AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dev.caraalink.carapp.fauto.ui.car.PhoneStatusMonitor.start(this)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        applyImmersiveFullscreen(window)
        runtime = CarRuntime(
            context = this,
            scope = lifecycleScope,
            settings = Settings(this),
            media = MediaHub(this, lifecycleScope),
            ownsMedia = true,
            primary = false,
            phoneScreenAllowed = false,
        )
        val dm = resources.displayMetrics
        runtime.screenWidthDp = CAR_PREVIEW_WIDTH_DP.toInt()
        runtime.screenHeightDp = CAR_PREVIEW_HEIGHT_DP.toInt()
        // Match the density CarPreviewCanvas renders with, so hosted Car App Library apps and map
        // surfaces get the same scale as the surrounding car UI.
        val wDp = dm.widthPixels / dm.density
        val hDp = dm.heightPixels / dm.density
        val previewScale = minOf(maxOf(wDp, hDp) / CAR_PREVIEW_WIDTH_DP, minOf(wDp, hDp) / CAR_PREVIEW_HEIGHT_DP)
            .takeIf { it.isFinite() && it > 0f } ?: 1f
        runtime.densityDpi = (dm.densityDpi * previewScale).toInt().coerceAtLeast(120)
        runtime.carNightMode((resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES)
        runtime.exitToCar = { finish() }
        runtime.start()
        setContent {
            PhoneTheme(dark = true) {
                AutoPermissionPrompt {
                    CarPreviewCanvas {
                        runtime.Root(Modifier.fillMaxSize())
                    }
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (runtime.ui.screen == CarScreen.Dashboard && runtime.ui.assistantAppId == null) finish() else runtime.back()
            }
        })
    }

    override fun onDestroy() {
        dev.caraalink.carapp.fauto.ui.car.PhoneStatusMonitor.stop()
        runCatching { runtime.stop() }
        super.onDestroy()
    }
}
