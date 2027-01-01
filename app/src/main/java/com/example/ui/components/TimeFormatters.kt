package com.example.ui.components

import com.example.data.local.EpgProgramEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object TimeFormatters {
    fun formatClock(timeMs: Long, use24Hour: Boolean): String {
        val pattern = if (use24Hour) "HH:mm" else "h:mm a"
        return SimpleDateFormat(pattern, Locale.US).format(Date(timeMs))
    }

    fun formatTimeRange(startMs: Long, endMs: Long, use24Hour: Boolean): String {
        return "${formatClock(startMs, use24Hour)} – ${formatClock(endMs, use24Hour)}"
    }

    fun formatDurationMinutes(startMs: Long, endMs: Long): String {
        val mins = ((endMs - startMs) / 60_000L).coerceAtLeast(1L)
        return if (mins >= 60) {
            val h = mins / 60
            val m = mins % 60
            if (m == 0L) "${h}h" else "${h}h ${m}m"
        } else {
            "${mins}m"
        }
    }

    fun programProgress(program: EpgProgramEntity?, nowMs: Long): Float {
        if (program == null) return 0f
        val span = (program.endTimeMs - program.startTimeMs).coerceAtLeast(1L)
        return ((nowMs - program.startTimeMs).toFloat() / span.toFloat()).coerceIn(0f, 1f)
    }

    fun formatRelativeUpdated(timeMs: Long): String {
        val diffMin = ((System.currentTimeMillis() - timeMs) / 60_000L).coerceAtLeast(0L)
        return when {
            diffMin < 1L -> "Just now"
            diffMin < 60L -> "${diffMin}m ago"
            diffMin < 1440L -> "${diffMin / 60}h ago"
            else -> SimpleDateFormat("MMM d", Locale.US).format(Date(timeMs))
        }
    }
}
