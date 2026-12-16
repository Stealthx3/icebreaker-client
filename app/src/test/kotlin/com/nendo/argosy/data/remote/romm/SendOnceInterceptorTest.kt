package com.nendo.argosy.data.remote.romm

import java.io.IOException
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SendOnceInterceptorTest {
    private val server = ServerSocket(0)
    private val uploads = AtomicInteger()
    private val client = OkHttpClient.Builder().addInterceptor(SendOnceInterceptor).build()

    @After
    fun tearDown() = server.close()

    /**
     * Answers every GET and drops the connection after reading an upload.
     */
    private fun serve() = thread(isDaemon = true) {
        while (!server.isClosed) {
            val socket = runCatching { server.accept() }.getOrNull() ?: break
            thread(isDaemon = true) {
                socket.use {
                    val input = it.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    while (true) {
                        val requestLine = input.readLine() ?: break
                        val headers = generateSequence { input.readLine()?.takeIf(String::isNotEmpty) }.toList()
                        if (!requestLine.startsWith("GET")) {
                            val length = headers.first { h -> h.startsWith("Content-Length", true) }.substringAfter(":").trim().toInt()
                            repeat(length) { input.read() }
                            uploads.incrementAndGet()
                            break
                        }
                        it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\n\r\n".toByteArray())
                    }
                }
            }
        }
    }

    private fun url(path: String) = "http://localhost:${server.localPort}$path"

    private fun get() = client.newCall(Request.Builder().url(url("/api/heartbeat")).build()).execute().close()

    @Test
    fun `an upload whose answer is lost is not sent again`() {
        serve()
        listOf("/api/saves?rom_id=14", "/api/states/3").forEachIndexed { index, path ->
            get()
            val upload = Request.Builder().url(url(path)).post("save".toRequestBody()).build()
            assertThrows(IOException::class.java) { client.newCall(upload).execute().close() }
            assertEquals(index + 1, uploads.get())
        }
    }
}
