package com.muzhou.droidagent.agent.util

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Response
import java.util.concurrent.atomic.AtomicBoolean

/** Keep cancellation registered until the caller has consumed and closed the response. */
internal suspend fun <T> Call.runCancellable(block: suspend (Call) -> T): T = coroutineScope {
    val finished = AtomicBoolean(false)
    val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
        suspendCancellableCoroutine<Nothing> { continuation ->
            continuation.invokeOnCancellation {
                if (!finished.get()) this@runCancellable.cancel()
            }
        }
    }
    try {
        withContext(Dispatchers.IO) {
            try {
                currentCoroutineContext().ensureActive()
                block(this@runCancellable)
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                throw failure
            }
        }
    } finally {
        finished.set(true)
        watcher.cancel()
    }
}

internal suspend fun <T> Call.useCancellable(block: suspend (Response) -> T): T =
    runCancellable { call -> call.execute().use { block(it) } }
