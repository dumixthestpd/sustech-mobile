package edu.sustech.mobile.widget

/** Durable request values; callers serialize access using WidgetPrefs.lock. */
internal class WidgetRefreshQueue(saved: Set<String> = emptySet(), sequence: Long = 0) {
    data class Request(val id: Int, val sequence: Long, val force: Boolean)
    private val requests = linkedMapOf<Int, Request>()
    var sequence: Long = sequence
        private set

    init {
        saved.forEach { value ->
            val parts = value.split(':')
            val id = parts.getOrNull(0)?.toIntOrNull()
            val number = parts.getOrNull(1)?.toLongOrNull()
            val force = parts.getOrNull(2)
            if (parts.size == 3 && id != null && id > 0 && number != null && number > 0 && force in setOf("0", "1")) {
                val row = Request(id, number, force == "1")
                if ((requests[id]?.sequence ?: 0) < number) requests[id] = row
                this.sequence = maxOf(this.sequence, number)
            }
        }
    }

    fun enqueue(id: Int, force: Boolean) {
        if (id <= 0) return
        val previous = requests[id]
        // Periodic ticks merge into queued/in-flight work; a new explicit refresh survives its ACK.
        if (previous != null && !force) return
        requests[id] = Request(id, ++sequence, force || previous?.force == true)
    }

    fun rows(): List<Request> = requests.values.sortedBy { it.sequence }
    fun acknowledge(request: Request) { if (requests[request.id]?.sequence == request.sequence) requests.remove(request.id) }
    fun remove(id: Int) { requests.remove(id) }
    fun retain(valid: (Int) -> Boolean) { requests.keys.filterNot(valid).forEach(requests::remove) }
    fun encode(): Set<String> = requests.values.mapTo(linkedSetOf()) { "${it.id}:${it.sequence}:${if (it.force) 1 else 0}" }
}

/** Stop and commit use the very same lock as configuration changes. Network work never enters it. */
internal class WidgetRefreshRun(private val lock: Any) {
    private var stopped = false
    fun stop() = synchronized(lock) { stopped = true }
    fun active(): Boolean = synchronized(lock) { !stopped }
    fun commit(revision: Long, currentRevision: () -> Long, action: () -> Unit): Boolean = synchronized(lock) {
        if (stopped || revision != currentRevision()) false else { action(); true }
    }
}
