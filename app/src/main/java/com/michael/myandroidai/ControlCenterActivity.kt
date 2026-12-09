package com.michael.myandroidai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

class ControlCenterActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AgentSafetyController.initialize(this)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                primary = Color(0xFF9B7BFF),
                background = Color(0xFF0B0812),
                surface = Color(0xFF171123),
                onBackground = Color.White,
                onSurface = Color.White
            )) {
                val connected by AccessibilityRuntimeState.connectedState
                val foreground by AccessibilityRuntimeState.foregroundPackageState
                val autonomy by AgentSafetyController.autonomyEnabledState
                val gameObserver by AgentSafetyController.gameObserverState
                var audit by remember { mutableStateOf(AgentAuditLog.read(this).take(20)) }
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0B0812)) {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text("J.A.R.V.I.S. Phone Control", style = MaterialTheme.typography.headlineSmall)
                        Text(if (connected) "Accessibility service: Connected" else "Accessibility service: Not connected")
                        Text("Foreground app: $foreground")
                        Text(if (autonomy) "Agent mode: AUTONOMY ENABLED" else "Agent mode: OBSERVER / AUTONOMY OFF")
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Master autonomy switch")
                                Text("OFF by default. Every action checks this setting again.")
                            }
                            Switch(
                                checked = autonomy,
                                onCheckedChange = { enabled ->
                                    AgentSafetyController.setAutonomyEnabled(this@ControlCenterActivity, enabled)
                                    if (!enabled) AssistantAccessibilityService.activeService?.stopAllTasks()
                                    AssistantAccessibilityService.activeService?.refreshSafetyNotification()
                                }
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Game observer-only mode")
                                Text("Blocks injected actions in apps Android identifies as games.")
                            }
                            Switch(
                                checked = gameObserver,
                                onCheckedChange = {
                                    AgentSafetyController.setGameObserverOnly(this@ControlCenterActivity, it)
                                }
                            )
                        }
                        Button(
                            onClick = {
                                AgentSafetyController.setAutonomyEnabled(this@ControlCenterActivity, false)
                                AssistantAccessibilityService.activeService?.stopAllTasks()
                                AssistantAccessibilityService.activeService?.refreshSafetyNotification()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("EMERGENCY STOP — disable all tasks") }
                        Text("Navigation controls")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { AssistantAccessibilityService.activeService?.goBack() }, enabled = connected && autonomy) { Text("Back") }
                            Button(onClick = { AssistantAccessibilityService.activeService?.goHome() }, enabled = connected && autonomy) { Text("Home") }
                            Button(onClick = { AssistantAccessibilityService.activeService?.goRecents() }, enabled = connected && autonomy) { Text("Recents") }
                        }
                        Button(
                            onClick = { AssistantAccessibilityService.activeService?.openNotifications() },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = connected && autonomy
                        ) { Text("Open notifications") }
                        Button(
                            onClick = { AssistantAccessibilityService.activeService?.openQuickSettings() },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = connected && autonomy
                        ) { Text("Open Quick Settings") }
                        Text("Local encrypted audit log")
                        Text("Stores action names, package names and outcomes only. Screen text is not logged.")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { audit = AgentAuditLog.read(this@ControlCenterActivity).take(20) }) { Text("Refresh") }
                            Button(onClick = {
                                AgentAuditLog.clear(this@ControlCenterActivity)
                                audit = emptyList()
                            }) { Text("Clear log") }
                        }
                        audit.forEach { entry ->
                            Text(
                                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(entry.timestamp)) +
                                    " • " + entry.action + " • " + entry.packageName + " • " + entry.result,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Safety notes: banking/financial apps and Android-classified games are blocked. Password fields and OTP-like screen text are excluded. Android cannot expose every raw touch or reliably identify every protected app.")
                    }
                }
            }
        }
    }
}
