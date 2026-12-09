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

/** Encrypted, local-only audit and learning storage. No network APIs are used here. */
object AgentAuditLog {
    private const val PREFS = "agent_encrypted_audit"
    private const val DATA = "ciphertext"
    private const val AUDIT_ALIAS = "jarvis_audit_aes_gcm_v1"
    private const val LEARNING_ALIAS = "jarvis_learning_aes_gcm_v1"
    private const val PLAN_ALIAS = "jarvis_task_plan_aes_gcm_v1"
    private const val MAX_ENTRIES = 250
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    data class Entry(val timestamp: Long, val action: String, val packageName: String, val result: String)

    @Synchronized
    fun append(context: Context, action: String, packageName: String, result: String) {
        val entries = read(context).toMutableList()
        entries.add(0, Entry(System.currentTimeMillis(), action.take(64), packageName.take(180), result.take(120)))
        val json = JSONArray()
        entries.take(MAX_ENTRIES).forEach {
            json.put(JSONObject().put("at", it.timestamp).put("action", it.action)
                .put("package", it.packageName).put("result", it.result))
        }
        encryptAndStore(context, json.toString(), AUDIT_ALIAS, PREFS, DATA)
    }

    @Synchronized
    fun read(context: Context): List<Entry> {
        val raw = decryptStored(context, AUDIT_ALIAS, PREFS, DATA) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                Entry(item.optLong("at"), item.optString("action"), item.optString("package"), item.optString("result"))
            }
        } catch (_: Exception) { emptyList() }
    }

    @Synchronized
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    fun encryptPlan(context: Context, plaintext: String): String = encrypt(context, plaintext, PLAN_ALIAS)

    fun decryptPlan(context: Context, encrypted: String): String? = decrypt(context, encrypted, PLAN_ALIAS)

    fun encryptLearning(context: Context, plaintext: String): String =
        encrypt(context, plaintext, LEARNING_ALIAS)

    fun decryptLearning(context: Context, encrypted: String): String? =
        decrypt(context, encrypted, LEARNING_ALIAS)

    fun cryptoShredLearning(context: Context): Boolean {
        val deleted = deleteKey(LEARNING_ALIAS)
        if (deleted) {
            context.getSharedPreferences("agent_learning_encrypted", Context.MODE_PRIVATE).edit().clear().commit()
        }
        return deleted
    }

    private fun encryptAndStore(context: Context, plaintext: String, alias: String, prefs: String, key: String) {
        val encrypted = encrypt(context, plaintext, alias)
        context.getSharedPreferences(prefs, Context.MODE_PRIVATE).edit().putString(key, encrypted).commit()
    }

    private fun decryptStored(context: Context, alias: String, prefs: String, key: String): String? {
        val encrypted = context.getSharedPreferences(prefs, Context.MODE_PRIVATE).getString(key, null) ?: return null
        return decrypt(context, encrypted, alias)
    }

    private fun encrypt(context: Context, plaintext: String, alias: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey(alias))
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + "." +
            Base64.encodeToString(ciphertext, Base64.NO_WRAP)
    }

    private fun decrypt(context: Context, encrypted: String, alias: String): String? {
        return try {
            val parts = encrypted.split(".", limit = 2)
            if (parts.size != 2) return null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val ciphertext = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(alias), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (_: Exception) { null }
    }

    private fun getOrCreateKey(alias: String): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setKeySize(256)
            .build())
        return generator.generateKey()
    }

    private fun deleteKey(alias: String): Boolean = try {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (store.containsAlias(alias)) store.deleteEntry(alias)
        !store.containsAlias(alias)
    } catch (_: Exception) { false }
}
