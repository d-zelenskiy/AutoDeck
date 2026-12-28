package dev.caraalink.carapp.fauto.host

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceCommandsTest {
    @Test
    fun `russian and english navigation commands map`() {
        assertEquals(VoiceCommand.HOME, VoiceCommands.parse("домой"))
        assertEquals(VoiceCommand.HOME, VoiceCommands.parse("Home!"))
        assertEquals(VoiceCommand.WORK, VoiceCommands.parse("на работу"))
        assertEquals(VoiceCommand.WORK, VoiceCommands.parse("work"))
    }

    @Test
    fun `media commands map in both languages`() {
        assertEquals(VoiceCommand.PLAY_PAUSE, VoiceCommands.parse("пауза"))
        assertEquals(VoiceCommand.PLAY_PAUSE, VoiceCommands.parse("играй"))
        assertEquals(VoiceCommand.PLAY_PAUSE, VoiceCommands.parse("play"))
        assertEquals(VoiceCommand.NEXT, VoiceCommands.parse("следующий"))
        assertEquals(VoiceCommand.NEXT, VoiceCommands.parse("next"))
        assertEquals(VoiceCommand.PREVIOUS, VoiceCommands.parse("предыдущий"))
        assertEquals(VoiceCommand.PREVIOUS, VoiceCommands.parse("previous"))
    }

    @Test
    fun `normalize folds case punctuation and yo`() {
        assertEquals("поехали домой", VoiceCommands.normalize("  Поехали, домой! "))
        assertEquals("hello world", VoiceCommands.normalize("Hello... World"))
        assertEquals("еще", VoiceCommands.normalize("Ещё"))
    }

    @Test
    fun `unmatched utterance has no command`() {
        assertNull(VoiceCommands.parse("расскажи анекдот"))
        assertNull(VoiceCommands.parse("what's the weather"))
    }

    @Test
    fun `open app prefix extracts the app name`() {
        assertEquals("яндекс музыку", VoiceCommands.openTarget("Открой Яндекс Музыку"))
        assertEquals("telegram", VoiceCommands.openTarget("open Telegram"))
        assertNull(VoiceCommands.openTarget("home"))
    }
}
