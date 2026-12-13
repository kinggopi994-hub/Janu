package ai.janu.app.engine

import ai.janu.core.model.ChatMessage
import ai.janu.core.model.ModelProvider
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private val http: OkHttpClient by lazy {
    OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).build()
}
private val JSON = "application/json".toMediaType()

object Providers {
    fun build(s: JanuSettings, apiKey: String?): ModelProvider? = when (s.provider) {
        "anthropic" -> if (apiKey.isNullOrBlank()) null else AnthropicProvider(s.model.ifBlank { "claude-sonnet-5-5" }, apiKey)
        else -> {
            val local = Regex("^https?://(localhost|127\\.|10\\.|192\\.168\\.)").containsMatchIn(s.baseUrl)
            if (s.model.isBlank() || (apiKey.isNullOrBlank() && !local)) null
            else OpenAiCompatibleProvider(s.baseUrl, s.model, apiKey)
        }
    }
}

/** Works with OpenAI, OpenRouter, Groq, Together, Gemini's OpenAI-compatible endpoint, Ollama and similar. */
class OpenAiCompatibleProvider(private val baseUrl: String, private val model: String, private val apiKey: String?) : ModelProvider {
    override val id = "openai"
    override val label = "OpenAI-compatible"

    override fun complete(messages: List<ChatMessage>): Result<String> = runCatching {
        val body = JSONObject().put("model", model).put(
            "messages", JSONArray(messages.map { JSONObject().put("role", it.role).put("content", it.content) })
        )
        val req = Request.Builder().url(baseUrl.trimEnd('/') + "/chat/completions")
            .apply { if (!apiKey.isNullOrBlank()) header("Authorization", "Bearer $apiKey") }
            .post(body.toString().toRequestBody(JSON)).build()
        http.newCall(req).execute().use { r ->
            val txt = r.body?.string().orEmpty()
            check(r.isSuccessful) { "HTTP ${r.code}: ${txt.take(200)}" }
            JSONObject(txt).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
        }
    }
}

class AnthropicProvider(private val model: String, private val apiKey: String) : ModelProvider {
    override val id = "anthropic"
    override val label = "Anthropic"

    override fun complete(messages: List<ChatMessage>): Result<String> = runCatching {
        val system = messages.filter { it.role == "system" }.joinToString("\n\n") { it.content }
        val turns = messages.filter { it.role != "system" }
        val body = JSONObject().put("model", model).put("max_tokens", 2048)
            .put("messages", JSONArray(turns.map { JSONObject().put("role", it.role).put("content", it.content) }))
        if (system.isNotBlank()) body.put("system", system)
        val req = Request.Builder().url("https://api.anthropic.com/v1/messages")
            .header("x-api-key", apiKey).header("anthropic-version", "2023-06-01")
            .post(body.toString().toRequestBody(JSON)).build()
        http.newCall(req).execute().use { r ->
            val txt = r.body?.string().orEmpty()
            check(r.isSuccessful) { "HTTP ${r.code}: ${txt.take(200)}" }
            val parts = JSONObject(txt).getJSONArray("content")
            (0 until parts.length()).map { parts.getJSONObject(it) }.filter { it.optString("type") == "text" }.joinToString("") { it.getString("text") }
        }
    }
}
