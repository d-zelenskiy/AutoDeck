package dev.caraalink.carapp.fauto.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactMatcherTest {
    private fun contact(id: Long, name: String, number: String = "+7000000$id") =
        ContactEntry(id, name, number)

    @Test
    fun `normalize name lowercases removes yo punctuation`() {
        assertEquals("елкин иван", ContactMatcher.normalizeName("  Ёлкин, Иван! "))
        assertEquals("мама", ContactMatcher.normalizeName("Мама"))
        assertEquals("", ContactMatcher.normalizeName("  ...  "))
    }

    @Test
    fun `russian dative forms match nominative names`() {
        assertEquals(85, ContactMatcher.score("Маме", "Мама"))
        assertEquals(85, ContactMatcher.score("Саше", "Саша"))
        assertEquals(85, ContactMatcher.score("папе", "папа"))
        assertEquals(85, ContactMatcher.score("Ане", "Аня"))
        assertEquals(85, ContactMatcher.score("Аню", "Аня"))
        assertEquals(85, ContactMatcher.score("Ани", "Аня"))
        assertEquals(85, ContactMatcher.score("Дмитрию", "Дмитрий"))
        assertEquals(85, ContactMatcher.score("Алексею", "Алексей"))
        assertEquals(85, ContactMatcher.score("Марии", "Мария"))
        assertEquals(85, ContactMatcher.score("Ивану", "Иван"))
    }

    @Test
    fun `exact full name scores highest`() {
        assertEquals(100, ContactMatcher.score("Иван Петров", "Иван Петров"))
        assertEquals(100, ContactMatcher.score("иван петров", "Иван Петров"))
    }

    @Test
    fun `reversed names match`() {
        assertEquals(95, ContactMatcher.score("Иванов Иван", "Иван Иванов"))
        assertEquals(95, ContactMatcher.score("Петров Иван", "Иван Петров"))
        assertTrue(ContactMatcher.score("Ивану", "Иванов Иван") >= 80)
    }

    @Test
    fun `any token in full name matches`() {
        assertTrue(ContactMatcher.score("Иван", "Иван Петров") >= 80)
        assertTrue(ContactMatcher.score("Петрову", "Иван Петров") >= 80)
        assertTrue(ContactMatcher.score("Ивану", "Иван Петров") >= 80)
        assertEquals(0, ContactMatcher.score("Сидоров", "Иван Петров"))
    }

    @Test
    fun `prefix and typo matching`() {
        assertTrue(ContactMatcher.score("Иван", "Иванов") in 55..60)
        assertTrue(ContactMatcher.score("Алексндр", "Александр") >= 40)
        assertTrue(ContactMatcher.score("Дмитрй", "Дмитрий") >= 40)
        assertEquals(0, ContactMatcher.score("Ан", "Александр"))
    }

    @Test
    fun `match ranks exact before partial and respects limit`() {
        val contacts = listOf(
            contact(1, "Аня Смирнова"),
            contact(2, "Аня"),
            contact(3, "Андрей"),
            contact(4, "Анюта"),
        )
        val result = ContactMatcher.match("Ане", contacts)
        assertEquals("Аня", result.first().name)
        assertEquals(2, result.size)
        val limited = ContactMatcher.match("Ане", contacts, limit = 1)
        assertEquals(1, limited.size)
        assertEquals("Аня", limited.first().name)
    }

    @Test
    fun `duplicate contacts with same id are deduplicated`() {
        val contacts = listOf(
            contact(1, "Мама", "+70000000001"),
            contact(1, "Мама", "+70000000002"),
            contact(2, "Мама Люба"),
        )
        val result = ContactMatcher.match("Маме", contacts)
        assertEquals(listOf(1L, 2L), result.map { it.id })
        assertEquals(1, result.count { it.id == 1L })
    }

    @Test
    fun `phone number queries match contact numbers`() {
        val mom = contact(1, "Мама", "+7 912 123-45-67")
        val ivan = contact(2, "Иван", "+79161234567")

        assertEquals(100, ContactMatcher.score("+7 912 123 45 67", "Мама", mom.number))
        assertEquals(95, ContactMatcher.score("34567", "Мама", mom.number))
        assertEquals(85, ContactMatcher.score("123", "Мама", mom.number))
        assertEquals(100, ContactMatcher.score("89161234567", "Иван", ivan.number))
        assertEquals(0, ContactMatcher.score("999", "Мама", mom.number))
        assertEquals(0, ContactMatcher.score("123", "Мама"))
        assertEquals(100, ContactMatcher.score("Мама", "Мама", mom.number))

        assertEquals(listOf(1L), ContactMatcher.match("212-34-567", listOf(mom, ivan)).map { it.id })
        assertEquals(listOf(2L), ContactMatcher.match("9161234567", listOf(mom, ivan)).map { it.id })
        assertTrue(ContactMatcher.match("123", listOf(mom, ivan)).map { it.id }.contains(1L))
    }

    @Test
    fun `no match returns empty list`() {
        val contacts = listOf(contact(1, "Иван Петров"), contact(2, "Мария Иванова"))
        assertTrue(ContactMatcher.match("Сидоров", contacts).isEmpty())
        assertTrue(ContactMatcher.match("", contacts).isEmpty())
        assertTrue(ContactMatcher.match("Иван", emptyList()).isEmpty())
    }
}
