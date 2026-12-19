package com.roombuilder.app.engine

import com.roombuilder.app.model.BuildPlan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Athena couldn't plan it: no connection, not paired any more, out of plans today, or Claude Code failed there. */
class AthenaUnavailable(message: String) : IOException(message)

/**
 * Plans through the user's Athena server, which runs Claude on their Claude subscription instead of
 * an API key. The same prompt and photos as the API; Athena answers with the filled-in plan. A plan
 * takes minutes, so it's a job: post it, then ask every few seconds until it's done.
 */
class AthenaPlanner(private val baseUrl: String, private val token: String, private val model: String,
                    /** How hard Claude thinks: "medium" is minutes, "high" can be a quarter of an hour. */
                    private val effort: String = "medium") {

    suspend fun plan(req: BuildRequest, onStatus: (String) -> Unit = {}): BuildPlan = withContext(Dispatchers.IO) {
        val planner = ClaudePlanner("", model)
        val pr = planner.prompt(req, viaTool = false)
        val body = JSONObject()
            .put("system", pr.system).put("content", pr.content).put("schema", pr.schema).put("model", alias(model)).put("effort", effort)
        onStatus("Sending to Athena…")
        val started = call("POST", "/auth/roombuilder/plan", body, readTimeout = 120_000)
        val job = started.optString("job").ifEmpty { throw AthenaUnavailable("Athena didn't start the plan.") }
        val t0 = System.currentTimeMillis()
        var misses = 0
        while (true) {
            delay(3_000)
            val st = try {
                call("GET", "/auth/roombuilder/plan/$job", null, readTimeout = 30_000).also { misses = 0 }
            } catch (e: AthenaUnavailable) {
                // a dropped poll or two on a phone connection is normal; the job carries on in Athena
                if (++misses >= 10) throw e
                continue
            }
            val secs = (System.currentTimeMillis() - t0) / 1000
            when (st.optString("state")) {
                "done" -> return@withContext planner.parse(st.optJSONObject("plan") ?: throw AthenaUnavailable("Athena's plan arrived empty."), req)
                "failed" -> throw AthenaUnavailable(st.optString("error", "Athena couldn't make the plan."))
                else -> onStatus("Claude is drawing up the plan through Athena… ${secs / 60}:${"%02d".format(secs % 60)}")
            }
            // Athena gives up at 20 minutes; a little longer here so its own answer gets through
            if (secs > 22 * 60) throw AthenaUnavailable("Athena took too long.")
        }
        @Suppress("UNREACHABLE_CODE") throw IllegalStateException()
    }

    /** Checks the pairing still holds. */
    suspend fun ping(): Boolean = withContext(Dispatchers.IO) {
        runCatching { call("GET", "/auth/roombuilder/ping", null, readTimeout = 15_000).optBoolean("ok") }.getOrDefault(false)
    }

    private fun call(method: String, path: String, body: JSONObject?, readTimeout: Int): JSONObject =
        request(baseUrl, method, path, body, token, readTimeout)

    companion object {
        /** The Claude Code model to use, from the model named in Settings. */
        fun alias(model: String) = when {
            "sonnet" in model.lowercase() -> "sonnet"
            "haiku" in model.lowercase() -> "haiku"
            else -> "opus"
        }

        /** Trades the code from Athena's RoomBuilder page for this phone's token. Returns (token, name). */
        suspend fun pair(baseUrl: String, code: String, phoneName: String): Pair<String, String> = withContext(Dispatchers.IO) {
            val r = request(baseUrl, "POST", "/auth/roombuilder/claim", JSONObject().put("code", code).put("name", phoneName), null, 20_000)
            val token = r.optString("token")
            if (token.isEmpty()) throw IOException(r.optString("error", "Athena refused the code."))
            token to r.optString("name", phoneName)
        }

        fun normalise(url: String): String {
            var u = url.trim().trimEnd('/')
            if (u.isNotEmpty() && !u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
            return u
        }

        private fun request(baseUrl: String, method: String, path: String, body: JSONObject?, token: String?, readTimeout: Int): JSONObject {
            val conn = try {
                (URL(normalise(baseUrl) + path).openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    connectTimeout = 15_000
                    this.readTimeout = readTimeout
                    instanceFollowRedirects = false
                    setRequestProperty("accept", "application/json")
                    token?.let { setRequestProperty("authorization", "Bearer $it") }
                    if (body != null) { doOutput = true; setRequestProperty("content-type", "application/json") }
                }
            } catch (e: Exception) {
                throw AthenaUnavailable("Athena's address doesn't look right.")
            }
            try {
                body?.let { b -> conn.outputStream.use { it.write(b.toString().toByteArray()) } }
                val code = conn.responseCode
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
                val json = runCatching { JSONObject(text) }.getOrNull()
                if (code in 200..299 && json != null) return json
                val said = json?.optString("error")?.takeIf { it.isNotEmpty() }
                throw AthenaUnavailable(when (code) {
                    401 -> "This phone isn't paired with Athena any more. Pair it again in Settings."
                    403 -> said ?: "Athena refused."
                    429 -> said ?: "Athena's limit for today is used up."
                    in 300..399 -> "Athena asked for a login: check the address in Settings."
                    else -> said ?: "Athena answered with error $code."
                })
            } catch (e: AthenaUnavailable) {
                throw e
            } catch (e: IOException) {
                throw AthenaUnavailable("Couldn't reach Athena (${e.javaClass.simpleName}).")
            } finally {
                conn.disconnect()
            }
        }
    }
}
