package com.michael.myandroidai

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.os.Build
import android.provider.Settings
import android.net.Uri
import android.provider.MediaStore

/** Device controls that either use a public API or open a user-facing Settings screen. */
object DeviceControlFacade {
    fun adjustVolume(context: Context, direction: Int): Boolean {
        if (direction !in setOf(AudioManager.ADJUST_RAISE, AudioManager.ADJUST_LOWER, AudioManager.ADJUST_MUTE, AudioManager.ADJUST_UNMUTE)) return false
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return try {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
            true
        } catch (_: Exception) { false }
    }

    fun setTorch(context: Context, enabled: Boolean): Boolean {
        if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return false
        val camera = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        return try {
            val id = camera.cameraIdList.firstOrNull { camera.getCameraCharacteristics(it)
                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } ?: return false
            camera.setTorchMode(id, enabled)
            true
        } catch (_: Exception) { false }
    }

    fun setBrightness(context: Context, value: Int): Boolean {
        if (value !in 10..255 || !Settings.System.canWrite(context)) return false
        return Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
    }

    fun requestBrightnessAccess(context: Context): Boolean = open(
        context, Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}"))
    )

    fun setDoNotDisturb(context: Context, enabled: Boolean): Boolean {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!manager.isNotificationPolicyAccessGranted) return false
        return try {
            manager.setInterruptionFilter(
                if (enabled) NotificationManager.INTERRUPTION_FILTER_NONE
                else NotificationManager.INTERRUPTION_FILTER_ALL
            )
            true
        } catch (_: SecurityException) { false }
    }

    fun requestDoNotDisturbAccess(context: Context): Boolean =
        open(context, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))

    fun openWifiSettings(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 29) open(context, Intent(Settings.Panel.ACTION_WIFI))
        else open(context, Intent(Settings.ACTION_WIFI_SETTINGS))

    fun openInternetSettings(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 29) open(context, Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
        else open(context, Intent(Settings.ACTION_WIRELESS_SETTINGS))

    fun openBluetoothSettings(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 29) open(context, Intent(Settings.Panel.ACTION_BLUETOOTH))
        else open(context, Intent(Settings.ACTION_BLUETOOTH_SETTINGS))

    fun openCamera(context: Context): Boolean = open(context, Intent(MediaStore.ACTION_IMAGE_CAPTURE))

    fun openHotspotSettings(context: Context): Boolean = open(context, Intent(Settings.ACTION_TETHER_SETTINGS))
    fun openLocationSettings(context: Context): Boolean = open(context, Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
    fun openAirplaneSettings(context: Context): Boolean = open(context, Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS))
    fun openBatterySaverSettings(context: Context): Boolean = open(context, Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
    fun openDisplaySettings(context: Context): Boolean = open(context, Intent(Settings.ACTION_DISPLAY_SETTINGS))

    fun controlMedia(context: Context, action: String): Boolean {
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        val sessions = try {
            manager.getActiveSessions(ComponentName(context, WhatsAppNotificationListener::class.java))
        } catch (_: SecurityException) { return false }
        val controller = sessions.firstOrNull() ?: return false
        return try {
            when (action) {
                "play" -> controller.transportControls.play()
                "pause" -> controller.transportControls.pause()
                "next" -> controller.transportControls.skipToNext()
                "previous" -> controller.transportControls.skipToPrevious()
                else -> return false
            }
            true
        } catch (_: Exception) { false }
    }

    private fun open(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: Exception) { false }
}
