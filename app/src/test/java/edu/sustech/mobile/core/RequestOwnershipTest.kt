package edu.sustech.mobile.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestOwnershipTest {
    @Test fun `stale success and error finish their spinner without publishing`() {
        for (outcome in listOf("success", "error")) {
            val owner = RequestOwnership()
            var revision = 1
            val request = owner.begin { revision == 1 }
            var refreshing = true
            var rendered = "unchanged"
            revision = 2
            if (request.complete { refreshing = false }) rendered = outcome
            assertFalse("Stale $outcome left its spinner running", refreshing)
            assertEquals("unchanged", rendered)
        }
    }

    @Test fun `older completion cannot stop a newer refresh or publish`() {
        for (outcome in listOf("success", "error")) {
            val owner = RequestOwnership()
            val old = owner.begin { true }
            val current = owner.begin { true }
            var refreshing = true
            assertFalse(old.complete { refreshing = false })
            assertTrue("Older $outcome stopped a newer spinner", refreshing)
            assertFalse(old.accepts())
            assertTrue(current.complete { refreshing = false })
            assertFalse(refreshing)
        }
    }

    @Test fun `exam success and error cannot publish after credential replacement or logout`() {
        for (outcome in listOf("success", "error")) {
            val revision = CredentialRevision()
            val attempt = revision.capture { "fixture-a" to "synthetic" }!!
            val request = RequestOwnership().begin { revision.ifCurrent(attempt) {} }
            assertTrue(request.complete {})
            revision.replace { }
            var exam = "unchanged"
            if (request.accepts()) exam = outcome
            assertEquals("unchanged", exam)
        }
    }

    @Test fun `destroyed view callbacks cannot mutate either old or recreated view`() {
        val owner = RequestOwnership()
        val old = owner.begin { true }
        owner.invalidate()
        var completions = 0
        assertFalse(old.complete { completions++ })
        assertFalse(old.accepts())
        val recreated = owner.begin { true }
        assertFalse(old.complete { completions++ })
        assertFalse(old.accepts())
        assertTrue(recreated.complete { completions++ })
        assertEquals(1, completions)
    }

    @Test fun `current timetable completion and exam callbacks can publish`() {
        val request = RequestOwnership().begin { true }
        var completions = 0
        assertTrue(request.complete { completions++ })
        assertTrue(request.accepts())
        assertEquals(1, completions)
    }

    @Test fun `superseded callbacks do not evaluate their credential predicate`() {
        val owner = RequestOwnership()
        val old = owner.begin { error("Superseded request checked credentials") }
        owner.begin { true }
        assertFalse(old.complete { error("Superseded request stopped spinner") })
        assertFalse(old.accepts())
    }
}
