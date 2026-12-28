package dev.caraalink.carapp.templates

import androidx.car.app.model.Action
import androidx.car.app.model.CarText
import androidx.car.app.model.OnClickDelegate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class HeaderActionsTest {

    private val history = mock(CarText::class.java)
    private val otherTitle = mock(CarText::class.java)

    private fun action(
        type: Int = Action.TYPE_CUSTOM,
        title: CarText? = null,
        enabled: Boolean = true,
        delegate: OnClickDelegate? = null,
    ): Action = mock(Action::class.java).also { a ->
        `when`(a.type).thenReturn(type)
        `when`(a.title).thenReturn(title)
        `when`(a.icon).thenReturn(null)
        `when`(a.isEnabled).thenReturn(enabled)
        `when`(a.onClickDelegate).thenReturn(delegate)
    }

    @Test
    fun `strip copy of a header action is dropped while distinct strip actions remain`() {
        val headerHistory = action(title = history)
        val stripHistory = action(title = history)
        val stripDistinct = action(title = otherTitle)
        assertEquals(
            listOf(headerHistory, stripDistinct),
            mergeHeaderActions(listOf(headerHistory), listOf(stripHistory, stripDistinct)),
        )
    }

    @Test
    fun `same-looking actions with different types titles states or delegates stay distinct`() {
        val base = action(title = history)
        assertTrue(sameHeaderAction(base, action(title = history)))
        assertFalse(sameHeaderAction(base, action(type = Action.TYPE_BACK, title = history)))
        assertFalse(sameHeaderAction(base, action(title = otherTitle)))
        assertFalse(sameHeaderAction(base, action(title = history, enabled = false)))
        val delegateA = mock(OnClickDelegate::class.java)
        val delegateB = mock(OnClickDelegate::class.java)
        `when`(delegateA.isParkedOnly).thenReturn(false)
        `when`(delegateB.isParkedOnly).thenReturn(true)
        assertFalse(sameHeaderAction(base, action(title = history, delegate = delegateA)))
        assertFalse(sameHeaderAction(action(title = history, delegate = delegateA), action(title = history, delegate = delegateB)))
        assertTrue(sameHeaderAction(action(title = history, delegate = delegateA), action(title = history, delegate = delegateA)))
    }

    @Test
    fun `distinct actions within the strip are not collapsed against each other`() {
        val header = action(title = history)
        val stripA = action(title = history)
        val stripB = action(title = history)
        // Both strip entries duplicate the header, so both are dropped; if the header differs,
        // both strip entries survive even if they look like each other.
        assertEquals(listOf(header), mergeHeaderActions(listOf(header), listOf(stripA, stripB)))
        val differentHeader = action(title = otherTitle)
        assertEquals(
            listOf(differentHeader, stripA, stripB),
            mergeHeaderActions(listOf(differentHeader), listOf(stripA, stripB)),
        )
    }

    @Test
    fun `empty sides pass through unchanged`() {
        val a = action(title = history)
        val b = action(title = otherTitle)
        assertEquals(listOf(a, b), mergeHeaderActions(emptyList(), listOf(a, b)))
        assertEquals(listOf(a), mergeHeaderActions(listOf(a), emptyList()))
    }
}
