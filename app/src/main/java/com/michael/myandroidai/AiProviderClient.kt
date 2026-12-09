package com.michael.myandroidai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Provider adapter with ordered fallback across providers that have saved keys. */
object AiProviderClient {
    data class Provider(
        val id: String,
        val label: String,
        val endpoint: String,
        val model: String,
        val apiStyle: ApiStyle
    )

    enum class ApiStyle { GEMINI, OPENAI_COMPATIBLE }

    val providers = listOf(
        Provider("gemini", "Google Gemini",
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent",
            "gemini-2.0-flash", ApiStyle.GEMINI),
        Provider("groq", "Groq", "https://api.groq.com/openai/v1/chat/completions",
            "openai/gpt-oss-120b", ApiStyle.OPENAI_COMPATIBLE),
        Provider("openrouter", "OpenRouter", "https://openrouter.ai/api/v1/chat/completions",
            "openrouter/auto", ApiStyle.OPENAI_COMPATIBLE)
    )

    private const val PREFS = "ai_provider_settings"
    private const val ACTIVE_PROVIDER_KEY = "active_provider"
    const val MAX_CONCURRENT_REQUESTS = 3
    private const val MAX_QUEUED_REQUESTS = 12
    private val threadCounter = AtomicInteger()
    // Bound both active and queued work to protect device resources and provider quotas.
    private val executor = ThreadPoolExecutor(
        MAX_CONCURRENT_REQUESTS,
        MAX_CONCURRENT_REQUESTS,
        30L,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(MAX_QUEUED_REQUESTS),
        { runnable -> Thread(runnable, "my-android-ai-${threadCounter.incrementAndGet()}") },
        ThreadPoolExecutor.AbortPolicy()
    ).apply { allowCoreThreadTimeOut(true) }

    fun activeProviderId(context: Context): String {
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(ACTIVE_PROVIDER_KEY, "gemini")
        return providers.firstOrNull { it.id == saved }?.id ?: "gemini"
    }

    fun activeProvider(context: Context): Provider =
        providers.first { it.id == activeProviderId(context) }

    fun setActiveProvider(context: Context, providerId: String) {
        require(providers.any { it.id == providerId }) { "Unsupported AI provider." }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(ACTIVE_PROVIDER_KEY, providerId).apply()
    }

    fun hasKey(context: Context): Boolean =
        providers.any { !SecureKeyStore.getProviderKey(context, it.id).isNullOrBlank() }

    /** Tries the selected provider first, then every other configured provider once. */
    fun ask(context: Context, prompt: String, includeMemories: Boolean = true, callback: (Result<String>) -> Unit) =
        ask(context, prompt, includeMemories, includeKnowledge = true, callback = callback)

    fun ask(context: Context, prompt: String, includeMemories: Boolean, includeKnowledge: Boolean, callback: (Result<String>) -> Unit) {
        if (prompt.isBlank()) {
            callback(Result.failure(IllegalArgumentException("Please enter a message first.")))
            return
        }

        try {
            executor.execute {
                val preferredId = activeProviderId(context)
                val ordered = providers.sortedBy { if (it.id == preferredId) 0 else 1 }
                val configured = ordered.mapNotNull { provider ->
                    SecureKeyStore.getProviderKey(context, provider.id)
                        ?.takeIf { it.isNotBlank() }
                        ?.let { provider to it }
                }

                if (configured.isEmpty()) {
                    callback(Result.failure(IllegalStateException(
                        "No AI provider key is configured. Open Configure AI and save a key for Gemini, Groq, or OpenRouter."
                    )))
                    return@execute
                }

                val requestPrompt = if (includeMemories && AssistantMemoryStore.isAiContextEnabled(context)) {
                    AssistantPromptContext.withMemories(prompt, AssistantMemoryStore.recall(context))
                } else {
                    prompt
                }
                val promptWithKnowledge = if (includeKnowledge) KnowledgeLibrary.withKnowledge(context, requestPrompt) else requestPrompt
                val failures = mutableListOf<String>()
                var answer: String? = null
                var successfulProvider: Provider? = null
                for ((provider, key) in configured) {
                    try {
                        answer = request(provider, key, promptWithKnowledge)
                        successfulProvider = provider
                        break
                    } catch (error: Exception) {
                        failures += "${provider.label}: ${error.message ?: "request failed"}"
                    }
                }

                val result = if (answer != null && successfulProvider != null) {
                    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putString(ACTIVE_PROVIDER_KEY, successfulProvider.id).apply()
                    Result.success(answer)
                } else {
                    Result.failure(IllegalStateException(
                        "All configured AI providers failed. " + failures.joinToString(" | ")
                    ))
                }
                // Callback errors must not trigger another provider request or duplicate callback.
                callback(result)
            }
        } catch (_: RejectedExecutionException) {
            callback(Result.failure(IllegalStateException(
                "The assistant is busy with other AI requests. Wait a moment and try again."
            )))
        }
    }

    private fun request(provider: Provider, apiKey: String, prompt: String): String {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(provider.endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 12000
                readTimeout = 25000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                if (provider.apiStyle == ApiStyle.GEMINI) {
                    setRequestProperty("x-goog-api-key", apiKey)
                } else {
                    setRequestProperty("Authorization", "Bearer $apiKey")
                }
            }

            val body = when (provider.apiStyle) {
                ApiStyle.GEMINI -> JSONObject()
                    .put("contents", JSONArray().put(JSONObject().put("parts",
                        JSONArray().put(JSONObject().put("text", prompt)))))
                    .put("generationConfig", JSONObject().put("temperature", 0.4).put("maxOutputTokens", 700))
                ApiStyle.OPENAI_COMPATIBLE -> JSONObject()
                    .put("model", provider.model)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                    .put("temperature", 0.4)
                    .put("max_tokens", 700)
            }.toString()

            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val responseText = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()

            if (status !in 200..299) {
                throw IllegalStateException(friendlyError(provider, status, responseText))
            }

            val json = JSONObject(responseText)
            val answer = when (provider.apiStyle) {
                ApiStyle.GEMINI -> json.optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)?.optString("text")
                ApiStyle.OPENAI_COMPATIBLE -> json.optJSONArray("choices")?.optJSONObject(0)
                    ?.optJSONObject("message")?.optString("content")
            }?.trim().orEmpty()

            if (answer.isBlank()) {
                throw IllegalStateException("${provider.label} returned an empty response.")
            }
            return answer
        } finally {
            connection?.disconnect()
        }
    }

    private fun friendlyError(provider: Provider, status: Int, responseText: String): String {
        val detail = try {
            JSONObject(responseText).optJSONObject("error")?.optString("message")
                ?.takeIf { it.isNotBlank() && it != "null" }
        } catch (_: Exception) { null }

        return when (status) {
            401, 403 -> "Authentication failed (HTTP $status). Check this provider's saved key."
            400 -> "Request rejected (HTTP 400). ${detail ?: "Check model and request settings."}"
            404 -> "Endpoint or model not found (HTTP 404). ${detail ?: "Check model availability."}"
            429 -> "Rate limit or quota reached (HTTP 429)."
            in 500..599 -> "Provider temporarily unavailable (HTTP $status)."
            else -> "Request failed (HTTP $status). ${detail ?: "Please try again."}"
        }
    }
}
