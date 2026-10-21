package com.jarvis.assistant.runtime

object RuntimeDiscoveryPolicy {
    fun shouldOffer(version: String, required: Boolean, dismissed: String): Boolean = required || version != dismissed
    fun due(lastAttempt: Long, failures: Int, now: Long): Boolean {
        val wait = if (failures == 0) 21600000L else (60000L shl failures.coerceIn(0, 8)).coerceAtMost(21600000L)
        return now >= lastAttempt && now - lastAttempt >= wait
    }
}
