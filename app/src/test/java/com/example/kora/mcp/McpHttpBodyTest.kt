package com.example.kora.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream

class McpHttpBodyTest {

    @Test
    fun readsUtf8BodyByContentLengthBytes() {
        val body = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"wait_for_element","arguments":{"label":"হ্যালো"}}}"""
        val bytes = body.toByteArray(Charsets.UTF_8)
        assertEquals(body, bytes.toString(Charsets.UTF_8))
        val parsed = readHttpBody(ByteArrayInputStream(bytes), mapOf("content-length" to bytes.size.toString()))
        assertEquals(body, parsed?.toString(Charsets.UTF_8))
    }

    @Test
    fun readsChunkedRequestBody() {
        val body = """{"jsonrpc":"2.0","id":2,"method":"ping"}"""
        val chunk = body.toByteArray(Charsets.UTF_8)
        val wire = (chunk.size.toString(16) + "\r\n").toByteArray() + chunk + "\r\n0\r\n\r\n".toByteArray()
        val parsed = readHttpBody(ByteArrayInputStream(wire), mapOf("transfer-encoding" to "chunked"))
        assertEquals(body, parsed?.toString(Charsets.UTF_8))
    }

    @Test
    fun rejectsTruncatedInvalidOrOversizedBody() {
        assertNull(readHttpBody(ByteArrayInputStream("abc".toByteArray()), mapOf("content-length" to "10")))
        assertNull(readHttpBody(ByteArrayInputStream(ByteArray(20)), mapOf("content-length" to "20"), maxBytes = 10))
        assertNull(readHttpBody(ByteArrayInputStream("zz\r\n".toByteArray()), mapOf("transfer-encoding" to "chunked")))
        assertNull(readHttpBody(ByteArrayInputStream("".toByteArray()), mapOf("content-length" to "abc")))
    }
}
