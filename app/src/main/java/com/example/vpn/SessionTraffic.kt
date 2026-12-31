package com.example.vpn

enum class NetworkCheck { NOT_TESTED, CHECKING, VERIFIED, NO_RESPONSE }

data class SessionTraffic(
    val active: Boolean = false,
    val available: Boolean = false,
    val uploaded: Long = 0,
    val downloaded: Long = 0,
    val uploadPerSecond: Long = 0,
    val downloadPerSecond: Long = 0,
    val elapsedMillis: Long = 0,
    val networkCheck: NetworkCheck = NetworkCheck.NOT_TESTED,
)

/** Uses sampled cumulative native counters and a monotonic time source.
 * No device-wide TrafficStats, fabricated traffic, or persisted user activity.
 */
internal class SessionTrafficSampler(private val startedAt: Long) {
    private var previousAt = startedAt
    private var previousUpload = 0L
    private var previousDownload = 0L

    fun sample(now: Long, counts: Pair<Long, Long>?, previous: SessionTraffic): SessionTraffic {
        val elapsed = (now - startedAt).coerceAtLeast(0L)
        if (counts == null || counts.first < 0 || counts.second < 0) {
            return previous.copy(active = true, available = false, uploadPerSecond = 0,
                downloadPerSecond = 0, elapsedMillis = elapsed)
        }
        val (up, down) = counts
        val interval = (now - previousAt).coerceAtLeast(1L)
        fun rate(delta: Long): Long = (delta.coerceAtLeast(0L).toDouble() * 1000 / interval).toLong()
        val result = previous.copy(
            active = true,
            available = true,
            uploaded = up,
            downloaded = down,
            uploadPerSecond = rate(up - previousUpload),
            downloadPerSecond = rate(down - previousDownload),
            elapsedMillis = elapsed,
        )
        previousAt = now
        previousUpload = up
        previousDownload = down
        return result
    }
}
