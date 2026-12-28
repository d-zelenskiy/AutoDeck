package dev.caraalink.carapp.fauto.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaActionLabelsTest {
    @Test
    fun `generic button prefixes are stripped for display`() {
        assertEquals("like", MediaActionLabels.displayLabel("Кнопка like"))
        assertEquals("Дизлайка", MediaActionLabels.displayLabel("Кнопка Дизлайка"))
        assertEquals("Волна", MediaActionLabels.displayLabel("  Button: Волна  "))
        assertEquals("like", MediaActionLabels.displayLabel("like"))
        assertEquals("", MediaActionLabels.displayLabel(null))
        assertEquals("", MediaActionLabels.displayLabel(""))
    }

    @Test
    fun `standard transport labels in both languages are filtered`() {
        listOf(
            "Предыдущий трек", "Следующий трек", "Назад", "Вперёд", "Пауза",
            "Воспроизведение", "Играть", "Игра", "Стоп", "Кнопка предыдущий трек",
            "Previous", "Previous track", "Next", "Next track", "Play", "Play/Pause",
            "Pause", "Stop", "Button Play", "Prev",
        ).forEach { label ->
            assertTrue("expected duplicate: $label", MediaActionLabels.isTransportDuplicate(label))
        }
    }

    @Test
    fun `meaningful custom actions are kept`() {
        listOf(
            "Кнопка like", "Кнопка Дизлайка", "Кнопка Волна", "like", "Dislike", "Wave",
            "Shuffle", "Повтор", "Дизлайк", "Моя волна", "Playback speed", "Preview", "",
            "Play next", "Play radio", "Play similar", "Pause timer",
            "Воспроизвести похожие", "Играть похожее",
        ).forEach { label ->
            assertFalse("expected kept: $label", MediaActionLabels.isTransportDuplicate(label))
        }
        assertFalse(MediaActionLabels.isTransportDuplicate(null))
    }
}
