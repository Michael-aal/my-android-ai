package com.michael.myandroidai

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Sends one user-requested camera snapshot to Gemini; it never streams video. */
object VisionAiClient {
    private const val ENDPOINT =
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "my-android-ai-vision").apply { isDaemon = true }
    }

    fun ask(context: Context, question: String, jpegFrame: ByteArray, callback: (Result<String>) -> Unit) {
        if (question.isBlank()) {
            callback(Result.failure(IllegalArgumentException("Ask the robot a question first.")))
            return
        }
        if (jpegFrame.isEmpty()) {
            callback(Result.failure(IllegalArgumentException("The camera has not produced a frame yet.")))
            return
        }
        val key = SecureKeyStore.getProviderKey(context, "gemini")
        if (key.isNullOrBlank()) {
            callback(Result.failure(IllegalStateException(
                "Live Vision needs a Google Gemini API key. Open Configure AI and save a Gemini key."
            )))
            return
        }
        try {
            executor.execute { callback(runCatching { request(key, question.trim(), jpegFrame) }) }
        } catch (error: Exception) {
            callback(Result.failure(error))
        }
    }

    private fun request(apiKey: String, question: String, frame: ByteArray): String {
        var connection: HttpURLConnection? = null
        try {
            val parts = JSONArray()
                .put(JSONObject().put("text",
                    "You are J.A.R.V.I.S., a helpful visual assistant. Answer the user's question " +
                    "using the attached current camera image. Be clear about uncertainty. Do not " +
                    "infer private traits or claim to identify a person. If something is not visible, " +
                    "say so. User question: " + question))
                .put(JSONObject().put("inline_data", JSONObject()
                    .put("mime_type", "image/jpeg")
                    .put("data", Base64.encodeToString(frame, Base64.NO_WRAP)))
                )
            val body = JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
                .put("generationConfig", JSONObject().put("temperature", 0.35).put("maxOutputTokens", 500))

            connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 45_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("x-goog-api-key", apiKey)
            }
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val responseText = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                val detail = try {
                    JSONObject(responseText).optJSONObject("error")?.optString("message")
                } catch (_: Exception) { null }
                throw IllegalStateException(when (status) {
                    401, 403 -> "Gemini authentication failed. Check the saved API key."
                    429 -> "Gemini rate limit or quota reached. Wait a moment and try again."
                    in 500..599 -> "Gemini is temporarily unavailable."
                    else -> "Gemini rejected the vision request (HTTP " + status + "). " + detail.orEmpty()
                })
            }
            val responseParts = JSONObject(responseText).optJSONArray("candidates")
                ?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            val answer = if (responseParts == null) "" else
                (0 until responseParts.length()).mapNotNull { index ->
                    responseParts.optJSONObject(index)?.optString("text")?.takeIf { it.isNotBlank() }
                }.joinToString("\n").trim()
            if (answer.isBlank()) throw IllegalStateException("Gemini returned no visual description. Try again.")
            return answer
        } finally {
            connection?.disconnect()
        }
    }
}
