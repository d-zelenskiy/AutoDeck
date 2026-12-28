package dev.caraalink.carapp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.core.graphics.drawable.toBitmap

/**
 * Loads app icons as full-bleed bitmaps that AutoDeck masks with its own icon shape.
 *
 * Adaptive icons are normally drawn with the launcher's mask already applied, leaving transparent
 * corners. Drawing the background and foreground layers unmasked fills the whole square with the
 * app's background, so clipping it to circle/squircle/rounded/square produces a properly shaped
 * icon instead of a clipped rounded-square tile.
 */
object AppIcons {
    /**
     * Loads [packageName]'s icon at [sizePx] without the system launcher's icon mask. Some OEM
     * skins (Honor/MagicOS) return a pre-masked `BitmapDrawable` from `PackageManager` and even
     * from `Resources.getDrawable`; this reads the icon resource directly instead.
     */
    fun load(context: Context, packageName: String, sizePx: Int = 128): Bitmap? {
        val drawable = loadRawDrawable(context, packageName)
            ?: runCatching { context.packageManager.getApplicationIcon(packageName) }.getOrNull()
        return bitmap(drawable, sizePx)
    }

    /** The app's own icon drawable, bypassing any launcher mask the system injects. */
    fun loadRawDrawable(context: Context, packageName: String): Drawable? {
        val pm = context.packageManager
        val info = runCatching { pm.getApplicationInfo(packageName, 0) }.getOrNull() ?: return null
        val resId = info.icon
        if (resId == 0) return null
        val res = runCatching { pm.getResourcesForApplication(packageName) }.getOrNull() ?: return null
        // XML icon resources (adaptive-icon, vector, layer-list…) decode to their real drawable.
        return runCatching {
            res.getXml(resId).use { parser -> Drawable.createFromXml(res, parser) }
        }.getOrNull() ?: runCatching {
            // Legacy bitmap icon resources: decode the raw entry so the OEM theme doesn't mask it.
            res.openRawResource(resId).use { stream ->
                BitmapFactory.decodeResourceStream(res, null, stream, null, null)?.let { BitmapDrawable(res, it) }
            }
        }.getOrNull()
    }

    fun bitmap(drawable: Drawable?, sizePx: Int): Bitmap? {
        if (drawable == null) return null
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && drawable is AdaptiveIconDrawable) {
                val background = drawable.background
                val foreground = drawable.foreground
                if (background != null || foreground != null) {
                    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                    val canvas = Canvas(bmp)
                    // Adaptive layers cover a 108dp canvas whose central 72dp are the visible
                    // viewport. Draw them 1.5x and centered (matching AdaptiveIconDrawable's
                    // DEFAULT_VIEW_PORT_SCALE = 2/3) so that viewport fills sizePx.
                    val inset = sizePx / 4
                    background?.let {
                        it.setBounds(-inset, -inset, sizePx + inset, sizePx + inset)
                        it.draw(canvas)
                    }
                    foreground?.let {
                        it.setBounds(-inset, -inset, sizePx + inset, sizePx + inset)
                        it.draw(canvas)
                    }
                    return@runCatching bmp
                }
            }
            drawable.toBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        }.getOrNull()
    }
}
