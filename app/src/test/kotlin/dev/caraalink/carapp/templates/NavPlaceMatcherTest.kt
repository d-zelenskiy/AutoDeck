package dev.caraalink.carapp.templates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavPlaceMatcherTest {
    private val home = "Дом"
    private val work = "Работа"

    @Test
    fun `normalize trims lowercases and strips bullet and pipe decorations`() {
        assertEquals("дом", NavPlaceMatcher.normalize("  • Дом  | 12 мин "))
        assertEquals("работа", NavPlaceMatcher.normalize("Работа · 5 км"))
        assertEquals("home", NavPlaceMatcher.normalize("HOME"))
        assertEquals("main st", NavPlaceMatcher.normalize("  Main   St  "))
        assertEquals("поехали", NavPlaceMatcher.normalize("Поехали!"))
        assertEquals("", NavPlaceMatcher.normalize("   "))
    }

    @Test
    fun `home and work match localized labels and synonyms exactly`() {
        assertTrue(NavPlaceMatcher.matches("• Дом", "Дом", home, work))
        assertTrue(NavPlaceMatcher.matches("Home", "Дом", home, work))
        assertTrue(NavPlaceMatcher.matches("Домой", "Дом", home, work))
        assertTrue(NavPlaceMatcher.matches("Work", "Работа", home, work))
        assertTrue(NavPlaceMatcher.matches("На работу", "Работа", home, work))
        assertTrue(NavPlaceMatcher.matches("Работа | 20 мин", "Работа", home, work))
        assertEquals(NavPlaceMatcher.PlaceKind.HOME, NavPlaceMatcher.placeKind("Home", home, work))
        assertEquals(NavPlaceMatcher.PlaceKind.WORK, NavPlaceMatcher.placeKind("на работу", home, work))
        assertNull(NavPlaceMatcher.placeKind("Галерея", home, work))
    }

    @Test
    fun `home does not falsely match places containing the word`() {
        assertFalse(NavPlaceMatcher.matches("Дом культуры", "Дом", home, work))
        assertFalse(NavPlaceMatcher.matches("Home Depot", "Home", home, work))
        assertFalse(NavPlaceMatcher.matches("Дом", "Дом культуры", home, work))
        assertFalse(NavPlaceMatcher.matches("Работа над ошибками", "Work", home, work))
    }

    @Test
    fun `generic places match exactly or by containment when long enough`() {
        assertTrue(NavPlaceMatcher.matches("Галерея", "галерея", home, work))
        assertTrue(NavPlaceMatcher.matches("ТЦ Галерея", "Галерея", home, work))
        assertTrue(NavPlaceMatcher.matches("Галерея", "ТЦ Галерея", home, work))
        assertTrue(NavPlaceMatcher.matches("Аэропорт Шереметьево", "Шереметьево", home, work))
        assertFalse(NavPlaceMatcher.matches("ТЦ Галерея", "ТЦ", home, work))
        assertFalse(NavPlaceMatcher.matches("ТЦ", "ТЦ Галерея", home, work))
        assertFalse(NavPlaceMatcher.matches("Галерея", "Аэропорт", home, work))
    }

    @Test
    fun `route start labels cover english and russian buttons`() {
        assertTrue(NavPlaceMatcher.isRouteStart("Start"))
        assertTrue(NavPlaceMatcher.isRouteStart("Start navigation"))
        assertTrue(NavPlaceMatcher.isRouteStart("Go"))
        assertTrue(NavPlaceMatcher.isRouteStart("Navigate"))
        assertTrue(NavPlaceMatcher.isRouteStart("Поехали!"))
        assertTrue(NavPlaceMatcher.isRouteStart("Начать маршрут"))
        assertTrue(NavPlaceMatcher.isRouteStart("В путь"))
        assertFalse(NavPlaceMatcher.isRouteStart("Дом"))
        assertFalse(NavPlaceMatcher.isRouteStart("Галерея"))
        assertFalse(NavPlaceMatcher.isRouteStart(""))
    }
}
