package com.michael.myandroidai

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * Checks the latest GitHub Release and installs a matching signed APK.
 * Android still displays its system confirmation UI; this app never silently installs.
 */
object UpdateManager {
    private const val RELEASE_API = "https://api.github.com/repos/Michael-aal/my-android-ai/releases/latest"
    private const val ACTION_INSTALL_RESULT = "com.michael.myandroidai.UPDATE_INSTALL_RESULT"
    private const val PREFS = "ota_update_state"
    private const val KEY_WAITING_FOR_INSTALL_PERMISSION = "waiting_for_install_permission"

    fun onActivityResumed(activity: Activity) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(KEY_WAITING_FOR_INSTALL_PERMISSION, false)) return
        if (Build.VERSION.SDK_INT >= 26 && activity.packageManager.canRequestPackageInstalls()) {
            prefs.edit().putBoolean(KEY_WAITING_FOR_INSTALL_PERMISSION, false).apply()
            checkForUpdate(activity, userInitiated = true)
        }
    }

    fun checkForUpdate(activity: Activity, userInitiated: Boolean = false) {
        thread(name = "ota-release-check") {
            try {
                val connection = (URL(RELEASE_API).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 12_000
                    readTimeout = 12_000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                    setRequestProperty("User-Agent", "MyAndroidAI-Updater")
                }
                val response = connection.inputStream.bufferedReader().use { it.readText() }
                connection.disconnect()
                val release = JSONObject(response)
                if (release.optBoolean("draft") || release.optBoolean("prerelease")) {
                    if (userInitiated) showMessage(activity, "No stable update is available.")
                    return@thread
                }

                val currentCode = if (Build.VERSION.SDK_INT >= 28) {
                    activity.packageManager.getPackageInfo(activity.packageName, 0).longVersionCode
                } else {
                    @Suppress("DEPRECATION")
                    activity.packageManager.getPackageInfo(activity.packageName, 0).versionCode.toLong()
                }
                val tag = release.optString("tag_name")
                val targetCode = versionCodeFromTag(tag)
                if (targetCode <= currentCode) {
                    if (userInitiated) showMessage(activity, "You're already on the latest version.")
                    return@thread
                }

                val suffix = if (activity.packageName.endsWith(".fullcontrol")) "fullControl" else "safe"
                val assetName = "my-android-ai-${suffix}.apk"
                val assets = release.optJSONArray("assets") ?: return@thread
                var downloadUrl: String? = null
                var expectedDigest: String? = null
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    if (asset.optString("name") == assetName) {
                        downloadUrl = asset.optString("url").takeIf { it.startsWith("https://") }
                        expectedDigest = asset.optString("digest").takeIf { it.startsWith("sha256:") }
                        break
                    }
                }
                if (downloadUrl == null || expectedDigest == null) {
                    if (userInitiated) showMessage(activity, "This release has no verifiable APK for your installed edition.")
                    return@thread
                }

                activity.runOnUiThread {
                    if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                    android.app.AlertDialog.Builder(activity)
                        .setTitle("J.A.R.V.I.S. update available")
                        .setMessage("Version ${tag.removePrefix("v")} is ready. Android will ask you to confirm installation. Your app data is preserved when the signing key matches.")
                        .setNegativeButton("Later", null)
                        .setPositiveButton("Download and install") { _, _ -> downloadAndInstall(activity, downloadUrl!!, expectedDigest!!) }
                        .show()
                }
            } catch (error: Exception) {
                if (userInitiated) showMessage(activity, "Couldn't check for updates: ${error.message ?: "network error"}")
            }
        }
    }

    private fun versionCodeFromTag(rawTag: String): Long {
        val match = Regex("^v?(\\d+)\\.(\\d+)\\.(\\d+)$").matchEntire(rawTag) ?: return -1
        val (major, minor, patch) = match.destructured
        return major.toLong() * 10000L + minor.toLong() * 100L + patch.toLong()
    }

    private fun downloadAndInstall(activity: Activity, assetApiUrl: String, expectedDigest: String) {
        if (Build.VERSION.SDK_INT >= 26 && !activity.packageManager.canRequestPackageInstalls()) {
            android.app.AlertDialog.Builder(activity)
                .setTitle("Allow J.A.R.V.I.S. updates")
                .setMessage("Android needs permission to install updates downloaded by this app. Enable Allow from this source, then return and check for updates again.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open settings") { _, _ ->
                    activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                        .edit().putBoolean(KEY_WAITING_FOR_INSTALL_PERMISSION, true).apply()
                    activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.packageName)))
                }
                .show()
            return
        }
        val context: Context = activity
        thread(name = "ota-apk-download") {
            try {
                val connection = (URL(assetApiUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    setRequestProperty("Accept", "application/octet-stream")
                    setRequestProperty("User-Agent", "MyAndroidAI-Updater")
                }
                if (connection.responseCode !in 200..299) error("GitHub download failed (${connection.responseCode})")
                val installer = context.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(context.packageName)
                val sessionId = installer.createSession(params)
                try {
                    installer.openSession(sessionId).use { session ->
                        val digest = MessageDigest.getInstance("SHA-256")
                        session.openWrite("update.apk", 0, connection.contentLengthLong).use { output ->
                            connection.inputStream.use { input ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    digest.update(buffer, 0, count)
                                    output.write(buffer, 0, count)
                                }
                            }
                            session.fsync(output)
                        }
                        val actualDigest = "sha256:" + digest.digest().joinToString("") { "%02x".format(it) }
                        if (!actualDigest.equals(expectedDigest, ignoreCase = true)) {
                            error("Downloaded APK checksum did not match the GitHub release digest.")
                        }
                    val intent = Intent(context, UpdateInstallReceiver::class.java).setAction(ACTION_INSTALL_RESULT)
                    val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
                        (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_MUTABLE else 0)
                    val pending = PendingIntent.getBroadcast(context, sessionId, intent, pendingFlags)
                        session.commit(pending.intentSender)
                    }
                } catch (error: Exception) {
                    installer.abandonSession(sessionId)
                    throw error
                } finally {
                    connection.disconnect()
                }
            } catch (error: Exception) {
                showMessage(context, "Update download failed: ${error.message ?: "unknown error"}")
            }
        }
    }

    internal fun installResult(context: Context, status: Int, message: String?) {
        val text = when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> "Android is waiting for your installation approval."
            PackageInstaller.STATUS_SUCCESS -> "J.A.R.V.I.S. was updated successfully."
            else -> "Update could not be installed: ${message ?: "installer error"}"
        }
        showMessage(context, text)
    }

    private fun showMessage(context: Context, message: String) {
        android.os.Handler(context.mainLooper).post {
            Toast.makeText(context.applicationContext, message, Toast.LENGTH_LONG).show()
        }
    }
}
