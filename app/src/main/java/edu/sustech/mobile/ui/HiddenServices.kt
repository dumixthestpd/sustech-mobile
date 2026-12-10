package edu.sustech.mobile.ui

/** Edit visible entries while retaining hidden selections at their existing anchors. */
internal fun preserveHiddenServices(previous: List<String>, visible: List<String>, allows: (String) -> Boolean): List<String> {
    val remaining = visible.iterator()
    return buildList {
        previous.forEach { key ->
            if (!allows(key)) add(key) else if (remaining.hasNext()) add(remaining.next())
        }
        while (remaining.hasNext()) add(remaining.next())
    }
}
