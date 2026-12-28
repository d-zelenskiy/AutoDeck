package dev.caraalink.carapp

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.core.graphics.drawable.toBitmap
import org.xmlpull.v1.XmlPullParser

/** An installed launcher icon pack that themes app icons (ADW/Nova/GO-compatible). */
data class IconPackInfo(val packageName: String, val label: String, val icon: Bitmap?)

/**
 * Reads installed third-party icon packs through the de-facto ADW icon pack format: an activity
 * answering one of the common theme intents, plus `res/xml/appfilter.xml` mapping app components
 * or package names to drawable resources in the pack. App icons without a mapping keep the
 * system icon, so partial packs work too.
 */
object IconPackCatalog {
    private val THEME_ACTIONS = listOf(
        "org.adw.launcher.THEMES",
        "com.gau.go.launcherex.theme",
        "com.novalauncher.THEME",
        "com.anddoes.launcher.THEME",
        "com.teslacoilsw.launcher.THEME",
        "com.lawnchair.iconpack",
        "ch.deletescape.lawnchair.iconpack",
    )

    fun availablePacks(context: Context): List<IconPackInfo> {
        val pm = context.packageManager
        val packages = LinkedHashSet<String>()
        for (action in THEME_ACTIONS) {
            val intent = Intent(action)
            val resolved = if (Build.VERSION.SDK_INT >= 33) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION") pm.queryIntentActivities(intent, 0)
            }
            resolved.forEach { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@forEach
                if (pkg != context.packageName) packages += pkg
            }
        }
        return packages.mapNotNull { pkg ->
            runCatching {
                val ai = pm.getApplicationInfo(pkg, 0)
                IconPackInfo(
                    packageName = pkg,
                    label = ai.loadLabel(pm).toString().ifBlank { pkg },
                    icon = AppIcons.load(context, pkg, 192),
                )
            }.getOrNull()
        }.sortedBy { it.label.lowercase() }
    }

    /** Resolves the pack's icon for each requested package; missing mappings are simply omitted. */
    fun loadIcons(context: Context, packPackage: String?, packages: Collection<String>, sizePx: Int = 192): Map<String, Bitmap> {
        if (packPackage.isNullOrBlank() || packages.isEmpty()) return emptyMap()
        val pm = context.packageManager
        return runCatching {
            val res = pm.getResourcesForApplication(packPackage)
            val mapping = readAppFilter(res, packPackage) ?: return emptyMap()
            val aliases = readDrawableAliases(res, packPackage)
            val cache = HashMap<String, Bitmap?>()
            val out = HashMap<String, Bitmap>()
            for (pkg in packages) {
                val name = mapping.componentFor(pm, pkg)
                    ?: mapping.byPackage[pkg]
                    ?: mapping.firstByPackage[pkg]
                    ?: continue
                val bitmap = cache.getOrPut(name) { loadDrawable(context, packPackage, name, aliases, sizePx) }
                if (bitmap != null) out[pkg] = bitmap
            }
            out
        }.getOrDefault(emptyMap())
    }

    private class Mapping(
        val byComponent: Map<String, String>,
        val byPackage: Map<String, String>,
        val firstByPackage: Map<String, String>,
    ) {
        fun componentFor(pm: PackageManager, pkg: String): String? {
            val activity = runCatching { pm.getLaunchIntentForPackage(pkg)?.component }.getOrNull() ?: return null
            return byComponent["${activity.packageName}/${activity.className}"]
                ?: byComponent["${activity.packageName}/${shortClass(activity)}"]
        }
    }

    private fun shortClass(c: ComponentName): String =
        if (c.className.startsWith(c.packageName + ".")) c.className.removePrefix(c.packageName) else c.className

    private fun readAppFilter(res: android.content.res.Resources, packPackage: String): Mapping? {
        val id = res.getIdentifier("appfilter", "xml", packPackage).takeIf { it != 0 } ?: return null
        val byComponent = HashMap<String, String>()
        val byPackage = HashMap<String, String>()
        val firstByPackage = HashMap<String, String>()
        runCatching {
            res.getXml(id).use { parser ->
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG && parser.name == "item") {
                        val drawable = parser.getAttributeValue(null, "drawable")?.trim()?.takeIf { it.isNotEmpty() }
                        val component = parser.getAttributeValue(null, "component")?.trim()
                        val pkg = parser.getAttributeValue(null, "package")?.trim()?.takeIf { it.isNotEmpty() }
                        if (drawable != null) {
                            if (component != null) {
                                parseComponent(component)?.let { c ->
                                    byComponent["${c.packageName}/${c.className}"] = drawable
                                    byComponent["${c.packageName}/${shortClass(c)}"] = drawable
                                    firstByPackage.putIfAbsent(c.packageName, drawable)
                                }
                            }
                            if (pkg != null) byPackage.putIfAbsent(pkg, drawable)
                        }
                    }
                    event = parser.next()
                }
            }
        }
        return Mapping(byComponent, byPackage, firstByPackage)
    }

    private fun parseComponent(raw: String): ComponentName? {
        val inner = raw.removePrefix("ComponentInfo{").removeSuffix("}").trim()
        val slash = inner.indexOf('/')
        if (slash <= 0 || slash == inner.lastIndex) return null
        val pkg = inner.substring(0, slash).trim()
        var cls = inner.substring(slash + 1).trim()
        if (cls.startsWith(".")) cls = pkg + cls
        return ComponentName(pkg, cls)
    }

    /** Optional `drawable.xml` aliases: `<item name="alias" drawable="actual"/>`. */
    private fun readDrawableAliases(res: android.content.res.Resources, packPackage: String): Map<String, String> {
        val id = res.getIdentifier("drawable", "xml", packPackage).takeIf { it != 0 } ?: return emptyMap()
        val out = HashMap<String, String>()
        runCatching {
            res.getXml(id).use { parser ->
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG && parser.name == "item") {
                        val name = parser.getAttributeValue(null, "name")
                        val drawable = parser.getAttributeValue(null, "drawable")
                        if (!name.isNullOrBlank() && !drawable.isNullOrBlank()) {
                            out[name.trim()] = drawable.substringAfterLast('/').trim()
                        }
                    }
                    event = parser.next()
                }
            }
        }
        return out
    }

    private fun loadDrawable(
        context: Context,
        packPackage: String,
        name: String,
        aliases: Map<String, String>,
        sizePx: Int,
    ): Bitmap? {
        val res = context.packageManager.getResourcesForApplication(packPackage)
        fun resolve(candidate: String): Int {
            for (type in listOf("drawable", "mipmap")) {
                val id = res.getIdentifier(candidate, type, packPackage)
                if (id != 0) return id
            }
            return 0
        }
        val candidates = listOfNotNull(name, aliases[name]).distinct()
        for (candidate in candidates) {
            val id = resolve(candidate)
            if (id != 0) {
                val bmp = runCatching {
                    res.getDrawable(id, null)?.toBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
                }.getOrNull()
                if (bmp != null) return bmp
            }
        }
        return null
    }
}
