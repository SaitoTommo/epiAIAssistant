package com.phoneai.convo.accumulation

import android.content.Context

/** Pending intent survives KEEP coalescing, process death and retry exhaustion.
 * Revisions prevent finishing one request from clearing a newer arrival. */
object DistillRequests {
    data class Request(val revision: Long, val recentOnly: Boolean, val manual: Boolean)
    private fun prefs(c: Context) = c.getSharedPreferences("distill_requests", Context.MODE_PRIVATE)
    @Synchronized fun request(c: Context, recentOnly: Boolean, manual: Boolean) {
        val p = prefs(c); val key = if (recentOnly) "recent" else "full"
        val revision = p.getLong("sequence", 0) + 1
        check(p.edit().putLong(key, revision).putLong("sequence", revision)
            .putBoolean("manual", manual || p.getBoolean("manual", false)).commit())
    }
    @Synchronized fun peek(c: Context): Request? {
        val p = prefs(c)
        val full = p.getLong("full", 0); val recent = p.getLong("recent", 0)
        return when {
            full > 0 -> Request(full, false, p.getBoolean("manual", false))
            recent > 0 -> Request(recent, true, false)
            else -> null
        }
    }
    @Synchronized fun complete(c: Context, request: Request) {
        val p = prefs(c); val key = if (request.recentOnly) "recent" else "full"
        if (p.getLong(key, 0) != request.revision) return
        val edit = p.edit().remove(key)
        if (!request.recentOnly) edit.remove("manual")
        check(edit.commit())
    }
}
