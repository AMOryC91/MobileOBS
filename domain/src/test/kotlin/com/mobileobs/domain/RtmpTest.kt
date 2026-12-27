package com.mobileobs.domain

import java.io.DataInputStream
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RtmpTest {
    private fun server(version: Int, action: (Int) -> String?): String? = ServerSocket(0).use { server ->
        val worker = thread {
            runCatching {
                server.accept().use { s ->
                    val input = DataInputStream(s.getInputStream())
                    input.readByte()
                    val c1 = ByteArray(1536).also { input.readFully(it) }
                    s.getOutputStream().apply {
                        write(version)
                        write(ByteArray(1536))
                        write(c1)
                        flush()
                    }
                    input.readFully(ByteArray(1536))
                }
            }
        }
        action(server.localPort).also { worker.join(3000) }
    }

    @Test fun handshakeSucceeds() {
        assertNull(server(3) { checkRtmp("rtmp://127.0.0.1:$it/live", 2000) })
    }

    @Test fun openPortWithWrongProtocolFails() {
        assertNotNull(server(72) { checkRtmp("rtmp://127.0.0.1:$it/live", 2000) })
    }

    @Test fun wrongSchemeFails() {
        assertNotNull(checkRtmp("http://127.0.0.1/live"))
    }

    @Test fun urlAndDelay() {
        assertEquals("rtmp://h/app/key", publishUrl("rtmp://h/app/", " key "))
        assertEquals("rtmp://h/app/name", publishUrl("rtmp://h/app/name", ""))
        assertEquals(5000L, retryDelay(5000, 1))
        assertEquals(20_000L, retryDelay(5000, 3))
        assertEquals(30_000L, retryDelay(5000, 9))
    }
}
