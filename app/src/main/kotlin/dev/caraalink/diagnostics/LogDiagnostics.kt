package dev.caraalink.diagnostics

/**
 * Rule-based log triage: turns the shared app log into a short list of
 * likely causes the driver can act on. Pure Kotlin so every rule is covered
 * by JVM unit tests.
 */
object LogDiagnostics {

    enum class Severity { WARNING, ERROR }

    data class Finding(val id: String, val severity: Severity, val count: Int, val sample: String)

    data class Report(val linesScanned: Int, val findings: List<Finding>) {
        val healthy: Boolean get() = findings.isEmpty()
    }

    private data class Rule(
        val id: String,
        val severity: Severity,
        val needles: List<String>,
    )

    private val RULES = listOf(
        Rule(
            "usb_permission", Severity.ERROR,
            listOf("openAccessory() returned null", "No USB accessory permission"),
        ),
        Rule(
            "aa_server_off", Severity.WARNING,
            listOf("server not listening", "AA handshake retries used up", "server lost"),
        ),
        Rule(
            "aa_no_video", Severity.WARNING,
            listOf("AA watchdog: no video frame", "AA watchdog: no video after", "AA watchdog: session ended on its own"),
        ),
        Rule(
            "aa_stalled", Severity.WARNING,
            listOf("AA watchdog: no connection for"),
        ),
        Rule(
            "encoder", Severity.ERROR,
            listOf("encoder start failed", "encoder error"),
        ),
        Rule(
            "usb_io", Severity.WARNING,
            listOf("read failed", "write failed", "transport closed", "Transport stopped"),
        ),
        Rule(
            "wireless", Severity.WARNING,
            listOf("group lost", "link lost -- reconnecting", "scan failed: reason", "wifi lock failed", "attempt failed"),
        ),
        Rule(
            "shizuku", Severity.WARNING,
            listOf("helper didn't start", "car apps: helper didn't start", "direct adb: helper launch failed", "Wi‑Fi ADB not paired"),
        ),
        Rule(
            "crash", Severity.ERROR,
            listOf("FATAL EXCEPTION", "crash:", "Uncaught exception"),
        ),
    )

    /** Scans the tail of [text] (at most [maxLines]) and returns one finding per matched rule. */
    fun analyze(text: String, maxLines: Int = 4000): Report {
        if (text.isBlank()) return Report(0, emptyList())
        val lines = text.lineSequence().filter { it.isNotBlank() }.toList()
        val tail = if (lines.size > maxLines) lines.subList(lines.size - maxLines, lines.size) else lines
        val findings = ArrayList<Finding>()
        for (rule in RULES) {
            var count = 0
            var sample = ""
            for (line in tail) {
                if (rule.needles.any { line.contains(it, ignoreCase = true) }) {
                    count++
                    if (sample.isEmpty()) sample = line.takeLast(160)
                }
            }
            if (count > 0) findings += Finding(rule.id, rule.severity, count, sample)
        }
        // Errors first, then warnings; within a severity keep rule order (already grouped in RULES).
        findings.sortBy { if (it.severity == Severity.ERROR) 0 else 1 }
        return Report(tail.size, findings)
    }
}
