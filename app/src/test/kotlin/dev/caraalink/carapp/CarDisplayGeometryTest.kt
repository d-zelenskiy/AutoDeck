package dev.caraalink.carapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarDisplayGeometryTest {
    @Test
    fun `preview scale fits inside the available size`() {
        assertEquals(0.5f, CarDisplayGeometry.previewScale(480.5f, 270f, 961f, 540f), 0.0001f)
        assertEquals(1f, CarDisplayGeometry.previewScale(0f, 0f, 961f, 540f), 0.0001f)
    }

    @Test
    fun `preview density is derived from base density and canvas scale`() {
        assertEquals(315, CarDisplayGeometry.previewDensityDpi(2.625f, 0.75f))
        assertEquals(213, CarDisplayGeometry.previewDensityDpi(1.33125f, 1f))
        assertEquals(120, CarDisplayGeometry.previewDensityDpi(1f, 0.1f))
    }

    @Test
    fun `screen size bucket uses the shortest side`() {
        assertEquals(ScreenSizeBucket.LARGE, screenSizeBucket(961, 540))
        assertEquals(ScreenSizeBucket.XLARGE, screenSizeBucket(1280, 720))
        assertEquals(ScreenSizeBucket.NORMAL, screenSizeBucket(470, 320))
        assertEquals(ScreenSizeBucket.SMALL, screenSizeBucket(240, 320))
    }

    @Test
    fun `long screen follows the five to three aspect ratio`() {
        assertTrue(isLongScreen(961, 540))
        assertTrue(isLongScreen(800, 480))
        assertFalse(isLongScreen(800, 600))
    }
}
