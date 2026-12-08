package de.stufenwecker.app.ui

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import de.stufenwecker.app.StufenweckerApp
import de.stufenwecker.app.TimeFormat
import de.stufenwecker.app.data.Alarm
import de.stufenwecker.app.data.AlarmStore
import de.stufenwecker.app.data.SettingsStore
import de.stufenwecker.app.hue.HueActions
import de.stufenwecker.app.schedule.Alarms
import de.stufenwecker.app.schedule.Planner
import de.stufenwecker.app.service.Phase
import de.stufenwecker.app.service.SessionState
import de.stufenwecker.app.service.WakeService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(onEdit: (Int) -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val alarms by AlarmStore.alarms.collectAsState()
    val settings by SettingsStore.settings.collectAsState()
    val active by SessionState.active.collectAsState()
    val busy by SessionState.lightsBusy.collectAsState()
    // jede Minute neu zeichnen, damit "in 7 Std." stimmt
    var tick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); tick = System.currentTimeMillis() } }
    var checks by remember { mutableLongStateOf(0L) }
    LifecycleResumeEffect(Unit) { checks = System.currentTimeMillis(); onPauseOrDispose {} }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Stufenwecker") },
                actions = {
                    if (settings.hue.isReady) {
                        FilledTonalButton(enabled = !busy, onClick = {
                            StufenweckerApp.scope.launch { HueActions.toggle(context.applicationContext) }
                        }) { Text("💡 Licht") }
                    }
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, contentDescription = "Einstellungen") }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { onEdit(0) },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("Wecker stellen") },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            active?.let { s ->
                item(key = "active") {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                val title = when (s.phase) {
                                    Phase.NONE -> "Wird vorbereitet"
                                    Phase.SUNRISE -> "Sonnenaufgang läuft"
                                    Phase.RING -> "Wecker klingelt"
                                }
                                Text((if (s.isTest) "Probelauf: " else "") + title, style = MaterialTheme.typography.titleMedium)
                                Text("Handy klingelt um " + TimeFormat.clock(s.wake), style = MaterialTheme.typography.bodyMedium)
                            }
                            Button(onClick = { WakeService.dismiss(context) }) { Text("Aus") }
                        }
                    }
                }
            }
            permissionCards(context, checks)?.let { cards -> items(cards, key = { it.first }) { (_, card) -> card() } }
            if (!settings.hue.isPaired) {
                item(key = "setup") {
                    Card(Modifier.clickable(onClick = onSettings)) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Philips Hue – Sonnenaufgang", style = MaterialTheme.typography.titleMedium)
                            Text("Noch einzurichten", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (alarms.isEmpty()) {
                item(key = "empty") {
                    Column(Modifier.fillMaxWidth().padding(top = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Noch kein Wecker", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(8.dp))
                        Hint("Tippe auf „Wecker stellen“ und wähle die Zeit, zu der das Handy klingeln soll. Der Sonnenaufgang wird automatisch davor eingeplant.")
                    }
                }
            }
            items(alarms, key = { it.id }) { alarm ->
                AlarmCard(alarm, tick, onClick = { onEdit(alarm.id) }, onToggle = { Alarms.setEnabled(context, alarm, it) })
            }
        }
    }
}

@Composable
private fun AlarmCard(alarm: Alarm, tick: Long, onClick: () -> Unit, onToggle: (Boolean) -> Unit) {
    val context = LocalContext.current
    val settings = SettingsStore.current
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(TimeFormat.hm(alarm.hour, alarm.minute), fontSize = 44.sp, fontWeight = FontWeight.Light,
                        color = if (alarm.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
                    Text(Planner.daysLabel(alarm.days) + (alarm.label.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.bodyMedium)
                }
                Switch(checked = alarm.enabled, onCheckedChange = onToggle)
            }
            if (alarm.enabled) {
                Spacer(Modifier.height(4.dp))
                if (alarm.snoozeUntil > tick) {
                    Text("Schlummert bis " + TimeFormat.clock(alarm.snoozeUntil), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary)
                }
                Text(Alarms.summary(context, alarm, settings, goodNight = false), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Hinweise, wenn dem Wecker eine Erlaubnis fehlt; null, wenn alles passt. */
private fun permissionCards(context: Context, @Suppress("UNUSED_PARAMETER") refresh: Long): List<Pair<String, @Composable () -> Unit>>? {
    val cards = mutableListOf<Pair<String, @Composable () -> Unit>>()
    val nm = context.getSystemService(NotificationManager::class.java)
    if (Build.VERSION.SDK_INT >= 34 && nm != null && !nm.canUseFullScreenIntent()) {
        cards += "fullscreen" to {
            WarnCard("Vollbild-Wecker erlauben", "Sonst erscheint der Wecker bei gesperrtem Handy nur als Mitteilung.") {
                context.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + context.packageName)))
            }
        }
    }
    val pm = context.getSystemService(PowerManager::class.java)
    if (pm != null && !pm.isIgnoringBatteryOptimizations(context.packageName)) {
        cards += "battery" to {
            WarnCard("Akku nicht einschränken",
                "Manche Hersteller (z. B. Samsung, Xiaomi, Huawei) beenden Apps zusätzlich. Stelle in den App-Einstellungen den Akku für Stufenwecker auf „Nicht eingeschränkt“. Dann erreichen Licht und Heizung auch morgens das WLAN.") {
                @Suppress("BatteryLife")
                context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + context.packageName)))
            }
        }
    }
    return cards.ifEmpty { null }
}

@Composable
private fun WarnCard(title: String, text: String, onFix: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onFix) { Text("Einstellen") }
        }
    }
}
