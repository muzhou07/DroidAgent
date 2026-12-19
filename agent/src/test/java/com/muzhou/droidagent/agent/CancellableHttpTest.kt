package com.muzhou.droidagent.agent

import com.muzhou.droidagent.agent.util.useCancellable
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class CancellableHttpTest {
    @Test
    fun cancelsWhileWaitingForHeaders() = verifyCancellation(blockBody = false)

    @Test
    fun cancelsWhileReadingTheBodyAndClosesIt() = verifyCancellation(blockBody = true)

    private fun verifyCancellation(blockBody: Boolean) = runBlocking {
        val call = BlockingCall(blockBody)
        val request = launch {
            call.useCancellable { response -> response.body!!.source().readUtf8Line() }
        }
        try {
            withTimeout(5_000) {
                call.blocked.await()
                request.cancelAndJoin()
            }
            assertTrue(call.isCanceled())
            if (blockBody) assertTrue(call.bodyClosed.get())
        } finally {
            call.unblock.countDown()
            request.cancelAndJoin()
        }
    }

    private class BlockingCall(private val blockBody: Boolean) : Call {
        val blocked = CompletableDeferred<Unit>()
        val unblock = CountDownLatch(1)
        val bodyClosed = AtomicBoolean(false)
        private val canceled = AtomicBoolean(false)
        private val executed = AtomicBoolean(false)
        private val request = Request.Builder().url("https://fixture.invalid").build()

        override fun execute(): Response {
            executed.set(true)
            if (!blockBody) blockUntilCanceled()
            val source = object : Source {
                override fun read(sink: Buffer, byteCount: Long): Long = blockUntilCanceled()
                override fun timeout(): Timeout = Timeout.NONE
                override fun close() { bodyClosed.set(true) }
            }.buffer()
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(object : ResponseBody() {
                    override fun contentType(): MediaType? = null
                    override fun contentLength(): Long = -1
                    override fun source() = source
                })
                .build()
        }

        private fun blockUntilCanceled(): Nothing {
            blocked.complete(Unit)
            unblock.await(8, TimeUnit.SECONDS)
            throw IOException("Fixture response read ended")
        }

        override fun request() = request
        override fun cancel() {
            canceled.set(true)
            unblock.countDown()
        }
        override fun isCanceled() = canceled.get()
        override fun isExecuted() = executed.get()
        override fun timeout(): Timeout = Timeout.NONE
        override fun clone(): Call = BlockingCall(blockBody)
        override fun enqueue(responseCallback: Callback) = error("Unexpected asynchronous call")
    }
}
