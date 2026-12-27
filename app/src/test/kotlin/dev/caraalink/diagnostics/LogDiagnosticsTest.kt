package dev.caraalink.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogDiagnosticsTest {

    @Test
    fun `blank log has no findings`() {
        val report = LogDiagnostics.analyze("")
        assertEquals(0, report.linesScanned)
        assertTrue(report.healthy)
    }

    @Test
    fun `normal drive log is healthy`() {
        val log = """
            2026-12-27T10:00:00.000  [car-session] stats 5s: requests=150 sent=150 encoded=150 queued=0 pending=0 | Mirror 30fps/4200kbps
            2026-12-27T10:00:05.000  [aa-touch] DOWN rawX=100 rawY=200
            2026-12-27T10:00:10.000  [car-session] frame sent #300 (8421 bytes)
        """.trimIndent()
        val report = LogDiagnostics.analyze(log)
        assertTrue(report.healthy)
        assertEquals(3, report.linesScanned)
    }

    @Test
    fun `recognises head unit server off and USB IO failure with counts`() {
        val log = """
            [AA-server-check] openAndroidAuto: server not listening -- waiting for the driver to start it
            [car-session] read failed: EIO
            [car-session] transport closed: read failed: EIO
            [car-session] read failed: EIO
        """.trimIndent()
        val report = LogDiagnostics.analyze(log)
        assertFalse(report.healthy)
        val ids = report.findings.map { it.id }
        assertTrue(ids.contains("aa_server_off"))
        assertTrue(ids.contains("usb_io"))
        assertEquals(3, report.findings.first { it.id == "usb_io" }.count)
        assertEquals(1, report.findings.first { it.id == "aa_server_off" }.count)
    }

    @Test
    fun `errors sort before warnings and crash is recognised`() {
        val log = """
            [wireless] group lost
            [usb] openAccessory() returned null
            [app] FATAL EXCEPTION: main
        """.trimIndent()
        val report = LogDiagnostics.analyze(log)
        assertEquals(LogDiagnostics.Severity.ERROR, report.findings.first().severity)
        val ids = report.findings.map { it.id }
        assertTrue(ids.containsAll(listOf("usb_permission", "crash", "wireless")))
    }

    @Test
    fun `wireless and shizuku issues are detected`() {
        val log = """
            [wireless] link lost -- reconnecting for up to 120s
            [car-session] scan failed: reason 2
            [car-session] car apps: helper didn't start
        """.trimIndent()
        val report = LogDiagnostics.analyze(log)
        assertTrue(report.findings.any { it.id == "wireless" && it.count == 2 })
        assertTrue(report.findings.any { it.id == "shizuku" })
    }

    @Test
    fun `only the tail of a huge log is scanned`() {
        val old = (1..50).joinToString("\n") { "[car-session] read failed: EIO" }
        val recent = "[car-session] stats 5s: requests=1 sent=1 encoded=1 queued=0 pending=0"
        val report = LogDiagnostics.analyze(old + "\n" + recent, maxLines = 1)
        assertTrue(report.healthy)
        assertEquals(1, report.linesScanned)
    }
}
