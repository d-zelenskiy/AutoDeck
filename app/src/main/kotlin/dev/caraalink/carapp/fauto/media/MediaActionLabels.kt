package dev.caraalink.carapp.fauto.media

import java.util.Locale

/**
 * Custom action labels: some apps expose their standard transport controls as custom buttons too
 * (and prefix theirs with a generic "Кнопка "/"Button "), so filter those duplicates out and
 * show clean labels when an action has no icon. Pure string logic, JVM testable.
 */
internal object MediaActionLabels {
    private val GENERIC_PREFIX = Regex("^(?:кнопка|button)(?:\\s*[:\\-–—]\\s*|\\s+)", RegexOption.IGNORE_CASE)

    // Whole normalized labels only: "Play next", "Play radio", "Pause timer" or
    // "Воспроизвести похожие" are real app actions, not the car's own transport controls.
    private val TRANSPORT_LABELS = setOf(
        "previous", "prev", "next", "pause", "play", "stop", "resume", "skip", "rewind", "forward",
        "play pause", "previous track", "next track", "skip track", "previous song", "next song",
        "назад", "вперед", "стоп", "игра", "играть", "плей", "пауза",
        "предыдущий", "предыдущая", "следующий", "следующая",
        "предыдущий трек", "следующий трек", "воспроизведение", "воспроизвести", "перемотка",
    )

    /** Strips a leading generic «Кнопка » / "Button " prefix; empty/null becomes "". */
    fun displayLabel(raw: CharSequence?): String {
        val text = raw?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return ""
        return GENERIC_PREFIX.replaceFirst(text, "").trim().ifEmpty { text }
    }

    /** True when the action just duplicates the car's own previous/next/play-pause/stop controls. */
    fun isTransportDuplicate(raw: CharSequence?): Boolean {
        val normalized = displayLabel(raw)
            .lowercase(Locale.ROOT)
            .replace('ё', 'е')
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
        return normalized in TRANSPORT_LABELS
    }
}
