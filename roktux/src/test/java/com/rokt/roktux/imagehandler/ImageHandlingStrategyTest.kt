package com.rokt.roktux.imagehandler

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPOutputStream
import okhttp3.Interceptor as OkHttpInterceptor

@RunWith(AndroidJUnit4::class)
class ImageHandlingStrategyTest {
    @Test
    fun `SDK OkHttpClient configures an overall call timeout`() {
        assertEquals(30_000, buildSdkOkHttpClient().callTimeoutMillis)
        assertEquals(
            30_000,
            buildSdkOkHttpClient(OkHttpInterceptor { it.proceed(it.request()) }).callTimeoutMillis,
        )
    }

    @Test
    fun `bounded call factory allows exact limit and rejects one byte over without draining stream`() {
        val limit = 1024L
        val exactClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(ByteArray(limit.toInt()) { 1 }.toResponseBody("image/png".toMediaType()))
                    .build()
            }
            .build()
        val exactFactory = BoundedImageCallFactory(exactClient, maxResponseBytes = limit)
        val request = Request.Builder().url("https://example.com/exact.png").build()

        exactFactory.newCall(request).execute().use { response ->
            assertEquals(limit.toInt(), response.body!!.bytes().size)
        }

        val asyncBytes = AtomicReference<ByteArray>()
        val asyncError = AtomicReference<IOException>()
        val asyncLatch = CountDownLatch(1)
        exactFactory.newCall(request).clone().enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    asyncError.set(e)
                    asyncLatch.countDown()
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            asyncBytes.set(it.body!!.bytes())
                        } catch (e: IOException) {
                            asyncError.set(e)
                        }
                    }
                    asyncLatch.countDown()
                }
            },
        )
        assertTrue(asyncLatch.await(5, TimeUnit.SECONDS))
        assertEquals(null, asyncError.get())
        assertEquals(limit.toInt(), asyncBytes.get()!!.size)

        val totalProduced = AtomicLong(0L)
        val maxStreamBytes = 1_048_576L
        val streamingClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val endlessBody = object : ResponseBody() {
                    override fun contentType(): MediaType = "image/png".toMediaType()

                    override fun contentLength(): Long = -1L

                    override fun source(): BufferedSource = object : Source {
                        override fun read(sink: Buffer, byteCount: Long): Long {
                            val remaining = maxStreamBytes - totalProduced.get()
                            if (remaining <= 0L) return -1L
                            val chunk = minOf(byteCount, 8192L, remaining).toInt()
                            sink.write(ByteArray(chunk))
                            totalProduced.addAndGet(chunk.toLong())
                            return chunk.toLong()
                        }

                        override fun timeout(): Timeout = Timeout.NONE

                        override fun close() = Unit
                    }.buffer()
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(endlessBody)
                    .build()
            }
            .build()
        val boundedStreaming = BoundedImageCallFactory(streamingClient, maxResponseBytes = limit)
        try {
            boundedStreaming.newCall(request).execute().use { response ->
                response.body!!.bytes()
            }
            fail("Expected IOException when response body exceeds limit")
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("exceeds maximum allowed size"))
        }
        assertTrue(
            "BoundedSource must abort before draining unbounded bytes (produced=${totalProduced.get()})",
            totalProduced.get() <= limit + 8192L,
        )
    }

    @Test
    fun `bounded call factory rejects oversized Content-Length before reading body`() {
        val limit = 1024L
        val sourceRead = AtomicBoolean(false)
        val bodyClosed = AtomicBoolean(false)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val body = object : ResponseBody() {
                    override fun contentType(): MediaType = "image/png".toMediaType()

                    override fun contentLength(): Long = -1L

                    override fun source(): BufferedSource = object : Source {
                        override fun read(sink: Buffer, byteCount: Long): Long {
                            sourceRead.set(true)
                            return -1L
                        }

                        override fun timeout(): Timeout = Timeout.NONE

                        override fun close() {
                            bodyClosed.set(true)
                        }
                    }.buffer()

                    override fun close() {
                        bodyClosed.set(true)
                        super.close()
                    }
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Content-Length", (limit + 1L).toString())
                    .body(body)
                    .build()
            }
            .build()
        val factory = BoundedImageCallFactory(client, maxResponseBytes = limit)
        val request = Request.Builder().url("https://example.com/huge.png").build()

        try {
            factory.newCall(request).execute().use {
                fail("Expected IOException for oversized Content-Length")
            }
        } catch (expected: IOException) {
            assertTrue(expected.message.orEmpty().contains("Content-Length"))
        }
        assertFalse("Oversized Content-Length must abort before reading body", sourceRead.get())
        assertTrue("Rejected response body must be closed", bodyClosed.get())

        sourceRead.set(false)
        bodyClosed.set(false)
        val asyncError = AtomicReference<IOException>()
        val latch = CountDownLatch(1)
        factory.newCall(request).enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    asyncError.set(e)
                    latch.countDown()
                }

                override fun onResponse(call: Call, response: Response) {
                    response.close()
                    latch.countDown()
                }
            },
        )
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        assertNotNull("Expected async onFailure for oversized Content-Length", asyncError.get())
        assertTrue(asyncError.get()!!.message.orEmpty().contains("Content-Length"))
        assertFalse("Async oversized Content-Length must abort before reading body", sourceRead.get())
        assertTrue("Async rejected response body must be closed", bodyClosed.get())
    }

    @Test
    fun `NetworkStrategy loads valid images and aborts oversized Content-Length chunked and gzip responses`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val loader = NetworkStrategy().getImageLoader(context)
        try {
            LoopbackImageServer().use { server ->
                val validResult = loader.execute(
                    ImageRequest.Builder(context).data(server.url("/valid.png")).build(),
                )
                assertTrue("Valid PNG should succeed, got $validResult", validResult is SuccessResult)

                val oversizedLength = loader.execute(
                    ImageRequest.Builder(context).data(server.url("/oversized-length.png")).build(),
                )
                assertTrue("Oversized Content-Length should fail", oversizedLength is ErrorResult)
                assertTrue((oversizedLength as ErrorResult).throwable is IOException)
                assertTrue(oversizedLength.throwable.message.orEmpty().contains("Content-Length"))

                val oversizedChunked = loader.execute(
                    ImageRequest.Builder(context).data(server.url("/oversized-chunked.png")).build(),
                )
                assertTrue("Oversized chunked stream should fail", oversizedChunked is ErrorResult)
                assertTrue((oversizedChunked as ErrorResult).throwable is IOException)
                assertTrue(oversizedChunked.throwable.message.orEmpty().contains("exceeds maximum allowed size"))

                val oversizedGzip = loader.execute(
                    ImageRequest.Builder(context).data(server.url("/oversized-gzip.png")).build(),
                )
                assertTrue("Oversized gzip-inflated response should fail", oversizedGzip is ErrorResult)
                assertTrue((oversizedGzip as ErrorResult).throwable is IOException)
                assertTrue(oversizedGzip.throwable.message.orEmpty().contains("exceeds maximum allowed size"))
            }
        } finally {
            loader.shutdown()
        }
    }

    @Test
    fun `OkHttpClientStrategy and OkHttpInterceptorStrategy enforce response size limit`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val clientLoader = OkHttpClientStrategy(OkHttpClient()).getImageLoader(context)
        val interceptorLoader = OkHttpInterceptorStrategy { chain ->
            chain.proceed(chain.request())
        }.getImageLoader(context)
        try {
            LoopbackImageServer().use { server ->
                for (loader in listOf(clientLoader, interceptorLoader)) {
                    val validResult = loader.execute(
                        ImageRequest.Builder(context).data(server.url("/valid.png")).build(),
                    )
                    assertTrue("Valid PNG should succeed, got $validResult", validResult is SuccessResult)

                    val oversizedLength = loader.execute(
                        ImageRequest.Builder(context).data(server.url("/oversized-length.png")).build(),
                    )
                    assertTrue("Oversized Content-Length should fail", oversizedLength is ErrorResult)
                    assertTrue((oversizedLength as ErrorResult).throwable is IOException)
                    assertTrue(oversizedLength.throwable.message.orEmpty().contains("Content-Length"))

                    val oversizedChunked = loader.execute(
                        ImageRequest.Builder(context).data(server.url("/oversized-chunked.png")).build(),
                    )
                    assertTrue("Oversized chunked response should fail", oversizedChunked is ErrorResult)
                    assertTrue((oversizedChunked as ErrorResult).throwable is IOException)
                    assertTrue(oversizedChunked.throwable.message.orEmpty().contains("exceeds maximum allowed size"))

                    val oversizedGzip = loader.execute(
                        ImageRequest.Builder(context).data(server.url("/oversized-gzip.png")).build(),
                    )
                    assertTrue("Oversized gzip response should fail", oversizedGzip is ErrorResult)
                    assertTrue((oversizedGzip as ErrorResult).throwable is IOException)
                    assertTrue(oversizedGzip.throwable.message.orEmpty().contains("exceeds maximum allowed size"))
                }
            }
        } finally {
            clientLoader.shutdown()
            interceptorLoader.shutdown()
        }
    }

    private class LoopbackImageServer : Closeable {
        private val serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        private val running = AtomicBoolean(true)
        private val activeClient = AtomicReference<Socket?>()
        private val validPngBytes = createValidPng()
        private val oversizedGzipBytes = createOversizedGzipPayload()
        private val chunkBytes = ByteArray(65_536)

        private val worker = Thread(
            {
                while (running.get()) {
                    val socket = try {
                        serverSocket.accept()
                    } catch (_: SocketException) {
                        break
                    } catch (_: IOException) {
                        break
                    }
                    activeClient.set(socket)
                    try {
                        socket.use { client ->
                            client.soTimeout = 5_000
                            val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.US_ASCII))
                            val requestLine = reader.readLine() ?: return@use
                            while (true) {
                                val headerLine = reader.readLine()
                                if (headerLine.isNullOrEmpty()) break
                            }
                            val path = requestLine.split(' ').getOrNull(1).orEmpty()
                            val out = client.getOutputStream()
                            when (path) {
                                "/valid.png" -> {
                                    val headers = buildString {
                                        append("HTTP/1.1 200 OK\r\n")
                                        append("Content-Type: image/png\r\n")
                                        append("Content-Length: ${validPngBytes.size}\r\n")
                                        append("Connection: close\r\n\r\n")
                                    }
                                    out.write(headers.toByteArray(Charsets.US_ASCII))
                                    out.write(validPngBytes)
                                    out.flush()
                                }

                                "/oversized-length.png" -> {
                                    val headers = buildString {
                                        append("HTTP/1.1 200 OK\r\n")
                                        append("Content-Type: image/png\r\n")
                                        append("Content-Length: ${DEFAULT_MAX_IMAGE_RESPONSE_BYTES + 1L}\r\n")
                                        append("Connection: close\r\n\r\n")
                                    }
                                    out.write(headers.toByteArray(Charsets.US_ASCII))
                                    out.flush()
                                }

                                "/oversized-chunked.png" -> {
                                    val headers = buildString {
                                        append("HTTP/1.1 200 OK\r\n")
                                        append("Content-Type: image/png\r\n")
                                        append("Transfer-Encoding: chunked\r\n")
                                        append("Connection: close\r\n\r\n")
                                    }
                                    out.write(headers.toByteArray(Charsets.US_ASCII))
                                    val chunkHeader = "${chunkBytes.size.toString(16)}\r\n".toByteArray(Charsets.US_ASCII)
                                    val crlf = "\r\n".toByteArray(Charsets.US_ASCII)
                                    val totalChunks = ((DEFAULT_MAX_IMAGE_RESPONSE_BYTES / chunkBytes.size) + 16).toInt()
                                    repeat(totalChunks) {
                                        out.write(chunkHeader)
                                        out.write(chunkBytes)
                                        out.write(crlf)
                                        out.flush()
                                    }
                                    out.write("0\r\n\r\n".toByteArray(Charsets.US_ASCII))
                                    out.flush()
                                }

                                "/oversized-gzip.png" -> {
                                    val headers = buildString {
                                        append("HTTP/1.1 200 OK\r\n")
                                        append("Content-Type: image/png\r\n")
                                        append("Content-Encoding: gzip\r\n")
                                        append("Content-Length: ${oversizedGzipBytes.size}\r\n")
                                        append("Connection: close\r\n\r\n")
                                    }
                                    out.write(headers.toByteArray(Charsets.US_ASCII))
                                    out.write(oversizedGzipBytes)
                                    out.flush()
                                }

                                else -> {
                                    out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                                    out.flush()
                                }
                            }
                        }
                    } catch (_: IOException) {
                        // Expected when client aborts oversized streams early.
                    } finally {
                        activeClient.compareAndSet(socket, null)
                    }
                }
            },
            "loopback-image-test-server",
        ).apply {
            isDaemon = true
            start()
        }

        fun url(path: String): String = "http://127.0.0.1:${serverSocket.localPort}$path"

        override fun close() {
            running.set(false)
            runCatching { activeClient.getAndSet(null)?.close() }
            runCatching { serverSocket.close() }
            worker.join(2_000)
        }
    }

    companion object {
        private fun createValidPng(): ByteArray {
            val output = ByteArrayOutputStream()
            val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.RED)
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output))
            return output.toByteArray()
        }

        private fun createOversizedGzipPayload(): ByteArray {
            val output = ByteArrayOutputStream()
            val block = ByteArray(65_536)
            val blocks = ((DEFAULT_MAX_IMAGE_RESPONSE_BYTES + 2L * 1024L * 1024L) / block.size).toInt()
            GZIPOutputStream(output).use { gzip ->
                repeat(blocks) {
                    gzip.write(block)
                }
            }
            return output.toByteArray()
        }
    }
}
