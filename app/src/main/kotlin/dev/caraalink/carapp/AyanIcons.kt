package dev.caraalink.carapp

import android.content.Context
import android.graphics.Bitmap
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import java.util.concurrent.ConcurrentHashMap

/**
 * Built-in app icons from the Ayan Material icon pack (https://github.com/naveenccmsd/Ayan):
 * adaptive-style monochrome glyphs converted to Android VectorDrawable XML. Apps not in the pack
 * are resolved by the caller's fallback chain (Arcticons line icons, then the system icon).
 */
object AyanIcons {
    private const val ASSET = "ayan/appfilter.tsv"

    private class Mapping(
        val byComponent: Map<String, String>,
        val byPackage: Map<String, String>,
        val firstByPackage: Map<String, String>,
    ) {
        fun drawableFor(context: Context, pkg: String): String? {
            val pm = context.packageManager
            val activity = runCatching { pm.getLaunchIntentForPackage(pkg)?.component }.getOrNull()
            if (activity != null) {
                val full = "${activity.packageName}/${activity.className}"
                val short = if (activity.className.startsWith(activity.packageName + ".")) {
                    activity.className.removePrefix(activity.packageName)
                } else {
                    activity.className
                }
                byComponent[full]?.let { return it }
                byComponent["${activity.packageName}/$short"]?.let { return it }
            }
            return byPackage[pkg] ?: firstByPackage[pkg]
        }
    }

    @Volatile private var cachedMapping: Mapping? = null
    private val resIdCache = ConcurrentHashMap<String, Int>()

    fun loadIcons(context: Context, packages: Collection<String>, sizePx: Int = 192): Map<String, Bitmap> {
        if (packages.isEmpty()) return emptyMap()
        val mapping = mapping(context)
        val out = HashMap<String, Bitmap>()
        for (pkg in packages) {
            val name = mapping.drawableFor(context, pkg) ?: continue
            loadBitmap(context, name, sizePx)?.let { out[pkg] = it }
        }
        return out
    }

    private fun mapping(context: Context): Mapping {
        cachedMapping?.let { return it }
        synchronized(this) {
            cachedMapping?.let { return it }
            val byComponent = HashMap<String, String>()
            val byPackage = HashMap<String, String>()
            val firstByPackage = HashMap<String, String>()
            runCatching {
                context.assets.open(ASSET).bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (line.isBlank()) return@forEach
                        val parts = line.split('\t')
                        if (parts.size < 3) return@forEach
                        val pkg = parts[0]
                        val component = parts[1]
                        val drawable = parts[2]
                        if (component.isBlank()) {
                            byPackage.putIfAbsent(pkg, drawable)
                        } else {
                            val full = "$pkg/$component"
                            val short = if (component.startsWith("$pkg.")) component.removePrefix(pkg) else component
                            byComponent[full] = drawable
                            byComponent["$pkg/$short"] = drawable
                            firstByPackage.putIfAbsent(pkg, drawable)
                        }
                    }
                }
            }
            val m = Mapping(byComponent, byPackage, firstByPackage)
            cachedMapping = m
            return m
        }
    }

    private fun loadBitmap(context: Context, drawableName: String, sizePx: Int): Bitmap? {
        val safe = drawableName.lowercase().replace(Regex("[^a-z0-9_]"), "_")
        val resName = "ic_ayan_$safe"
        val id = resIdCache.getOrPut(resName) {
            context.resources.getIdentifier(resName, "drawable", context.packageName)
        }
        if (id == 0) return null
        val drawable = ContextCompat.getDrawable(context, id) ?: return null
        return runCatching { drawable.toBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888) }.getOrNull()
    }

    /**
     * Last-resort mono icon when neither Ayan nor Arcticons has the app: on Android 13+ use the
     * app's adaptive-icon <monochrome> layer (the same layer Material You themed icons use), tinted
     * white so the car UI can apply its own onSurface color exactly like pack glyphs.
     */
    fun loadSystemMonochrome(context: Context, packages: Collection<String>, sizePx: Int = 192): Map<String, Bitmap> {
        if (android.os.Build.VERSION.SDK_INT < 33 || packages.isEmpty()) return emptyMap()
        val out = HashMap<String, Bitmap>()
        for (pkg in packages) {
            val bmp = runCatching {
                val d = AppIcons.loadRawDrawable(context, pkg) as? android.graphics.drawable.AdaptiveIconDrawable ?: return@runCatching null
                val mono = d.monochrome ?: return@runCatching null
                mono.setColorFilter(android.graphics.PorterDuffColorFilter(0xFFFFFFFF.toInt(), android.graphics.PorterDuff.Mode.SRC_IN))
                val b = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(b)
                mono.setBounds(0, 0, sizePx, sizePx)
                mono.draw(c)
                b
            }.getOrNull()
            if (bmp != null) out[pkg] = bmp
        }
        return out
    }
}
