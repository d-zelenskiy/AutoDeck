package dev.caraalink.link

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarSessionReleasePolicyTest {

    @Test
    fun `wireless sessions and forced handover keep Android Auto alive`() {
        assertTrue(CarSession.keepsAndroidAutoOnRelease(configuredHandover = true, forceHandover = false))
        assertTrue(CarSession.keepsAndroidAutoOnRelease(configuredHandover = false, forceHandover = true))
        assertTrue(CarSession.keepsAndroidAutoOnRelease(configuredHandover = true, forceHandover = true))
    }

    @Test
    fun `plain cable release ends Android Auto and silences media`() {
        assertFalse(CarSession.keepsAndroidAutoOnRelease(configuredHandover = false, forceHandover = false))
    }
}
