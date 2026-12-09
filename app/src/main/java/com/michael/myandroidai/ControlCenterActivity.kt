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
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

class ControlCenterActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0B0812)) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text("J.A.R.V.I.S. Phone Control", style = MaterialTheme.typography.headlineSmall)
                        Text(if (connected) "Accessibility service: Connected" else "Accessibility service: Not connected")
                        Text("Foreground app: $foreground")
                        Text("Milestone 1 — navigation controls")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { AssistantAccessibilityService.activeService?.goBack() }, enabled = connected) { Text("Back") }
                            Button(onClick = { AssistantAccessibilityService.activeService?.goHome() }, enabled = connected) { Text("Home") }
                            Button(onClick = { AssistantAccessibilityService.activeService?.goRecents() }, enabled = connected) { Text("Recents") }
                        }
                        Button(
                            onClick = { AssistantAccessibilityService.activeService?.openNotifications() },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = connected
                        ) { Text("Open notifications") }
                        Button(
                            onClick = { AssistantAccessibilityService.activeService?.openQuickSettings() },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = connected
                        ) { Text("Open Quick Settings") }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text("These controls only run while you have enabled the Full Control accessibility service in Android Settings.")
                    }
                }
            }
        }
    }
}
