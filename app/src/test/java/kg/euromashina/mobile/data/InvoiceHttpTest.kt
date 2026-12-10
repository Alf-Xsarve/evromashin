package kg.euromashina.mobile.data

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import org.junit.Assert.*
import org.junit.Test

class InvoiceHttpTest {
    @Test fun actualHttpPostUsesUtf8JsonAndDoesNotFollowRedirects() {
        val server=HttpServer.create(InetSocketAddress("127.0.0.1",0),0)
        var method="";var body="";var contentType="";var auth="";var redirected=false
        server.createContext("/create"){exchange->
            method=exchange.requestMethod;body=exchange.requestBody.bufferedReader(Charsets.UTF_8).use{it.readText()}
            contentType=exchange.requestHeaders.getFirst("Content-Type");auth=exchange.requestHeaders.getFirst("Authorization")
            val reply="""{"Number":"ТЕСТ-1"}""".toByteArray(Charsets.UTF_8)
            exchange.sendResponseHeaders(201,reply.size.toLong());exchange.responseBody.use{it.write(reply)}
        }
        server.createContext("/redirect"){e->e.responseHeaders.add("Location","/other");e.sendResponseHeaders(302,-1);e.close()}
        server.createContext("/other"){e->redirected=true;e.sendResponseHeaders(200,-1);e.close()}
        server.start()
        try {
            val root="http://127.0.0.1:${server.address.port}"
            val payload="""{"Комментарий":"Госномер 288 AR","Posted":false}"""
            val response=UrlConnectionTransport().post(URI("$root/create"),"Basic test",payload)
            assertEquals(201,response.status);assertTrue(response.body.contains("ТЕСТ-1"));assertEquals("POST",method);assertEquals(payload,body)
            assertTrue(contentType.contains("application/json"));assertTrue(contentType.contains("utf-8"));assertEquals("Basic test",auth)
            assertEquals(302,UrlConnectionTransport().post(URI("$root/redirect"),"Basic test",payload).status)
            assertFalse(redirected)
        } finally {server.stop(0)}
    }
}
