package dev.caraalink.settings

import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.core.view.WindowCompat
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import dev.caraalink.desktop.LauncherTheme
import dev.caraalink.ui.DashThemeDialog
import dev.caraalink.ui.theme.AaBridgeTheme

class SettingsActivity : AppCompatActivity() {

    companion object {
        /** One DayNight style per launcher palette (index matches AppSettings.carLauncherTheme). */
        private val THEME_STYLES = intArrayOf(
            dev.caraalink.R.style.Theme_CarAALink_Settings,
            dev.caraalink.R.style.Theme_CarAALink_Settings_Theme1,
            dev.caraalink.R.style.Theme_CarAALink_Settings_Theme2,
            dev.caraalink.R.style.Theme_CarAALink_Settings_Theme3,
        )
    }

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        applyTheme()
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars =
            !AppSettings.carLauncherDark(this)
        if (savedInstanceState == null) {
            supportFragmentManager
                .beginTransaction()
                .replace(android.R.id.content, RootPreferenceFragment())
                .commit()
        }
    }

    /** Match the phone app's dark/light mode and launcher palette before views are inflated. */
    private fun applyTheme() {
        delegate.localNightMode = if (AppSettings.carLauncherDark(this)) {
            AppCompatDelegate.MODE_NIGHT_YES
        } else {
            AppCompatDelegate.MODE_NIGHT_NO
        }
        val themeId = AppSettings.carLauncherTheme(this).coerceIn(0, THEME_STYLES.lastIndex)
        setTheme(THEME_STYLES[themeId])
    }

    class RootPreferenceFragment : PreferenceFragmentCompat() {

        // AA has no mid-session resolution/DPI renegotiation (confirmed --
        // see claude/roadmap.md): the only way a changed setting here takes
        // effect on an already-running AA session is a full reconnect,
        // which CarSession arms dev.caraalink.aa.AaReconnectBus to do.
        private val videoSettingKeys = setOf(
            "car_orientation", "video_resolution_mode", "video_resolution_custom_width",
            "video_resolution_custom_height", "video_frame_rate", "video_dpi_auto", "video_dpi_manual",
            "aa_auto_crop", "video_downscale_720p",
        )
        private val prefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key in videoSettingKeys) {
                updateDpiSummary()
                val reconnect = dev.caraalink.aa.AaReconnectBus.onVideoSettingsChanged
                if (reconnect != null) {
                    Toast.makeText(requireContext(), dev.caraalink.R.string.settings_reconnecting_aa, Toast.LENGTH_SHORT).show()
                    reconnect()
                }
            }
        }

        override fun onResume() {
            super.onResume()
            updateThemeSummary()
            preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(prefsListener)
        }

        override fun onPause() {
            preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(prefsListener)
            super.onPause()
        }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(dev.caraalink.R.xml.root_preferences, rootKey)
            updateDpiSummary()
            updateThemeSummary()

            findPreference<Preference>("car_theme")?.setOnPreferenceClickListener {
                showThemeDialog()
                true
            }
            findPreference<Preference>("developer_tools")?.setOnPreferenceClickListener {
                startActivity(Intent(requireContext(), dev.caraalink.diagnostics.DeveloperToolsActivity::class.java))
                true
            }
            findPreference<Preference>("car_profiles")?.setOnPreferenceClickListener {
                showCarProfilesDialog()
                true
            }
            findPreference<Preference>("open_hud")?.setOnPreferenceClickListener {
                startActivity(Intent(requireContext(), dev.caraalink.desktop.CarLauncherActivity::class.java))
                true
            }
        }

        /** Same theme picker as the main app, hosted in a transparent dialog so it can match its palette. */
        private fun showThemeDialog() {
            val activity = requireActivity()
            val initialTheme = AppSettings.carLauncherTheme(activity)
            val initialDark = AppSettings.carLauncherDark(activity)
            val dialog = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar).apply {
                setOnDismissListener {
                    updateThemeSummary()
                    // Re-run onCreate so the DayNight mode and palette style take effect on the
                    // already-inflated preference screen (and its status bar contrast).
                    if (initialTheme != AppSettings.carLauncherTheme(activity) ||
                        initialDark != AppSettings.carLauncherDark(activity)
                    ) {
                        activity.recreate()
                    }
                }
            }
            val composeView = ComposeView(activity).apply {
                setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                setContent {
                    AaBridgeTheme {
                        // AaBridgeTheme recomposes on theme/dark preference changes, so the
                        // picker and its swatches update immediately on every tap.
                        DashThemeDialog(
                            title = stringResource(dev.caraalink.R.string.settings_car_theme),
                            themeId = AppSettings.carLauncherTheme(context),
                            dark = AppSettings.carLauncherDark(context),
                            onDarkChange = { AppSettings.setCarLauncherDark(context, it) },
                            onThemeChange = { AppSettings.setCarLauncherTheme(context, it) },
                            onDismiss = { dialog.dismiss() },
                        )
                    }
                }
            }
            dialog.setContentView(composeView)
            dialog.window?.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
            )
            dialog.show()
        }

        private fun updateThemeSummary() {
            val context = requireContext()
            val themeId = AppSettings.carLauncherTheme(context)
            val dark = AppSettings.carLauncherDark(context)
            val themeLabel = context.getString(LauncherTheme.all[themeId.coerceIn(0, 3)].nameRes)
            val modeLabel = context.getString(
                if (dark) dev.caraalink.R.string.theme_mode_dark_short else dev.caraalink.R.string.theme_mode_light_short
            )
            findPreference<Preference>("car_theme")?.summary =
                context.getString(dev.caraalink.R.string.theme_summary, themeLabel, modeLabel)
        }

        private fun showCarProfilesDialog() {
            val context = requireContext()
            val profiles = CarProfiles.listProfiles(context)
            val items = (profiles + context.getString(dev.caraalink.R.string.car_profiles_save_new)).toTypedArray()
            android.app.AlertDialog.Builder(context)
                .setTitle(dev.caraalink.R.string.car_profiles_title)
                .setItems(items) { _, index ->
                    if (index == profiles.size) {
                        promptSaveProfile()
                    } else {
                        showProfileActionsDialog(profiles[index])
                    }
                }
                .setNegativeButton(dev.caraalink.R.string.close, null)
                .show()
        }

        private fun promptSaveProfile() {
            val context = requireContext()
            val input = android.widget.EditText(context).apply { hint = context.getString(dev.caraalink.R.string.car_profiles_name_hint) }
            android.app.AlertDialog.Builder(context)
                .setTitle(dev.caraalink.R.string.car_profiles_save_title)
                .setView(input)
                .setPositiveButton(dev.caraalink.R.string.save) { _, _ ->
                    val name = input.text.toString().trim()
                    if (name.isNotEmpty()) {
                        CarProfiles.saveProfile(context, name)
                        Toast.makeText(context, context.getString(dev.caraalink.R.string.car_profiles_saved, name), Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton(dev.caraalink.R.string.cancel, null)
                .show()
        }

        private fun showProfileActionsDialog(name: String) {
            val context = requireContext()
            android.app.AlertDialog.Builder(context)
                .setTitle(name)
                .setItems(arrayOf(
                    context.getString(dev.caraalink.R.string.car_profiles_load),
                    context.getString(dev.caraalink.R.string.car_profiles_delete),
                )) { _, which ->
                    if (which == 0) {
                        CarProfiles.loadProfile(context, name)
                        Toast.makeText(context, context.getString(dev.caraalink.R.string.car_profiles_loaded, name), Toast.LENGTH_SHORT).show()
                    } else {
                        CarProfiles.deleteProfile(context, name)
                        Toast.makeText(context, context.getString(dev.caraalink.R.string.car_profiles_deleted, name), Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton(dev.caraalink.R.string.cancel, null)
                .show()
        }

        /**
         * Shows the actual computed density values: auto density scales with the frame
         * resolution, which can differ between the Car Preview configuration and the real
         * car configuration (e.g. when "downscale to 720p" is on), so show both when they
         * differ. Manual always reports the saved (clamped) manual value.
         */
        private fun updateDpiSummary() {
            val context = requireContext()
            val preview = dev.caraalink.aa.AaServiceDiscovery.configFromSettings(context, preview = true)
            val car = dev.caraalink.aa.AaServiceDiscovery.configFromSettings(context, preview = false)
            val autoSummary = if (preview.density == car.density) {
                context.getString(dev.caraalink.R.string.dpi_auto_summary, preview.density)
            } else {
                context.getString(dev.caraalink.R.string.dpi_auto_summary_split, preview.density, car.density)
            }
            findPreference<androidx.preference.SwitchPreferenceCompat>("video_dpi_auto")?.summary = autoSummary
            findPreference<Preference>("video_dpi_manual")?.summary =
                context.getString(dev.caraalink.R.string.dpi_manual_summary, AppSettings.manualVideoDpi(context))
        }
    }
}
