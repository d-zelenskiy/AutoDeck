package dev.caraalink.carapp

import android.content.Context
import android.graphics.Bitmap
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import java.util.concurrent.ConcurrentHashMap

/**
 * Built-in line icons from the open-source Arcticons set (https://arcticons.com, CC BY-SA 4.0).
 * The app ships converted vector drawables for common/installed apps and resolves them by package
 * or launch component, so the car launcher gets a consistent monochrome line look offline.
 */
object ArcticonsIcons {
    private const val ASSET = "arcticons/appfilter.tsv"
    private const val BUILTIN_PREFIX = "@builtin"

    private class Mapping(
        val byComponent: Map<String, String>,
        val byPackage: Map<String, String>,
        val firstByPackage: Map<String, String>,
        val builtin: Map<String, String>,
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

    fun builtinIcons(context: Context, sizePx: Int = 192): Map<String, Bitmap> {
        val mapping = mapping(context)
        return mapping.builtin.mapNotNull { (key, name) ->
            loadBitmap(context, name, sizePx)?.let { key to it }
        }.toMap()
    }

    private fun mapping(context: Context): Mapping {
        cachedMapping?.let { return it }
        synchronized(this) {
            cachedMapping?.let { return it }
            val byComponent = HashMap<String, String>()
            val byPackage = HashMap<String, String>()
            val firstByPackage = HashMap<String, String>()
            val builtin = HashMap<String, String>()
            runCatching {
                context.assets.open(ASSET).bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        if (line.isBlank()) return@forEach
                        val parts = line.split('\t')
                        if (parts.size < 3) return@forEach
                        val pkg = parts[0]
                        val component = parts[1]
                        val drawable = parts[2]
                        when {
                            pkg == BUILTIN_PREFIX -> builtin[component] = drawable
                            component.isBlank() -> byPackage.putIfAbsent(pkg, drawable)
                            else -> {
                                val full = "$pkg/$component"
                                val short = if (component.startsWith("$pkg.")) component.removePrefix(pkg) else component
                                byComponent[full] = drawable
                                byComponent["$pkg/$short"] = drawable
                                firstByPackage.putIfAbsent(pkg, drawable)
                            }
                        }
                    }
                }
            }
            val m = Mapping(byComponent, byPackage, firstByPackage, builtin)
            cachedMapping = m
            return m
        }
    }

    private fun loadBitmap(context: Context, drawableName: String, sizePx: Int): Bitmap? {
        val safe = drawableName.lowercase().replace(Regex("[^a-z0-9_]"), "_")
        val resName = "ic_arctic_$safe"
        val id = resIdCache.getOrPut(resName) {
            context.resources.getIdentifier(resName, "drawable", context.packageName)
        }
        if (id == 0) return null
        val drawable = ContextCompat.getDrawable(context, id) ?: return null
        return runCatching {
            // Arcticons glyphs fill almost their whole 48-unit viewBox. Render them inside an
            // adaptive-icon style safe zone (68% box) so every tile shape — circle, squircle,
            // rounded or square — masks the container, never the glyph.
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bmp)
            val inset = (sizePx * 0.16f).toInt()
            drawable.setBounds(inset, inset, sizePx - inset, sizePx - inset)
            drawable.draw(canvas)
            bmp
        }.getOrNull()
    }
}
