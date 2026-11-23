package edu.sustech.mobile.widget

import org.junit.Assert.*
import org.junit.Test

class WidgetRefreshQueueTest {
    @Test fun `periodic requests coalesce without weakening a forced request`() {
        val queue = WidgetRefreshQueue()
        queue.enqueue(1, true)
        val first = queue.rows().single()
        repeat(20) { queue.enqueue(1, false) }
        assertEquals(listOf(first), queue.rows())
        assertTrue(queue.rows().single().force)
    }

    @Test fun `acknowledging an in flight request cannot erase a newer user refresh`() {
        val queue = WidgetRefreshQueue()
        queue.enqueue(1, false)
        val inFlight = queue.rows().single()
        queue.enqueue(1, true)
        val replacement = queue.rows().single()
        queue.acknowledge(inFlight)
        assertEquals(listOf(replacement), queue.rows())
        assertTrue(replacement.sequence > inFlight.sequence)
        assertTrue(replacement.force)
        queue.acknowledge(replacement)
        assertTrue(queue.rows().isEmpty())
    }

    @Test fun `pending IDs and force flags survive a process restart`() {
        val queue = WidgetRefreshQueue()
        queue.enqueue(1, true); queue.enqueue(2, false)
        val restored = WidgetRefreshQueue(queue.encode(), queue.sequence)
        assertEquals(queue.rows(), restored.rows())
        restored.enqueue(3, true)
        assertTrue(restored.rows().last().sequence > queue.sequence)
    }

    @Test fun `deletion unknown IDs and malformed persisted rows are discarded`() {
        val queue = WidgetRefreshQueue(setOf("1:1:1", "2:2:0", "3:3:1", "broken", "-1:4:0", "4:no:1", "5:5:other"))
        queue.remove(1)
        queue.retain { it == 2 }
        assertEquals(listOf(WidgetRefreshQueue.Request(2, 2, false)), queue.rows())
        assertEquals(queue.rows(), WidgetRefreshQueue(queue.encode(), queue.sequence).rows())
    }

    @Test fun `even another forced request survives an older forced acknowledgement`() {
        val queue = WidgetRefreshQueue()
        queue.enqueue(1, true)
        val old = queue.rows().single()
        queue.enqueue(1, true)
        queue.acknowledge(old)
        assertTrue(queue.rows().single().sequence > old.sequence)
    }
}
