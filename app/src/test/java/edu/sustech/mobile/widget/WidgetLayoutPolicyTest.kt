package edu.sustech.mobile.widget

import org.junit.Assert.*
import org.junit.Test

class WidgetLayoutPolicyTest {
    @Test fun `compact keeps one complete row and no overlaid heading`() {
        for (font in listOf(1f, 1.3f)) {
            val plan = WidgetLayoutPolicy.info(110, 40, font)
            assertEquals(1, plan.rows)
            assertFalse(plan.header)
            assertTrue(plan.rowHeight + 8 <= 40)
        }
    }

    @Test fun `standard and wide use available height without clipped rows`() {
        for (font in listOf(1f, 1.3f)) for (width in listOf(110, 250)) {
            val plan = WidgetLayoutPolicy.info(width, 110, font)
            assertTrue(plan.rows >= if (width == 250) 3 else 2)
            assertTrue(8 + (if (plan.header) 26 else 0) + plan.rows * plan.rowHeight + (if (plan.footer) 18 else 0) <= 110)
        }
        assertEquals(5, WidgetLayoutPolicy.info(250, 220, 1.3f).rows)
    }

    @Test fun `narrow grids wide bars and single shortcuts retain their shape`() {
        assertFalse(WidgetLayoutPolicy.quickBar(110, 110, false))
        assertTrue(WidgetLayoutPolicy.quickBar(250, 40, false))
        assertFalse(WidgetLayoutPolicy.quickBar(40, 40, true))
    }

    @Test fun `snapshots retain total count when only the first rows are cached`() {
        val value = WidgetSnapshot("BB", listOf("a", "b", "c", "d", "e"), totalLines = 12)
        assertEquals(12, value.totalLines)
        assertEquals(5, value.lines.size)
        assertEquals(1, WidgetSnapshot("Legacy", listOf("old row")).totalLines)
    }
}
