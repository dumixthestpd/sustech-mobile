package edu.sustech.mobile.widget

import kotlin.math.ceil

/** Geometry only; resize rendering never needs a network request. */
object WidgetLayoutPolicy {
    data class Info(val rows: Int, val rowHeight: Int, val header: Boolean, val footer: Boolean)

    fun info(width: Int, height: Int, fontScale: Float): Info {
        val row = ceil(19 * fontScale.coerceAtLeast(1f)).toInt().coerceAtMost((height - 8).coerceAtLeast(1))
        val header = height >= row + 36
        val headerHeight = if (header) 26 else 0
        val available = height - 8 - headerHeight
        val capacity = (available / row).coerceAtLeast(1)
        val limit = if (height < 85) 1 else if (width >= 230) 5 else 3
        val rows = minOf(capacity, limit)
        return Info(rows, row, header, available - rows * row >= 18)
    }

    fun quickBar(width: Int, height: Int, single: Boolean): Boolean = !single && (height < 85 || width >= height * 2)
}
