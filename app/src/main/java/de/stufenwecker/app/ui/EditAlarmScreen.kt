package de.stufenwecker.app.ui

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.stufenwecker.app.TimeFormat
import de.stufenwecker.app.data.Alarm
import de.stufenwecker.app.data.AlarmStore
import de.stufenwecker.app.data.SettingsStore
import de.stufenwecker.app.schedule.Alarms
import de.stufenwecker.app.schedule.Planner
import de.stufenwecker.app.tado.TadoClient
import de.stufenwecker.app.tado.TadoHeater

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EditAlarmScreen(alarmId: Int, onBack: () -> Unit, onSettings: () -> Unit) {
    val context = LocalContext.current
    val settings by SettingsStore.settings.collectAsState()
    val original = remember(alarmId) {
        AlarmStore.get(alarmId) ?: Alarm(id = 0, lightLeadMin = SettingsStore.current.lightLeadMin)
    }
    var hour by rememberSaveable { mutableStateOf(original.hour) }
    var minute by rememberSaveable { mutableStateOf(original.minute) }
    var days by rememberSaveable { mutableStateOf(original.days) }
    var lightEnabled by rememberSaveable { mutableStateOf(original.lightEnabled) }
    var lead by rememberSaveable { mutableStateOf(original.lightLeadMin) }
    var heatEnabled by rememberSaveable { mutableStateOf(original.heatEnabled) }
    var picking by rememberSaveable { mutableStateOf<String?>(null) } // "WAKE" oder "LIGHT"
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }

    val edited = original.copy(hour = hour, minute = minute, days = days, lightEnabled = lightEnabled,
        lightLeadMin = lead, heatEnabled = heatEnabled, enabled = true)
    val changed = alarmId == 0 || edited != original.copy(enabled = true)
    fun save() {
        val stored = Alarms.save(context, edited)
        Toast.makeText(context, Alarms.summary(context, stored, SettingsStore.current, Alarms.shouldDimOnSet(SettingsStore.current)),
            Toast.LENGTH_LONG).show()
        onBack()
    }
    fun leave() { if (changed && alarmId != 0) confirmDiscard = true else onBack() }
    BackHandler { leave() }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(if (alarmId == 0) "Neuer Wecker" else "Wecker") },
            navigationIcon = { IconButton(onClick = ::leave) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
            actions = {
                if (alarmId != 0) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Löschen") }
            },
        )
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(Modifier.fillMaxWidth().clickable { picking = "WAKE" }, horizontalAlignment = Alignment.CenterHorizontally) {
                Hint("Weckzeit – dann klingelt das Handy")
                Text(TimeFormat.hm(hour, minute), fontSize = 64.sp, fontWeight = FontWeight.Light)
            }

            SectionCard("Ablauf") {
                Hint("Tippe auf eine Uhrzeit, um sie zu ändern. Wachst du früher auf, schalte den Wecker einfach aus – dann klingelt das Handy nicht mehr.")
                if (settings.hue.isReady) {
                    SwitchRow("💡 Sonnenaufgang (Hue)",
                        if (lightEnabled) "$lead Min. vorher · endet in deinem Licht" else "Aus",
                        lightEnabled) { lightEnabled = it }
                    if (lightEnabled) {
                        val (lh, lm) = Planner.minus(hour, minute, lead)
                        Row(Modifier.fillMaxWidth().clickable { picking = "LIGHT" }, verticalAlignment = Alignment.CenterVertically) {
                            Text("Sonnenaufgang beginnt um", Modifier.weight(1f))
                            Text(TimeFormat.hm(lh, lm), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                        }
                        Stepper("Dauer", "$lead Min.", onMinus = { lead = (lead - 5).coerceAtLeast(5) },
                            onPlus = { lead = (lead + 5).coerceAtMost(240) })
                        if (lead != settings.lightLeadMin) {
                            TextButton(onClick = { lead = settings.lightLeadMin }) {
                                Text("Standardzeit übernehmen (Licht ${settings.lightLeadMin} Min. vorher)")
                            }
                        }
                    }
                } else {
                    NavRow("💡 Sonnenaufgang (Hue)", "Erst Philips Hue in den Einstellungen einrichten", onSettings)
                }
                val tado = settings.tado
                if (tado.enabled && tado.hasZone && TadoClient(context).isConnected) {
                    val (hh, hm) = Planner.minus(hour, minute, tado.leadMin)
                    SwitchRow("🔥 Heizung (Tado)",
                        if (heatEnabled) "${tado.zoneName} auf ${TadoHeater.format(tado.celsius)} ab ${TimeFormat.hm(hh, hm)}" else "Aus",
                        heatEnabled) { heatEnabled = it }
                } else {
                    NavRow("🔥 Heizung (Tado)", "Erst Tado in den Einstellungen einrichten", onSettings)
                }
                Row(Modifier.fillMaxWidth().clickable { picking = "WAKE" }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("📱 Handy klingelt")
                        Hint("Weckzeit · wird langsam lauter")
                    }
                    Text(TimeFormat.hm(hour, minute), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
                }
            }

            SectionCard("Wiederholen") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Planner.dayNames.forEachIndexed { i, name ->
                        val bit = 1 shl i
                        FilterChip(selected = (days and bit) != 0, onClick = { days = days xor bit }, label = { Text(name) })
                    }
                }
                Hint(if (days == 0) "Einmalig – an keinem Tag wiederholen" else "Wiederholen: " + Planner.daysLabel(days))
            }

            Button(onClick = ::save, modifier = Modifier.fillMaxWidth()) { Text("Speichern") }
        }
    }

    picking?.let { which ->
        val (ih, im) = if (which == "LIGHT") Planner.minus(hour, minute, lead) else hour to minute
        TimeDialog(ih, im, onDismiss = { picking = null }) { h, m ->
            if (which == "WAKE") {
                hour = h; minute = m; picking = null
            } else {
                val diff = (((hour * 60 + minute) - (h * 60 + m)) % 1440 + 1440) % 1440
                when {
                    diff == 0 -> Toast.makeText(context, "Der Lichtwecker muss vor der Weckzeit starten.", Toast.LENGTH_SHORT).show()
                    diff > 240 -> Toast.makeText(context, "Höchstens 4 Stunden vor der Weckzeit.", Toast.LENGTH_SHORT).show()
                    else -> { lead = diff; picking = null }
                }
            }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Wecker löschen?") },
            confirmButton = { TextButton(onClick = { Alarms.delete(context, original); confirmDelete = false; onBack() }) { Text("Löschen") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Abbrechen") } },
        )
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Änderungen verwerfen?") },
            confirmButton = { TextButton(onClick = { confirmDiscard = false; onBack() }) { Text("Verwerfen") } },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Weiter bearbeiten") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimeDialog(hour: Int, minute: Int, onDismiss: () -> Unit, onConfirm: (Int, Int) -> Unit) {
    val state = rememberTimePickerState(initialHour = hour, initialMinute = minute, is24Hour = true)
    var keyboard by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (keyboard) TimeInput(state) else TimePicker(state)
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(state.hour, state.minute) }) { Text("OK") } },
        dismissButton = {
            Row {
                TextButton(onClick = { keyboard = !keyboard }) { Text(if (keyboard) "Ziffernblatt" else "Tastatur") }
                TextButton(onClick = onDismiss) { Text("Abbrechen") }
            }
        },
    )
}
