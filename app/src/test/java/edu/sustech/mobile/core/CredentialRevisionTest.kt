package edu.sustech.mobile.core

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CredentialRevisionTest {
    private class Account {
        val revision = CredentialRevision()
        var sid = "fixture-a"
        var password = "synthetic-old"
        var validation = "UNVERIFIED"
        var note = ""

        fun attempt() = revision.capture { sid to password }!!
        fun save(id: String = "fixture-a", secret: String = "synthetic-new") = revision.replace {
            sid = id
            password = secret
            validation = "UNVERIFIED"
            note = ""
        }
        fun finish(attempt: CredentialAttempt, accepted: Boolean) = revision.ifCurrent(attempt) {
            validation = if (accepted) "VERIFIED" else "REJECTED"
            if (!accepted) { sid = ""; password = "" }
        }
    }

    @Test fun `old refusal and acceptance cannot change a replacement including same SID`() {
        for (accepted in listOf(false, true)) for (id in listOf("fixture-a", "fixture-b")) {
            val account = Account()
            val old = account.attempt()
            account.save(id)
            assertFalse(account.finish(old, accepted))
            assertEquals(id, account.sid)
            assertEquals("synthetic-new", account.password)
            assertEquals("UNVERIFIED", account.validation)
        }
    }

    @Test fun `outgoing attempt keeps the captured pair after replacement`() {
        val account = Account()
        val outgoing = account.attempt()
        account.save("fixture-b")
        assertEquals("fixture-a", outgoing.sid)
        assertEquals("synthetic-old", outgoing.password)
        assertFalse(outgoing.toString().contains("synthetic-old"))
        assertFalse(outgoing.toString().contains("fixture-a"))
    }

    @Test fun `identical credentials saved again still invalidate the old attempt`() {
        val account = Account()
        val old = account.attempt()
        account.save(secret = account.password)
        assertFalse(account.finish(old, true))
    }

    @Test fun `logout invalidates outstanding results and notes even after the same account returns`() {
        for (accepted in listOf(false, true)) {
            val account = Account()
            val old = account.attempt()
            account.revision.replace { account.sid = ""; account.password = "" }
            assertNull(account.revision.capture { account.sid to account.password })
            assertFalse(account.finish(old, accepted))
            assertFalse(account.revision.ifCurrent(old) { account.note = "old result" })
            account.save("fixture-a", "synthetic-old")
            assertFalse(account.finish(old, accepted))
        }
    }

    @Test fun `current success and explicit refusal apply and can publish their own note`() {
        for (accepted in listOf(false, true)) {
            val account = Account()
            val attempt = account.attempt()
            assertTrue(account.finish(attempt, accepted))
            assertEquals(if (accepted) "VERIFIED" else "REJECTED", account.validation)
            assertEquals(if (accepted) "synthetic-old" else "", account.password)
            assertTrue(account.revision.ifCurrent(attempt) { account.note = "current result" })
            account.save()
            assertFalse(account.revision.ifCurrent(attempt) { account.note = "stale result" })
            assertEquals("", account.note)
        }
    }

    @Test fun `attempt from another revision owner cannot apply`() {
        val account = Account()
        assertFalse(account.finish(Account().attempt(), true))
    }

    @Test fun `replacement and conditional result write share one critical section`() {
        val account = Account()
        val attempt = account.attempt()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val saving = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val result = pool.submit<Boolean> {
                account.revision.ifCurrent(attempt) {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    account.validation = "VERIFIED"
                }
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val replacement = pool.submit {
                saving.countDown()
                account.save()
            }
            assertTrue(saving.await(5, TimeUnit.SECONDS))
            // The writer has started, but cannot finish while the result owns the lock.
            try {
                replacement.get(200, TimeUnit.MILLISECONDS)
                throw AssertionError("Credential replacement crossed an in-progress result write")
            } catch (_: java.util.concurrent.TimeoutException) {
                // Expected: replacement waits for the result's critical section.
            }
            release.countDown()
            assertTrue(result.get(5, TimeUnit.SECONDS))
            replacement.get(5, TimeUnit.SECONDS)
            assertEquals("UNVERIFIED", account.validation)
            assertEquals("synthetic-new", account.password)
        } finally {
            release.countDown()
            pool.shutdownNow()
        }
    }
}
