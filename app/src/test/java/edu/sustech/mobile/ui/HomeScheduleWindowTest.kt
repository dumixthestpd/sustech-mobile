package edu.sustech.mobile.ui
import edu.sustech.mobile.ui.tis.HomeScheduleWindow
import org.junit.Assert.*
import org.junit.Test
class HomeScheduleWindowTest {
    @Test fun eveningNeverIncludesMorningBlankHours() {
        val window=HomeScheduleWindow.range(19*60+1)
        assertEquals(18*60,window.first);assertEquals(21*60-1,window.last)
        assertFalse(8*60 in window);assertTrue(19*60+1 in window)
    }
    @Test fun midnightAndEndOfDayStayValid() {
        for(now in listOf(0,1,1439)){val range=HomeScheduleWindow.range(now);assertTrue(now in range);assertEquals(180,range.count());assertTrue(range.first>=0 && range.last<1440)}
    }
}
