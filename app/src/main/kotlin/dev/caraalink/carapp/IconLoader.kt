package dev.caraalink.carapp

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Process
import android.util.LruCache
import androidx.car.app.model.CarIcon
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.graphics.drawable.IconCompat
import androidx.core.graphics.drawable.toBitmap

/**
 * Loads car app icons. Resource icons live in the app's own package, so they're resolved
 * against its resources, with the car's configuration (night mode, density) rather than the
 * phone's: apps ship -night and density variants for the car. URI icons rely on the app
 * granting us read access (it does so for the host package it handshook with); they are only opened
 * when the owning app's package is known and the URI passes [iconUriAllowed].
 */
class IconLoader(private val context: Context, private val env: HostEnvironment) {
    private val cache = object : LruCache<String, ImageBitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }
    /** Package contexts by "package:night:dpi" (creating one parses the APK's resource table). */
    private val packageContexts = HashMap<String, Context>()

    /** [owner] is the package that supplied [icon]; without it URI icons are not loaded. */
    fun load(icon: CarIcon, sizePx: Int, owner: String?): ImageBitmap? {
        val ic = icon.icon ?: return null
        val night = env.night
        val key = when (ic.type) {
            IconCompat.TYPE_RESOURCE -> "res:${ic.resPackage}:${ic.resId}:$sizePx:${if (night) "night" else "day"}"
            IconCompat.TYPE_URI, IconCompat.TYPE_URI_ADAPTIVE_BITMAP -> "uri:$owner:${ic.uri}:$sizePx"
            else -> "obj:${System.identityHashCode(ic)}:$sizePx"
        }
        cache.get(key)?.let { return it }
        val drawable = runCatching {
            if (ic.type == IconCompat.TYPE_RESOURCE) {
                val pkgContext = packageContext(ic.resPackage, night)
                androidx.core.content.res.ResourcesCompat.getDrawable(pkgContext.resources, ic.resId, pkgContext.theme)
            } else {
                if (ic.type == IconCompat.TYPE_URI || ic.type == IconCompat.TYPE_URI_ADAPTIVE_BITMAP) {
                    require(iconUriAllowed(context, ic.uri, owner)) { "icon uri of $owner not allowed" }
                }
                ic.loadDrawable(context)
            }
        }.getOrNull() ?: return null
        val w = if (drawable.intrinsicWidth > 0) drawable.intrinsicWidth else sizePx
        val h = if (drawable.intrinsicHeight > 0) drawable.intrinsicHeight else sizePx
        val scale = sizePx.toFloat() / maxOf(w, h)
        val bmp = runCatching {
            drawable.toBitmap(maxOf(1, (w * scale).toInt()), maxOf(1, (h * scale).toInt())).asImageBitmap()
        }.getOrNull() ?: return null
        cache.put(key, bmp)
        return bmp
    }

    /** [pkg]'s resources as the car sees them: same night bit and density as CarAppConnection.configuration(). */
    private fun packageContext(pkg: String, night: Boolean): Context {
        val dpi = env.densityDpi
        val key = "$pkg:$night:$dpi"
        synchronized(packageContexts) { packageContexts[key] }?.let { return it }
        val cfg = Configuration(context.resources.configuration).apply {
            densityDpi = dpi
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                (if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO)
        }
        val ctx = context.createPackageContext(pkg, 0).createConfigurationContext(cfg)
        synchronized(packageContexts) { packageContexts[key] = ctx }
        return ctx
    }
}


/** Only URIs the app itself owns or explicitly granted us may be opened as icons. */
private fun iconUriAllowed(context: Context, uri: Uri, owner: String?): Boolean = when (uri.scheme) {
    "https" -> true
    ContentResolver.SCHEME_ANDROID_RESOURCE -> owner != null && uri.authority == owner
    ContentResolver.SCHEME_CONTENT -> {
        if (owner == null) false else {
            val authority = uri.authority?.substringAfterLast('@')
            val info = authority?.let { context.packageManager.resolveContentProvider(it, 0) }
            when {
                info == null -> false
                info.packageName == context.packageName -> false
                info.packageName == owner -> true
                info.readPermission != null &&
                    context.checkSelfPermission(info.readPermission) == PackageManager.PERMISSION_GRANTED -> false
                else -> context.checkUriPermission(
                    uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION,
                ) == PackageManager.PERMISSION_GRANTED
            }
        }
    }
    else -> false
}
