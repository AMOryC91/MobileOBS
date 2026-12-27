package com.mobileobs.domain

import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.random.Random

private const val HANDSHAKE_SIZE = 1536

fun publishUrl(server: String, key: String): String {
    val base = server.trim().trimEnd('/')
    val name = key.trim()
    return if (name.isEmpty()) base else "$base/$name"
}

/** Задержка растёт вдвое с каждой попыткой, но не больше 30 секунд. */
fun retryDelay(baseMs: Long, attempt: Int): Long =
    minOf(30_000L, baseMs * (1L shl (attempt - 1).coerceIn(0, 4)))

/**
 * Настоящий RTMP handshake (C0/C1/C2), для rtmps поверх TLS.
 * Проверяет только сервер: ключ и публикацию не проверяет.
 * @return null при успехе, иначе текст ошибки.
 */
fun checkRtmp(url: String, timeoutMs: Int = 5000): String? = try {
    val uri = URI(url.trim())
    val secure = uri.scheme.equals("rtmps", true)
    require(secure || uri.scheme.equals("rtmp", true)) { "нужен адрес rtmp:// или rtmps://" }
    val host = requireNotNull(uri.host) { "в адресе нет имени сервера" }
    val port = if (uri.port > 0) uri.port else if (secure) 443 else 1935
    val plain = Socket()
    plain.use {
        plain.connect(InetSocketAddress(host, port), timeoutMs)
        plain.soTimeout = timeoutMs
        val socket = if (!secure) plain else {
            val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(plain, host, port, true) as SSLSocket
            tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            tls.startHandshake()
            tls
        }
        val output = socket.getOutputStream()
        val input = DataInputStream(socket.getInputStream())
        val c1 = Random.nextBytes(HANDSHAKE_SIZE).also { it.fill(0, 0, 8) }
        output.write(3)
        output.write(c1)
        output.flush()
        check(input.readUnsignedByte() == 3) { "сервер ответил не по RTMP" }
        val s1 = ByteArray(HANDSHAKE_SIZE).also { input.readFully(it) }
        output.write(s1)
        output.flush()
        input.readFully(ByteArray(HANDSHAKE_SIZE))
    }
    null
} catch (e: Exception) {
    e.message ?: e.javaClass.simpleName
}
