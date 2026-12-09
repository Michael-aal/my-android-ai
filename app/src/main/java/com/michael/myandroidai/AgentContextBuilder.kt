package com.michael.myandroidai

import android.app.KeyguardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.PowerManager
import android.view.WindowManager

data class AgentDeviceContext(
    val screen: AgentScreenContext,
    val batteryPercent: Int?,
    val charging: Boolean,
    val networkAvailable: Boolean,
    val screenInteractive: Boolean,
    val keyguardLocked: Boolean,
    val rotation: Int
)

/** Local-only context builder. It does not persist or upload screen/device state. */
object AgentContextBuilder {
    fun build(context: Context, service: AssistantAccessibilityService): AgentDeviceContext {
        val battery = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val batteryPercent = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            .takeIf { it in 0..100 }
        val charging = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS) ==
            BatteryManager.BATTERY_STATUS_CHARGING
        val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = connectivity.activeNetwork
        val capabilities = network?.let(connectivity::getNetworkCapabilities)
        val networkAvailable = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val window = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return AgentDeviceContext(
            screen = AgentScreenReader.read(service),
            batteryPercent = batteryPercent,
            charging = charging,
            networkAvailable = networkAvailable,
            screenInteractive = power.isInteractive,
            keyguardLocked = keyguard.isKeyguardLocked,
            rotation = window.defaultDisplay.rotation
        )
    }
}
