package de.stufenwecker.app.ui

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import de.stufenwecker.app.StufenweckerApp
import de.stufenwecker.app.TimeFormat
import de.stufenwecker.app.data.AlarmStore
import de.stufenwecker.app.data.EndScene
import de.stufenwecker.app.data.SettingsStore
import de.stufenwecker.app.hue.HueActions
import de.stufenwecker.app.schedule.Planner
import de.stufenwecker.app.schedule.Scheduler
import de.stufenwecker.app.service.SessionState
import de.stufenwecker.app.service.WakeService
import de.stufenwecker.app.tado.TadoClient
import de.stufenwecker.app.tado.TadoHeater
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onHueSetup: () -> Unit, onHueLights: () -> Unit, onTado: () -> Unit) {
    val context = LocalContext.current
    val s by SettingsStore.settings.collectAsState()
    val lastHue by SessionState.lastHueResult.collectAsState()
    val lastTado by SessionState.lastTadoResult.collectAsState()
    val active by SessionState.active.collectAsState()
    fun update(change: (de.stufenwecker.app.data.AppSettings) -> de.stufenwecker.app.data.AppSettings) {
        SettingsStore.update(change)
        Scheduler.rescheduleAll(context)
    }
    val pickTone = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val uri: Uri? = if (Build.VERSION.SDK_INT >= 33) {
            result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        } else {
            @Suppress("DEPRECATION") result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        }
        val title = uri?.let { RingtoneManager.getRingtone(context, it)?.getTitle(context) } ?: ""
        SettingsStore.update { it.copy(ringtoneUri = uri?.toString() ?: "", ringtoneTitle = title) }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Einstellungen") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
        )
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SectionCard("Philips Hue – Sonnenaufgang") {
                NavRow("Hue Bridge",
                    if (s.hue.isPaired) "Verbunden mit " + s.hue.bridgeName.ifBlank { s.hue.bridgeIp } + " – tippen zum Neu-Verbinden"
                    else "Bridge im WLAN suchen und koppeln", onHueSetup)
                if (s.hue.isPaired) {
                    NavRow("Lampen fürs Aufwachen",
                        s.hue.lights.takeIf { it.isNotEmpty() }?.joinToString(", ") { it.name } ?: "Noch keine ausgewählt", onHueLights)
                    SwitchRow("Licht-Knopf auf den Startbildschirm",
                        "Mini-Widget in App-Icon-Größe: ein Tipp schaltet diese Lampen an oder aus. Lange auf den Startbildschirm tippen → Widgets → Stufenwecker → „Licht an/aus“",
                        checked = true, enabled = false) {}
                    SwitchRow("Licht aus beim Wecker stellen",
                        "Stellst du einen Wecker oder schaltest ihn ein, gehen diese Lampen in 10 Sekunden langsam aus.",
                        s.lightsOffOnSet) { v -> update { it.copy(lightsOffOnSet = v) } }
                    Text("Licht am Ende")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        EndScene.entries.forEach { scene ->
                            FilterChip(selected = s.endScene == scene, onClick = { update { it.copy(endScene = scene) } },
                                label = { Text(scene.title) })
                        }
                    }
                    if (s.endScene == EndScene.CUSTOM) {
                        Hint("Helligkeit und Lichtfarbe selbst wählen. Nach dem Ausschalten bleibt das Licht so.")
                        Text("Helligkeit am Ende: ${s.endBrightness} %")
                        Slider(value = s.endBrightness.toFloat(), valueRange = 10f..100f, steps = 17,
                            onValueChange = { v -> SettingsStore.update { it.copy(endBrightness = v.roundToInt()) } })
                        Text("Lichtfarbe am Ende: ${s.endKelvin} K")
                        Slider(value = s.endKelvin.toFloat(), valueRange = 2200f..6500f, steps = 42,
                            onValueChange = { v -> SettingsStore.update { it.copy(endKelvin = (v / 100).roundToInt() * 100) } })
                    } else {
                        val kelvin = (1_000_000.0 / s.endScene.mirek).roundToInt() / 100 * 100
                        Hint("$kelvin K bei ${s.endScene.brightness} % – wie die Hue-Szene „${s.endScene.title}“. Nach dem Ausschalten bleibt das Licht so, auch wenn du schon während des Sonnenaufgangs ausschaltest.")
                    }
                    if (lastHue.isNotBlank()) Hint("Zuletzt – $lastHue")
                }
            }

            SectionCard("Tado – Heizung") {
                val client = TadoClient(context)
                NavRow("Tado-Konto",
                    if (client.isConnected) "Verbunden" + client.homeName.takeIf { it.isNotBlank() }?.let { " mit $it" }.orEmpty() +
                        (if (s.tado.hasZone) " · Raum ${s.tado.zoneName}" else " · Raum wählen")
                    else "Anmelden und Raum wählen", onTado)
                if (client.isConnected && s.tado.hasZone) {
                    SwitchRow("Heizung mit dem Wecker einschalten",
                        "Heizt ${s.tado.zoneName} vor dem Klingeln vor. Einzelne Wecker kannst du ausnehmen.",
                        s.tado.enabled) { v -> update { it.copy(tado = it.tado.copy(enabled = v)) } }
                    Stepper("Temperatur", TadoHeater.format(s.tado.celsius),
                        onMinus = { update { it.copy(tado = it.tado.copy(celsius = (it.tado.celsius - 0.5).coerceAtLeast(5.0))) } },
                        onPlus = { update { it.copy(tado = it.tado.copy(celsius = (it.tado.celsius + 0.5).coerceAtMost(25.0))) } })
                    Stepper("Heizung startet", "${s.tado.leadMin} Min.", "vor der Weckzeit",
                        onMinus = { update { it.copy(tado = it.tado.copy(leadMin = (it.tado.leadMin - 5).coerceAtLeast(0))) } },
                        onPlus = { update { it.copy(tado = it.tado.copy(leadMin = (it.tado.leadMin + 5).coerceAtMost(240))) } })
                    Stepper("Hält die Temperatur", "${s.tado.durationMin} Min.", "danach gilt wieder der Tado-Zeitplan",
                        onMinus = { update { it.copy(tado = it.tado.copy(durationMin = (it.tado.durationMin - 15).coerceAtLeast(15))) } },
                        onPlus = { update { it.copy(tado = it.tado.copy(durationMin = (it.tado.durationMin + 15).coerceAtMost(360))) } })
                    if (s.tado.leadMin == s.lightLeadMin) Hint("Startet zusammen mit dem Sonnenaufgang.")
                    OutlinedButton(onClick = {
                        StufenweckerApp.scope.launch { TadoHeater.heatNow(context.applicationContext, "Test") }
                    }) { Text("Jetzt heizen (Test)") }
                }
                if (lastTado.isNotBlank()) Hint("Zuletzt – $lastTado")
            }

            SectionCard("Standardzeit für neue Wecker") {
                Stepper("Licht startet", "${s.lightLeadMin} Min.", "vor der Weckzeit",
                    onMinus = { SettingsStore.update { it.copy(lightLeadMin = (it.lightLeadMin - 5).coerceAtLeast(5)) } },
                    onPlus = { SettingsStore.update { it.copy(lightLeadMin = (it.lightLeadMin + 5).coerceAtMost(240)) } })
                val (eh, em) = Planner.minus(8, 0, s.lightLeadMin)
                Hint("Beispiel Wecker 08:00: 💡 ${TimeFormat.hm(eh, em)} → 📱 08:00. Der Sonnenaufgang dauert ${s.lightLeadMin} Minuten und ist zur Weckzeit voll hell. Einzelne Wecker kannst du jederzeit abweichend einstellen.")
                TextButton(onClick = {
                    AlarmStore.alarms.value.forEach { a -> AlarmStore.update(a.id) { it.copy(lightLeadMin = s.lightLeadMin) } }
                    Scheduler.rescheduleAll(context)
                }) { Text("Auf alle bestehenden Wecker übertragen") }
            }

            SectionCard("Handy-Wecker") {
                NavRow("Weckton", s.ringtoneTitle.ifBlank { "Standard-Weckton" }) {
                    pickTone.launch(Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, s.ringtoneUri.takeIf { it.isNotBlank() }?.let(Uri::parse)))
                }
                Stepper("Lauter werden über", if (s.crescendoSec == 0) "sofort laut" else "${s.crescendoSec} Sek.",
                    onMinus = { SettingsStore.update { it.copy(crescendoSec = (it.crescendoSec - 15).coerceAtLeast(0)) } },
                    onPlus = { SettingsStore.update { it.copy(crescendoSec = (it.crescendoSec + 15).coerceAtMost(300)) } })
                SwitchRow("Vibrieren", null, s.vibrate) { v -> SettingsStore.update { it.copy(vibrate = v) } }
                Stepper("Schlummern", "${s.snoozeMin} Min.",
                    onMinus = { SettingsStore.update { it.copy(snoozeMin = (it.snoozeMin - 1).coerceAtLeast(1)) } },
                    onPlus = { SettingsStore.update { it.copy(snoozeMin = (it.snoozeMin + 1).coerceAtMost(30)) } })
                Stepper("Automatisch aus nach", "${s.ringTimeoutMin} Min.", "falls niemand reagiert",
                    onMinus = { SettingsStore.update { it.copy(ringTimeoutMin = (it.ringTimeoutMin - 5).coerceAtLeast(5)) } },
                    onPlus = { SettingsStore.update { it.copy(ringTimeoutMin = (it.ringTimeoutMin + 5).coerceAtMost(60)) } })
            }

            SectionCard("Probelauf") {
                Hint(if (s.hue.isReady)
                    "Spielt den ganzen Ablauf im Zeitraffer durch: 1 Minute Sonnenaufgang, dann klingelt das Handy. Nach dem Ausschalten bleibt das Licht wie am Ende eingestellt – mit „Lampen aus“ machst du es wieder aus."
                else "Nach 10 Sekunden klingelt das Handy. Mit Hue kommt vorher eine Minute Sonnenaufgang dazu.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = active == null, onClick = { WakeService.command(context, WakeService.ACTION_TEST) }) {
                        Text("Probelauf starten")
                    }
                    if (s.hue.isReady) {
                        OutlinedButton(onClick = {
                            StufenweckerApp.scope.launch { HueActions.lightsOff(context.applicationContext, SettingsStore.current) }
                        }) { Text("Lampen aus") }
                    }
                }
            }
            Hint("Manche Hersteller (z. B. Samsung, Xiaomi, Huawei) beenden Apps zusätzlich. Stelle in den App-Einstellungen den Akku für Stufenwecker auf „Nicht eingeschränkt“.")
        }
    }
}
