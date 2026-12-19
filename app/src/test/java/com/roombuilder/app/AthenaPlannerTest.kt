package com.roombuilder.app

import com.roombuilder.app.engine.AthenaPlanner
import com.roombuilder.app.engine.BuildRequest
import com.roombuilder.app.engine.PlanResult
import com.roombuilder.app.engine.PlanRouter
import com.roombuilder.app.model.MaterialSettings
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread

/** The app against a stand-in Athena: pairing, a plan job, and what happens when Athena is gone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AthenaPlannerTest {
    private lateinit var server: ServerSocket
    private lateinit var base: String
    private var sent: JSONObject? = null
    private var polls = 0

    private val plan = JSONObject("""{"title":"Alcove bookcase","summary":"Two bays.","overall":{"width_mm":1180,"height_mm":2380,"depth_mm":300},
        "parts":[{"name":"Side","qty":2,"length_mm":2380,"width_mm":300,"thickness_mm":18,"material":"Plywood","stock":"sheet",
        "boxes":[{"x_mm":0,"y_mm":0,"z_mm":0,"w_mm":18,"h_mm":2380,"d_mm":300},{"x_mm":1162,"y_mm":0,"z_mm":0,"w_mm":18,"h_mm":2380,"d_mm":300}]}],
        "hardware":[],"steps":["Cut the sides."]}""")

    /** method, path, bearer token, body → status and JSON body. */
    private fun handle(method: String, path: String, auth: String?, body: String): Pair<Int, String> = when {
        path == "/athena/auth/roombuilder/claim" ->
            if (JSONObject(body).getString("code") == "ABCD-2345") 200 to """{"ok":true,"token":"tok","name":"POCO X7"}"""
            else 403 to """{"ok":false,"error":"that code is wrong or has expired"}"""
        !path.startsWith("/athena/auth/roombuilder/plan") -> 404 to "{}"
        auth != "Bearer tok" -> 401 to """{"error":"not paired"}"""
        method == "POST" -> { sent = JSONObject(body); 202 to """{"job":"j1"}""" }
        else -> { polls++; 200 to (if (polls < 2) """{"state":"running","elapsed_s":3}""" else JSONObject().put("state", "done").put("plan", plan).toString()) }
    }

    @Before fun start() {
        server = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                sock.use { s ->
                    val inp = s.getInputStream().buffered()
                    fun line(): String { val b = StringBuilder(); while (true) { val c = inp.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) b.append(c.toChar()) }; return b.toString() }
                    val (method, path) = line().split(" ").let { it[0] to it[1] }
                    val headers = generateSequence { line().takeIf { it.isNotEmpty() } }.associate { h -> h.substringBefore(":").lowercase() to h.substringAfter(":").trim() }
                    val len = headers["content-length"]?.toInt() ?: 0
                    val body = String(ByteArray(len).also { var n = 0; while (n < len) n += inp.read(it, n, len - n) })
                    val (code, out) = handle(method, path, headers["authorization"], body)
                    val bytes = out.toByteArray()
                    s.getOutputStream().apply {
                        write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(bytes); flush()
                    }
                }
            }
        }
        base = "http://127.0.0.1:${server.localPort}/athena"
    }

    @After fun stop() = server.close()

    private fun request() = BuildRequest("Floor-to-ceiling bookcase", 1180.0, 2380.0, 300.0, emptyList(), MaterialSettings())

    @Test fun pairsWithTheCode() = runBlocking {
        val (token, name) = AthenaPlanner.pair(base, "ABCD-2345", "POCO X7")
        assertEquals("tok", token); assertEquals("POCO X7", name)
        val wrong = runCatching { AthenaPlanner.pair(base, "WRONG", "x") }.exceptionOrNull()
        assertTrue(wrong?.message ?: "", wrong?.message?.contains("wrong") == true)
    }

    @Test fun plansThroughAthena() = runBlocking {
        val r = PlanRouter.generate(request(), apiKey = "", model = "claude-opus-5-5", forceClaude = true, athenaUrl = base, athenaToken = "tok")
        assertTrue(r.toString(), r is PlanResult.Ok)
        assertEquals("Alcove bookcase", (r as PlanResult.Ok).plan.title)
        assertEquals(null, r.note)
        val s = sent!!
        assertEquals("opus", s.getString("model"))
        // quicker thinking unless asked for more
        assertEquals("medium", s.getString("effort"))
        assertEquals("object", s.getJSONObject("schema").getString("type"))
        // Claude Code fills the schema in; it isn't told about a tool it doesn't have
        assertTrue(!s.getString("system").contains("submit_plan"))
    }

    @Test fun thinkingLongerIsAskedFor() = runBlocking {
        PlanRouter.generate(request(), apiKey = "", model = "claude-opus-5-5", forceClaude = true, athenaUrl = base, athenaToken = "tok", careful = true)
        assertEquals("high", sent!!.getString("effort"))
    }

    @Test fun noAthenaAndNoKeySaysSo() = runBlocking {
        val r = PlanRouter.generate(request(), apiKey = "", model = "claude-opus-5-5", forceClaude = true,
            athenaUrl = "http://127.0.0.1:1/athena", athenaToken = "tok")
        assertTrue(r.toString(), r is PlanResult.Error && r.message.contains("Couldn't reach Athena") && r.message.contains("API key"))
    }

    @Test fun aChangeSendsThePlanBack() = runBlocking {
        val first = (PlanRouter.generate(request(), "", "claude-opus-5-5", forceClaude = true, athenaUrl = base, athenaToken = "tok") as PlanResult.Ok).plan
        polls = 0
        val r = PlanRouter.generate(request().copy(previous = first, change = "The top must reach the bunk ledge at 150 cm"),
            "", "claude-opus-5-5", athenaUrl = base, athenaToken = "tok")
        assertTrue(r.toString(), r is PlanResult.Ok)
        val text = sent!!.getJSONArray("content").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .first { it.getString("type") == "text" }.getString("text")
        assertTrue(text.contains("wants this changed: The top must reach the bunk ledge at 150 cm"))
        assertTrue(text.contains("\"title\":\"Alcove bookcase\""))
        assertTrue(text.contains("whole revised plan"))
    }
}
