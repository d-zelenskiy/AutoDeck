package dev.caraalink.carapp

import kotlin.math.roundToInt

/** Pure display/metrics helpers shared by the car host and the on-phone preview (JVM testable). */
internal object CarDisplayGeometry {
    /** Scale that fits a logical [contentWidthDp] x [contentHeightDp] canvas into the available size. */
    fun previewScale(maxWidthDp: Float, maxHeightDp: Float, contentWidthDp: Float, contentHeightDp: Float): Float =
        minOf(maxWidthDp / contentWidthDp, maxHeightDp / contentHeightDp).takeIf { it.isFinite() && it > 0f } ?: 1f

    /** Effective density (dpi) of the scaled preview canvas. */
    fun previewDensityDpi(baseDensity: Float, scale: Float): Int =
        (baseDensity * scale * 160f).roundToInt().coerceAtLeast(120)
}

internal enum class ScreenSizeBucket { SMALL, NORMAL, LARGE, XLARGE }

/** Android's screenLayout size bucket from the available dp size. */
internal fun screenSizeBucket(widthDp: Int, heightDp: Int): ScreenSizeBucket {
    val shortest = minOf(widthDp, heightDp)
    return when {
        shortest >= 720 -> ScreenSizeBucket.XLARGE
        shortest >= 480 -> ScreenSizeBucket.LARGE
        shortest >= 320 -> ScreenSizeBucket.NORMAL
        else -> ScreenSizeBucket.SMALL
    }
}

/** Whether the display is long (>= 5:3 aspect ratio), matching Configuration.SCREENLAYOUT_LONG_*. */
internal fun isLongScreen(widthDp: Int, heightDp: Int): Boolean {
    val short = maxOf(1, minOf(widthDp, heightDp))
    val long = maxOf(widthDp, heightDp)
    return long * 3 >= short * 5
}
