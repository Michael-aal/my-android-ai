package com.michael.myandroidai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Small, encrypted, on-device context store. Nothing is synced or uploaded by this class. */
object WhatsAppLearningStore {
    private const val PREFS = "whatsapp_local_learning"
    private const val DATA = "encrypted_context"
    private const val KEY_ALIAS = "my_android_ai_whatsapp_context_v1"
    private const val MAX_TURNS = 24
    private const val MAX_CHARS = 10_000

    @Synchronized
    fun append(context: Context, chat: String, role: String, text: String, isGroup: Boolean = false) {
        if (chat.isBlank() || role !in setOf("incoming", "assistant") || text.isBlank()) return
        val root = readRoot(context)
        val key = conversationKey(chat, isGroup)
        val turns = root.optJSONArray(key) ?: JSONArray()
        turns.put(JSONObject().put("role", role).put("text", text.take(1200)))
        while (turns.length() > MAX_TURNS || totalChars(turns) > MAX_CHARS) {
            if (turns.length() == 0) break
            turns.remove(0)
        }
        root.put(key, turns)
        writeRoot(context, root)
    }

    @Synchronized
    fun recall(context: Context, chat: String, isGroup: Boolean = false): String {
        if (chat.isBlank()) return ""
        val turns = readRoot(context).optJSONArray(conversationKey(chat, isGroup)) ?: return ""
        return (0 until turns.length()).mapNotNull { index ->
            val item = turns.optJSONObject(index) ?: return@mapNotNull null
            val role = item.optString("role")
            val text = item.optString("text").trim()
            if (text.isBlank()) null else "${if (role == "incoming") "Contact" else "AI assistant"}: $text"
        }.joinToString("\n")
    }

    @Synchronized
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(DATA).apply()
    }

    private fun conversationKey(chat: String, isGroup: Boolean): String =
        (if (isGroup) "group:" else "contact:") + chat.trim().lowercase()

    private fun totalChars(array: JSONArray): Int =
        (0 until array.length()).sumOf { array.optJSONObject(it)?.optString("text")?.length ?: 0 }

    private fun readRoot(context: Context): JSONObject {
        return try {
            val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(DATA, null)
                ?: return JSONObject()
            val packed = Base64.decode(encoded, Base64.NO_WRAP)
            if (packed.isEmpty()) return JSONObject()
            val ivSize = packed[0].toInt()
            if (ivSize <= 0 || packed.size <= 1 + ivSize) return JSONObject()
            val iv = packed.copyOfRange(1, 1 + ivSize)
            val cipherText = packed.copyOfRange(1 + ivSize, packed.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            JSONObject(String(cipher.doFinal(cipherText), Charsets.UTF_8))
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun writeRoot(context: Context, root: JSONObject) {
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey())
            val iv = cipher.iv
            val encrypted = cipher.doFinal(root.toString().toByteArray(Charsets.UTF_8))
            val packed = byteArrayOf(iv.size.toByte()) + iv + encrypted
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(DATA, Base64.encodeToString(packed, Base64.NO_WRAP)).apply()
        } catch (_: Exception) {
            // Fail closed: never fall back to plaintext storage.
        }
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }
}
