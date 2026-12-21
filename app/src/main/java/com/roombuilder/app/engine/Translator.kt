package com.roombuilder.app.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Translates a plan's own words (part names, notes, hardware Claude wrote) into Hebrew for the printed
 * materials list: one request for all of them, through Athena when the phone is paired, else the API key.
 */
object Translator {

    internal val SYSTEM = """
        You translate text from a woodworking build plan into Hebrew, the way an Israeli carpenter would write it
        for the workshop or the timber yard: short, plain and using the trade's usual Hebrew terms.
        Keep every number and size exactly as it is (300, 3.5×16, 45 × 70) and write units in Hebrew (מ״מ, ס״מ, מ׳, מ״ל).
        Keep part labels such as P3, and brand, product and standard names (PVA, MDF, OSB, Blum), as they are.
        Translate each text on its own and give exactly one translation per text, in the same order.
    """.trimIndent()

    internal val SCHEMA: JSONObject = JSONObject()
        .put("type", "object")
        .put("properties", JSONObject().put("he", JSONObject()
            .put("type", "array").put("items", JSONObject().put("type", "string"))
            .put("description", "The Hebrew for each text, in the same order")))
        .put("required", JSONArray().put("he"))

    internal fun content(texts: List<String>): JSONArray = JSONArray().put(JSONObject().put("type", "text").put("text",
        "Translate these ${texts.size} texts into Hebrew:\n" + JSONArray(texts).toString(2)))

    /** The Hebrew for each of [texts]. Throws IOException if Claude can't be reached or answers wrongly. */
    suspend fun toHebrew(
        texts: List<String>, apiKey: String, model: String, athenaUrl: String, athenaToken: String,
        onStatus: (String) -> Unit = {},
    ): Map<String, String> {
        if (texts.isEmpty()) return emptyMap()
        val answer: JSONObject = if (athenaUrl.isNotBlank() && athenaToken.isNotBlank()) {
            try {
                onStatus("Translating into Hebrew through Athena…")
                AthenaPlanner(athenaUrl, athenaToken, model).structured(SYSTEM, content(texts), SCHEMA, "sonnet", "low",
                    "Athena couldn't translate it.") { secs -> onStatus("Translating into Hebrew through Athena… ${secs}s") }
            } catch (e: AthenaUnavailable) {
                if (apiKey.isBlank()) throw e
                onStatus("Athena isn't available – translating with your API key…")
                viaApi(texts, apiKey, model)
            }
        } else {
            onStatus("Translating into Hebrew…")
            viaApi(texts, apiKey, model)
        }
        return read(texts, answer)
    }

    internal fun read(texts: List<String>, answer: JSONObject): Map<String, String> {
        val he = answer.optJSONArray("he") ?: throw IOException("Claude's translation arrived empty.")
        if (he.length() != texts.size) throw IOException("Claude translated ${he.length()} of ${texts.size} texts.")
        return texts.indices.mapNotNull { i -> he.optString(i).trim().takeIf { it.isNotEmpty() }?.let { texts[i] to it } }.toMap()
    }

    private suspend fun viaApi(texts: List<String>, apiKey: String, model: String): JSONObject = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) throw IOException("Pair with Athena or add an API key in Settings to translate.")
        val tool = JSONObject().put("name", "give_translations")
            .put("description", "Gives the Hebrew translations, one per text, in order.").put("input_schema", SCHEMA)
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 16000)
            .put("system", "$SYSTEM\nAnswer by calling give_translations.")
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content(texts))))
            .put("tools", JSONArray().put(tool))
            // current models refuse a forced tool choice; the system prompt asks for the tool instead
            .put("tool_choice", JSONObject().put("type", "auto"))
        val conn = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 180_000
            doOutput = true
            setRequestProperty("content-type", "application/json")
            setRequestProperty("x-api-key", apiKey)
            setRequestProperty("anthropic-version", "2023-06-01")
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = runCatching { JSONObject(text).getJSONObject("error").getString("message") }.getOrDefault(text.take(200))
                throw IOException(when (code) {
                    401 -> "Your Anthropic API key was rejected. Check it in Settings."
                    404 -> "Model \"$model\" not found. Change the model name in Settings."
                    429 -> "Rate limited by the API – wait a minute and try again."
                    529 -> "Claude is overloaded right now – try again in a minute."
                    else -> "Claude API error $code: $msg"
                })
            }
            val blocks = JSONObject(text).optJSONArray("content") ?: JSONArray()
            (0 until blocks.length()).map { blocks.getJSONObject(it) }
                .firstOrNull { it.optString("type") == "tool_use" && it.optString("name") == "give_translations" }
                ?.optJSONObject("input") ?: throw IOException("Claude didn't send the translation.")
        } finally {
            conn.disconnect()
        }
    }
}

/** Hebrew that Claude has given before, kept on the phone so a plan printed again needs no new request. */
class TranslationCache(context: Context) {
    private val file = File(context.filesDir, "translations-he.json")
    private val map: MutableMap<String, String> = runCatching {
        val o = JSONObject(file.readText())
        o.keys().asSequence().associateWith { o.getString(it) }.toMutableMap()
    }.getOrDefault(mutableMapOf())

    @Synchronized fun get(en: String): String? = map[en]

    @Synchronized fun putAll(m: Map<String, String>) {
        if (m.isEmpty()) return
        map.putAll(m)
        runCatching { file.writeText(JSONObject(map as Map<*, *>).toString()) }
    }
}
