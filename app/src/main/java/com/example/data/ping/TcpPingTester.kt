package com.example.data.ping

import com.example.Config
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class PingTarget(
    val serverId: Long,
    val host: String,
    val port: Int,
)

data class PingResult(
    val serverId: Long,
    val latencyMs: Int, // >=0 ms, or Config.TCP_PING_UNREACHABLE_MS (-1)
    val timestampMillis: Long,
)

/**
 * Measures raw TCP connect time (SYN/ACK handshake) to host:port concurrently with a bounded
 * semaphore and per-socket timeout.
 */
class TcpPingTester(
    private val timeoutMs: Int = Config.TCP_PING_TIMEOUT_MS,
    private val maxConcurrency: Int = Config.TCP_PING_MAX_CONCURRENCY,
) {
    suspend fun measureSingle(target: PingTarget): PingResult = withContext(Dispatchers.IO) {
        val startNanos = System.nanoTime()
        val latencyMs = try {
            Socket().use { socket ->
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(target.host, target.port), timeoutMs)
            }
            val elapsedMs = ((System.nanoTime() - startNanos) / 1_000_000L).toInt()
            elapsedMs.coerceAtLeast(1)
        } catch (_: Exception) {
            Config.TCP_PING_UNREACHABLE_MS
        }
        PingResult(
            serverId = target.serverId,
            latencyMs = latencyMs,
            timestampMillis = System.currentTimeMillis(),
        )
    }

    suspend fun measureAll(
        targets: List<PingTarget>,
        onEachResult: suspend (PingResult, completed: Int, total: Int) -> Unit,
    ): List<PingResult> = coroutineScope {
        if (targets.isEmpty()) return@coroutineScope emptyList()
        val semaphore = Semaphore(maxConcurrency.coerceAtLeast(1))
        val total = targets.size
        val completedCounter = java.util.concurrent.atomic.AtomicInteger(0)

        targets.map { target ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val result = measureSingle(target)
                    val done = completedCounter.incrementAndGet()
                    onEachResult(result, done, total)
                    result
                }
            }
        }.awaitAll()
    }
}
