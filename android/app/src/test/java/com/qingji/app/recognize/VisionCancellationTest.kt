package com.qingji.app.recognize

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class VisionCancellationTest {
    // 只模拟阻塞读取，不实际连接网络。
    private class Connection : HttpURLConnection(URL("https://example.invalid")) {
        val closed = CountDownLatch(1)
        override fun connect() = Unit
        override fun usingProxy() = false
        override fun disconnect() = closed.countDown()
    }

    @Test
    fun cancellationDisconnectsAndDiscardsLateResponse() = runBlocking {
        val connection = Connection()
        val started = CompletableDeferred<Unit>()
        var delivered = false
        val job = launch(Dispatchers.IO) {
            VisionClient.exchange(connection) {
                started.complete(Unit)
                connection.closed.await(5, TimeUnit.SECONDS)
                "late response"
            }
            delivered = true
        }
        withTimeout(3000L) {
            started.await()
            job.cancelAndJoin()
        }
        assertTrue(job.isCancelled)
        assertFalse(delivered)
        assertEquals(0L, connection.closed.count)
    }

    @Test
    fun completedResponseClosesConnection() = runBlocking {
        val connection = Connection()
        assertEquals("ok", VisionClient.exchange(connection) { "ok" })
        assertEquals(0L, connection.closed.count)
    }
}
