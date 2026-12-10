package top.linkora.runtime.sdk

import top.linkora.module.contract.RuntimeLogsResponse
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Thread-safe bounded ring buffer for runtime stdout/stderr lines with monotonic
 * cursor pagination and live pipe subscribers.
 */
class RuntimeLogBuffer(
    private val maxLines: Int = 1_000,
    private val maxLineLength: Int = 2_048,
) {
    private val lock = Any()
    private val ring = ArrayDeque<Pair<Long, String>>()
    private var nextSeq: Long = 0L
    private val streamSubscribers = CopyOnWriteArrayList<OutputStream>()

    fun append(rawLine: String) {
        val clean = if (rawLine.length > maxLineLength) {
            rawLine.take(maxLineLength) + "…"
        } else {
            rawLine
        }
        synchronized(lock) {
            ring.addLast(nextSeq to clean)
            nextSeq += 1L
            while (ring.size > maxLines) {
                ring.removeFirst()
            }
        }
        val bytes = (clean + "\n").toByteArray(Charsets.UTF_8)
        streamSubscribers.forEach { stream ->
            try {
                stream.write(bytes)
                stream.flush()
            } catch (_: Exception) {
                streamSubscribers.remove(stream)
                runCatching { stream.close() }
            }
        }
    }

    fun read(cursor: Long, limit: Int): RuntimeLogsResponse {
        val safeCursor = cursor.coerceAtLeast(0L)
        val safeLimit = limit.coerceIn(1, 500)
        synchronized(lock) {
            val matched = ring.asSequence()
                .filter { (seq, _) -> seq >= safeCursor }
                .take(safeLimit)
                .toList()
            val next = matched.lastOrNull()?.first?.plus(1L) ?: nextSeq
            return RuntimeLogsResponse(
                ok = true,
                lines = matched.map { it.second },
                nextCursor = next,
            )
        }
    }

    fun tail(count: Int = 20): List<String> = synchronized(lock) {
        ring.takeLast(count.coerceAtLeast(1)).map { it.second }
    }

    fun clear() = synchronized(lock) {
        ring.clear()
    }

    fun attachSubscriber(out: OutputStream, replayLines: Int = 50) {
        val snapshot = tail(replayLines)
        try {
            snapshot.forEach { line ->
                out.write((line + "\n").toByteArray(Charsets.UTF_8))
            }
            out.flush()
            streamSubscribers.add(out)
        } catch (_: Exception) {
            runCatching { out.close() }
        }
    }

    fun closeAllSubscribers() {
        streamSubscribers.forEach { runCatching { it.close() } }
        streamSubscribers.clear()
    }
}
