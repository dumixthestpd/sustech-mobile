package edu.sustech.mobile.core

/** Main-thread ownership of a view's latest request and its credential validity. */
internal class RequestOwnership {
    private var current: Any? = null

    fun begin(isCurrent: () -> Boolean): Request {
        val token = Any()
        current = token
        return Request({ current === token }, isCurrent)
    }

    fun invalidate() { current = null }

    class Request internal constructor(
        private val owns: () -> Boolean,
        private val isCurrent: () -> Boolean,
    ) {
        fun accepts(): Boolean = owns() && isCurrent()

        fun complete(finish: () -> Unit): Boolean {
            if (!owns()) return false
            // Credential replacement suppresses rendering, but this request still owes
            // its spinner cleanup. A superseded/destroyed view owes nothing here.
            finish()
            return isCurrent()
        }
    }
}
