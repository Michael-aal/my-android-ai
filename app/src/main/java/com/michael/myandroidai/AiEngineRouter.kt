package com.michael.myandroidai

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.ArrayAdapter
import android.widget.Toast
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.InputStream
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

enum class AiEngineMode(val label: String) {
    LOCAL("Local on-device"),
    CLOUD("Self-hosted cloud"),
    HYBRID("Hybrid");

    companion object {
        fun from(value: String?): AiEngineMode =
            entries.firstOrNull { it.name == value } ?: HYBRID
    }
}

/**
 * Routes requests between the on-device quick-intent fallback and remote inference.
 * The local fallback is deliberately honest: it is not presented as a full local LLM.
 */
object AiEngineRouter {
    private const val PREFS = "ai_engine_router"
    private const val MODE = "mode"
    private const val ENDPOINT = "self_hosted_endpoint"
    private const val MODEL = "self_hosted_model"
    internal const val MAX_ENDPOINT_CHARS = 2048
    internal const val MAX_MODEL_CHARS = 128
    internal const val MAX_PROMPT_CHARS = 16_000
    internal const val MAX_RESPONSE_BYTES = 1_048_576
    internal const val MAX_BEARER_TOKEN_CHARS = 4096
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ai-engine-router")
    }

    fun mode(context: Context): AiEngineMode =
        AiEngineMode.from(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(MODE, "HYBRID"))

    fun endpoint(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(ENDPOINT, "").orEmpty()

    fun model(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(MODEL, "local-model").orEmpty()

    fun save(context: Context, mode: AiEngineMode, endpoint: String, model: String) {
        val normalizedEndpoint = endpoint.trim().trimEnd('/')
        require(normalizedEndpoint.length <= MAX_ENDPOINT_CHARS) { "Endpoint URL is too long." }
        if (normalizedEndpoint.isNotBlank()) {
            val parsed = URL(normalizedEndpoint)
            require(parsed.protocol.equals("https", true)) {
                "Use an HTTPS endpoint. Plain HTTP is disabled to protect messages in transit."
            }
            require(parsed.host.isNotBlank() && parsed.userInfo == null && parsed.ref == null) {
                "Use a valid HTTPS endpoint without embedded credentials or fragments."
            }
        }
        require(model.trim().isNotBlank()) { "Enter a model name." }
        require(model.trim().length <= MAX_MODEL_CHARS) { "Model name is too long." }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(MODE, mode.name)
            .putString(ENDPOINT, normalizedEndpoint)
            .putString(MODEL, model.trim())
            .apply()
    }

    fun canUseRemote(context: Context): Boolean =
        mode(context) != AiEngineMode.LOCAL &&
            (endpoint(context).isNotBlank() || AiProviderClient.hasKey(context))

    fun canHandle(context: Context): Boolean =
        mode(context) != AiEngineMode.CLOUD || canUseRemote(context)

    fun ask(
        context: Context,
        prompt: String,
        includeMemories: Boolean = true,
        callback: (Result<String>) -> Unit
    ) {
        when (mode(context)) {
            AiEngineMode.LOCAL -> callback(LocalAssistantEngine.respond(prompt))
            AiEngineMode.CLOUD -> askRemote(context, prompt, includeMemories, callback)
            AiEngineMode.HYBRID -> askRemote(context, prompt, includeMemories) { remote ->
                if (remote.isSuccess) callback(remote)
                else {
                    val local = LocalAssistantEngine.respond(prompt)
                    callback(
                        if (local.isSuccess) local
                        else Result.failure(
                            IllegalStateException(
                                "Remote AI failed and no full local language model is installed. " +
                                    (remote.exceptionOrNull()?.message ?: "Configure a self-hosted endpoint.")
                            )
                        )
                    )
                }
            }
        }
    }

    private fun askRemote(
        context: Context,
        prompt: String,
        includeMemories: Boolean,
        callback: (Result<String>) -> Unit
    ) {
        val endpoint = endpoint(context)
        if (endpoint.isNotBlank()) {
            val requestPrompt = if (includeMemories && AssistantMemoryStore.isAiContextEnabled(context)) {
                AssistantPromptContext.withMemories(prompt, AssistantMemoryStore.recall(context))
            } else prompt
            executor.execute {
                callback(runCatching {
                    SelfHostedAiClient.request(
                        endpoint, model(context), requestPrompt,
                        SecureKeyStore.getProviderKey(context, "selfhosted")
                    )
                })
            }
        } else if (AiProviderClient.hasKey(context)) {
            AiProviderClient.ask(context, prompt, includeMemories, callback)
        } else {
            callback(Result.failure(IllegalStateException(
                "No remote endpoint is configured. Add your self-hosted HTTPS endpoint or choose Local mode."
            )))
        }
    }
}

/** Small deterministic offline fallback. A real on-device language model is a separate runtime install. */
private object LocalAssistantEngine {
    fun respond(prompt: String): Result<String> {
        val clean = prompt.trim().lowercase()
        if (clean.isBlank()) return Result.failure(IllegalArgumentException("Enter a message first."))
        val answer = when {
            clean.matches(Regex("^(hi|hello|hey|good morning|good afternoon|good evening)[.! ]*$")) ->
                "Hello. I'm J.A.R.V.I.S. Local quick-response mode is active. A full offline language model is not installed yet."
            clean.matches(Regex("^(thanks|thank you|thx)[.! ]*$")) ->
                "You're welcome. I'm running in local quick-response mode."
            clean in setOf("help", "what can you do", "help me") ->
                "I can handle supported on-device commands. For open-ended reasoning, configure a self-hosted cloud endpoint or install a compatible local model."
            else -> return Result.failure(IllegalStateException(
                "This request needs a language model. Local quick-response mode is active, but a full on-device model is not installed."
            ))
        }
        return Result.success(answer)
    }
}

private object SelfHostedAiClient {
    fun request(endpoint: String, model: String, prompt: String, bearerToken: String?): String {
        require(prompt.length <= AiEngineRouter.MAX_PROMPT_CHARS) { "AI prompt exceeds the 16,000-character limit." }
        require(model.length <= AiEngineRouter.MAX_MODEL_CHARS) { "Model name is too long." }
        require((bearerToken?.length ?: 0) <= AiEngineRouter.MAX_BEARER_TOKEN_CHARS) { "Server token is too long." }
        var connection: HttpURLConnection? = null
        try {
            connection = URL(endpoint).openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.requestMethod = "POST"
            connection.connectTimeout = 12000
            connection.readTimeout = 45000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            connection.setRequestProperty("Accept", "application/json")
            bearerToken?.takeIf { it.isNotBlank() }?.let {
                connection.setRequestProperty("Authorization", "Bearer ${it.trim()}")
            }
            val body = JSONObject()
                .put("model", model)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
                .put("temperature", 0.4)
                .put("max_tokens", 700)
                .toString()
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val response = readBounded(
                if (status in 200..299) connection.inputStream else connection.errorStream,
                AiEngineRouter.MAX_RESPONSE_BYTES
            )
            if (status !in 200..299) {
                throw IllegalStateException("Self-hosted AI returned HTTP $status. Check the endpoint and server logs.")
            }
            val answer = JSONObject(response).optJSONArray("choices")
                ?.optJSONObject(0)?.optJSONObject("message")?.optString("content")?.trim().orEmpty()
            if (answer.isBlank()) throw IllegalStateException("Self-hosted AI returned an empty response.")
            return answer
        } finally {
            connection?.disconnect()
        }
    }

    private fun readBounded(stream: InputStream?, maxBytes: Int): String {
        if (stream == null) return ""
        val output = ByteArrayOutputStream()
        stream.use { input ->
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                require(total <= maxBytes) { "Self-hosted AI response exceeds the 1 MB limit." }
                output.write(buffer, 0, count)
            }
        }
        return String(output.toByteArray(), Charsets.UTF_8)
    }

}

/** Compact settings dialog for selecting the engine and a keyless OpenAI-compatible endpoint. */
object AiEngineSettingsDialog {
    fun show(context: Context) {
        val currentMode = AiEngineRouter.mode(context)
        val modes = AiEngineMode.entries.toList()
        val spinner = Spinner(context).apply {
            adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, modes.map { it.label })
            setSelection(modes.indexOf(currentMode))
        }
        val endpoint = EditText(context).apply {
            hint = "https://your-server.example/v1/chat/completions"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setText(AiEngineRouter.endpoint(context))
        }
        val model = EditText(context).apply {
            hint = "Model name served by your endpoint"
            setSingleLine(true)
            setText(AiEngineRouter.model(context))
        }
        val token = EditText(context).apply {
            hint = "Optional self-hosted bearer token"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val note = android.widget.TextView(context).apply {
            text = "Cloud mode accepts an OpenAI-compatible HTTPS endpoint. You do not need a third-party AI provider key; use a server bearer token when your endpoint requires authentication. Keep the endpoint private and protected. Hybrid tries remote inference first, then conservative local quick replies. A full on-device LLM runtime/model is not installed by this setup yet."
            textSize = 12f
            setPadding(0, 8, 0, 12)
        }
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 8, 40, 0)
            addView(spinner)
            addView(endpoint)
            addView(model)
            addView(token)
            addView(note)
        }
        AlertDialog.Builder(context)
            .setTitle("AI Engine Modes")
            .setView(content)
            .setPositiveButton("Save") { _, _ ->
                try {
                    AiEngineRouter.save(context, modes[spinner.selectedItemPosition], endpoint.text.toString(), model.text.toString())
                    if (token.text.isNotBlank()) SecureKeyStore.saveProviderKey(context, "selfhosted", token.text.toString())
                    Toast.makeText(context, "AI engine settings saved.", Toast.LENGTH_SHORT).show()
                } catch (error: Exception) {
                    Toast.makeText(context, error.message ?: "Invalid AI engine settings.", Toast.LENGTH_LONG).show()
                }
            }
            .setNeutralButton("Remove server token") { _, _ ->
                SecureKeyStore.clearProviderKey(context, "selfhosted")
                Toast.makeText(context, "Saved self-hosted server token removed.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
