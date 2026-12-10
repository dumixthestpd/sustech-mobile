package edu.sustech.mobile.core

/** Memory-only authentication input. No generated toString/copy/serialization of secrets. */
class CredentialAttempt internal constructor(
    val sid: String,
    val password: String,
    internal val revision: Any,
)

/** Shares one critical section between credential replacement and conditional result writes. */
internal class CredentialRevision {
    private var revision = Any()

    @Synchronized
    fun capture(read: () -> Pair<String, String>): CredentialAttempt? {
        val (sid, password) = read()
        return if (sid.isEmpty() || password.isEmpty()) null else CredentialAttempt(sid, password, revision)
    }

    @Synchronized
    fun <T> replace(write: () -> T): T {
        // An opaque generation also invalidates A -> B -> A and identical saves.
        revision = Any()
        return write()
    }

    @Synchronized
    fun ifCurrent(attempt: CredentialAttempt, update: () -> Unit): Boolean {
        if (attempt.revision !== revision) return false
        update()
        return true
    }
}
