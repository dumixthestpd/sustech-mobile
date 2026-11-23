package edu.sustech.mobile.widget

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class WidgetRefreshRunTest {
    private fun await(latch: CountDownLatch) { assertTrue("Worker did not reach the expected phase", latch.await(5, TimeUnit.SECONDS)) }

    @Test fun `configuration change during network work rejects cache reason and render`() {
        val lock = Any()
        val run = WidgetRefreshRun(lock)
        var revision = 0L
        var cache: String? = null
        var reason: String? = null
        var renders = 0
        val fetching = CountDownLatch(1)
        val returned = CountDownLatch(1)
        val committed = AtomicReference<Boolean>()
        val worker = thread {
            val captured = synchronized(lock) { revision }
            fetching.countDown()
            await(returned) // The synthetic network operation does not hold the state lock.
            committed.set(run.commit(captured, { revision }) { cache = "old BB"; reason = "old failure"; renders++ })
        }
        await(fetching)
        synchronized(lock) { revision++; cache = null; reason = null }
        returned.countDown(); worker.join(5_000)
        assertFalse(worker.isAlive)
        assertEquals(false, committed.get())
        assertNull(cache); assertNull(reason); assertEquals(0, renders)
    }

    @Test fun `changing away and back still invalidates the earlier configuration`() {
        val lock = Any()
        val run = WidgetRefreshRun(lock)
        var revision = 0L
        val captured = revision
        synchronized(lock) { revision += 2 }
        assertFalse(run.commit(captured, { revision }) { fail("Old generation committed after an ABA configuration change") })
    }

    @Test fun `stopped worker cannot publish or acknowledge and its queue survives restart`() {
        val lock = Any()
        val run = WidgetRefreshRun(lock)
        val queue = WidgetRefreshQueue().apply { enqueue(1, true) }
        val request = queue.rows().single()
        run.stop()
        assertFalse(run.active())
        assertFalse(run.commit(0, { 0 }) { queue.acknowledge(request); fail("Stopped worker published") })
        assertEquals(listOf(request), WidgetRefreshQueue(queue.encode(), queue.sequence).rows())
    }

    @Test fun `configuration cannot interleave snapshot commit and rendering`() {
        val lock = Any()
        val run = WidgetRefreshRun(lock)
        var revision = 0L
        val events = mutableListOf<String>()
        val entered = CountDownLatch(1)
        val configWaiting = CountDownLatch(1)
        val release = CountDownLatch(1)
        val worker = thread {
            run.commit(0, { revision }) {
                events += "snapshot"
                entered.countDown()
                await(release)
                events += "render"
            }
        }
        await(entered)
        val config = thread {
            configWaiting.countDown()
            synchronized(lock) { revision++; events += "clear"; events += "new render" }
        }
        await(configWaiting); release.countDown()
        worker.join(5_000); config.join(5_000)
        assertFalse(worker.isAlive); assertFalse(config.isAlive)
        assertEquals(listOf("snapshot", "render", "clear", "new render"), events)
    }
}
