package dev.caraalink.carapp

import android.os.Bundle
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
        runtime.screenWidthDp = (dm.widthPixels / dm.density).toInt()
        runtime.screenHeightDp = (dm.heightPixels / dm.density).toInt()
        runtime.densityDpi = dm.densityDpi
        runtime.carNightMode((resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES)
        runtime.exitToCar = { finish() }
        runtime.start()
        setContent { runtime.Root(Modifier.fillMaxSize()) }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (runtime.ui.screen == CarScreen.Dashboard && runtime.ui.assistantAppId == null) finish() else runtime.back()
            }
        })
    }

    override fun onDestroy() {
        runCatching { runtime.stop() }
        super.onDestroy()
    }
}
