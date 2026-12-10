package meshsurvey.ui

import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HttpTest {
    @Test fun redirectsAreResolvedAndAnUploadIsNeverResentToAnotherHost() {
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = { srv.address.port }
        srv.createContext("/post") { e -> e.responseHeaders.add("Location", "result"); e.sendResponseHeaders(302, -1); e.close() }
        srv.createContext("/result") { e -> val b = "done".toByteArray(); e.sendResponseHeaders(200, b.size.toLong()); e.responseBody.write(b); e.close() }
        srv.createContext("/move") { e -> e.responseHeaders.add("Location", "http://localhost:${port()}/result"); e.sendResponseHeaders(307, -1); e.close() }
        srv.start()
        try {
            assertEquals("done", Http.post("http://127.0.0.1:${port()}/post", "{}"))          // relative Location, then GET
            val e = assertFailsWith<IOException> { Http.post("http://127.0.0.1:${port()}/move", "{}") }
            assertTrue(e.message!!.contains("re-send"), e.message)                              // 127.0.0.1 → localhost is another host
        } finally { srv.stop(0) }
    }
}
