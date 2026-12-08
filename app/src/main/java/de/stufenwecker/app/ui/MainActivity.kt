package de.stufenwecker.app.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import de.stufenwecker.app.schedule.Scheduler

class MainActivity : ComponentActivity() {
    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= 33) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        Scheduler.rescheduleAll(this)
        setContent {
            StufenweckerTheme {
                // einfacher Stapel: "main", "edit/<id>", "settings", "hue", "lights", "tado"
                var stack by rememberSaveable { mutableStateOf(listOf("main")) }
                val top = stack.last()
                fun go(route: String) { stack = stack + route }
                fun back() { if (stack.size > 1) stack = stack.dropLast(1) else finish() }
                BackHandler(enabled = stack.size > 1) { back() }
                when {
                    top == "main" -> MainScreen(onEdit = { go("edit/$it") }, onSettings = { go("settings") })
                    top.startsWith("edit/") -> EditAlarmScreen(top.removePrefix("edit/").toInt(), onBack = ::back,
                        onSettings = { go("settings") })
                    top == "settings" -> SettingsScreen(onBack = ::back, onHueSetup = { go("hue") },
                        onHueLights = { go("lights") }, onTado = { go("tado") })
                    top == "hue" -> HueSetupScreen(onBack = ::back, onPaired = { stack = stack.dropLast(1) + "lights" })
                    top == "lights" -> HueLightsScreen(onBack = ::back)
                    top == "tado" -> TadoScreen(onBack = ::back)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Scheduler.rescheduleAll(this)
    }
}
