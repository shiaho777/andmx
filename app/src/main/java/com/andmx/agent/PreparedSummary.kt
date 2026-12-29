package com.andmx.agent

import com.andmx.llm.ApiMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import java.util.concurrent.atomic.AtomicBoolean

internal class PreparedSummary private constructor(
    private val snapshot: List<ApiMessage>,
    private val work: Deferred<ContextCompactor.CompactionResult?>,
) {
    val ready get() = work.isCompleted

    fun cancel() = work.cancel()

    suspend fun merge(current: List<ApiMessage>): ContextCompactor.CompactionResult? {
        if (current.size < snapshot.size || snapshot.indices.any { current[it] !== snapshot[it] }) {
            cancel()
            return null
        }
        val summary = work.await() ?: return null
        val combined = summary.compacted + current.drop(snapshot.size)
        return summary.copy(
            compacted = combined,
            tokensBefore = TokenEstimate.forCompaction(current),
            tokensAfter = TokenEstimate.forCompaction(combined),
        )
    }

    companion object {
        private val busy = AtomicBoolean()
        fun start(history: List<ApiMessage>, run: suspend (List<ApiMessage>) -> ContextCompactor.CompactionResult?): PreparedSummary? {
            if (!busy.compareAndSet(false, true)) return null
            val snapshot = history.toList()
            val work = CoroutineScope(Dispatchers.IO).async { attempt { run(snapshot) }.getOrNull() }
            work.invokeOnCompletion { busy.set(false) }
            return PreparedSummary(snapshot, work)
        }
    }
}
