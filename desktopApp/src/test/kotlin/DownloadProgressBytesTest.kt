import com.example.juke.utils.FastDownloader
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/** Progress has to move while bytes arrive, not jump to 100% once a whole response is buffered. */
class DownloadProgressBytesTest {
    private val body = ByteArray(1_200_000) { (it % 251).toByte() }

    private fun download(rejectRanges: Boolean): Pair<List<Long>, ByteArray> {
        val pool = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = pool
        server.createContext("/song") { ex ->
            val range = ex.requestHeaders.getFirst("Range")?.removePrefix("bytes=")?.split("-")?.map { it.toInt() }
            ex.responseHeaders.add("Accept-Ranges", "bytes")
            when {
                ex.requestMethod == "HEAD" -> { ex.responseHeaders.add("Content-Length", "${body.size}"); ex.sendResponseHeaders(200, -1) }
                range != null && rejectRanges -> ex.sendResponseHeaders(416, -1)
                else -> {
                    val part = if (range == null) body else body.copyOfRange(range[0], range[1] + 1)
                    ex.sendResponseHeaders(if (range == null) 200 else 206, part.size.toLong())
                    ex.responseBody.use { out -> part.toList().chunked(50_000).forEach { out.write(it.toByteArray()); out.flush(); Thread.sleep(20) } }
                }
            }
            ex.close()
        }
        server.start()
        val seen = Collections.synchronizedList(mutableListOf<Long>())
        val file = File.createTempFile("song", ".mp3")
        try {
            runBlocking {
                FastDownloader.downloadSegmented("http://127.0.0.1:${server.address.port}/song", file) { bytes, total ->
                    assertEquals(body.size.toLong(), total)
                    seen += bytes
                }
            }
            return seen.toList() to file.readBytes()
        } finally {
            server.stop(0); pool.shutdownNow(); file.delete()
        }
    }

    @Test fun segmentsAddUpAsTheyArrive() {
        val (seen, bytes) = download(rejectRanges = false)
        assertContentEquals(body, bytes)
        assertEquals(body.size.toLong(), seen.max())
        assertTrue(seen.count { it in 1 until body.size } >= 5, "only ${seen.distinct().size} steps")
    }

    @Test fun singleConnectionFallbackReportsToo() {
        val (seen, bytes) = download(rejectRanges = true)
        assertContentEquals(body, bytes)
        assertEquals(body.size.toLong(), seen.last())
        assertTrue(seen.distinct().size >= 5)
    }
}
