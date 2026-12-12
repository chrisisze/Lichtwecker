package de.stufenwecker.app.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import de.stufenwecker.app.data.SettingsStore
import de.stufenwecker.app.schedule.Scheduler
import de.stufenwecker.app.tado.TadoClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Tado verbinden (Anmeldung per Gerätecode im Browser) und den Standard-Raum wählen. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TadoScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val client = remember { TadoClient(context) }
    val scope = rememberCoroutineScope()
    val settings by SettingsStore.settings.collectAsState()
    var connected by remember { mutableStateOf(client.isConnected) }
    var waitingUrl by remember { mutableStateOf<String?>(null) }
    var loginJob by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var zones by remember { mutableStateOf<List<TadoClient.Zone>?>(null) }
    var homes by remember { mutableStateOf<List<TadoClient.Home>>(emptyList()) }
    var homeId by remember { mutableIntStateOf(client.homeId) }
    var zonesRound by remember { mutableIntStateOf(0) }
    var homesRound by remember { mutableIntStateOf(0) }
    var homesLoading by remember { mutableStateOf(false) }
    var homesError by remember { mutableStateOf<String?>(null) }

    fun login() {
        error = null
        loginJob?.cancel()
        loginJob = scope.launch {
            try {
                val begun = client.startLogin()
                waitingUrl = begun.url
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(begun.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                val deadline = System.currentTimeMillis() + begun.expiresInSec * 1000L
                while (true) {
                    delay(begun.intervalSec.coerceAtLeast(5) * 1000L)
                    if (client.pollLogin(begun.deviceCode)) break
                    if (System.currentTimeMillis() > deadline) throw IllegalStateException("Anmeldung abgelaufen, bitte nochmal von vorn")
                }
                waitingUrl = null
                homeId = client.homeId
                connected = true
                homesRound++
                zonesRound++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                waitingUrl = null
                error = e.message ?: "Anmeldung fehlgeschlagen"
            }
        }
    }

    LaunchedEffect(connected, homesRound) {
        if (!connected) return@LaunchedEffect
        homesLoading = true
        homesError = null
        try {
            homes = client.homes()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            homesError = e.message ?: "Zuhause konnten nicht geladen werden"
        } finally {
            homesLoading = false
        }
    }

    LaunchedEffect(connected, zonesRound, homeId) {
        if (!connected) return@LaunchedEffect
        zones = null
        zones = try {
            client.zones()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message ?: "Räume konnten nicht geladen werden"
            emptyList()
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Tado – Heizung") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
        )
    }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (!connected) {
                SectionCard("Tado verbinden") {
                    Hint("Für Tado-Thermostate der älteren Generation (V3+). Du meldest dich im Browser bei Tado an und stimmst zu; die App bekommt dafür einen eigenen Zugang. Dein Passwort sieht sie nie.")
                    if (waitingUrl != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CircularProgressIndicator()
                            Text("Warte auf deine Zustimmung bei Tado …")
                        }
                        val url = waitingUrl.orEmpty()
                        TextButton(onClick = {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }) { Text("Tado-Seite erneut öffnen") }
                        TextButton(onClick = { loginJob?.cancel(); waitingUrl = null }) { Text("Abbrechen") }
                    } else {
                        Button(onClick = ::login) { Text("Bei Tado anmelden") }
                    }
                }
            } else {
                SectionCard("Zuhause") {
                    val current = homes.firstOrNull { it.id == homeId }?.name ?: client.homeName.ifBlank { "Zuhause $homeId" }
                    Text("Aktuell: $current", style = MaterialTheme.typography.bodyLarge)
                    when {
                        homesLoading -> CircularProgressIndicator()
                        homesError != null -> Text(homesError.orEmpty(), color = MaterialTheme.colorScheme.error)
                        homes.size > 1 -> {
                            Hint("Wähle das Zuhause, in dem geheizt werden soll.")
                            homes.forEach { home ->
                                Row(Modifier.fillMaxWidth().clickable {
                                    if (home.id != homeId) {
                                        client.selectHome(home)
                                        // der Raum gehört zum alten Zuhause: neu wählen
                                        SettingsStore.update { it.copy(tado = it.tado.copy(zoneId = -1, zoneName = "", enabled = false)) }
                                        Scheduler.rescheduleAll(context)
                                        homeId = home.id
                                    }
                                }, verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(selected = homeId == home.id, onClick = null)
                                    Text(home.name, Modifier.padding(start = 8.dp))
                                }
                            }
                        }
                        else -> Hint("In diesem Tado-Konto gibt es nur dieses eine Zuhause. Ist es das falsche, melde dich mit dem anderen Tado-Konto an (vorher im Browser bei Tado abmelden).")
                    }
                    Row {
                        TextButton(onClick = { homesRound++ }) { Text("Zuhause neu laden") }
                        TextButton(onClick = {
                            client.disconnect()
                            SettingsStore.update { it.copy(tado = it.tado.copy(zoneId = -1, zoneName = "", enabled = false)) }
                            Scheduler.rescheduleAll(context)
                            homes = emptyList()
                            zones = null
                            connected = false
                            login()
                        }) { Text("Anderes Konto") }
                    }
                }
                SectionCard("Raum zum Vorheizen") {
                    Hint("Dieser Raum wird vor jedem Wecker geheizt. Temperatur und Vorlauf stellst du in den Einstellungen ein.")
                    when (val list = zones) {
                        null -> CircularProgressIndicator()
                        else -> {
                            if (list.isEmpty()) Hint("Keine Räume mit Heizung gefunden.")
                            list.forEach { zone ->
                                Row(Modifier.fillMaxWidth().clickable {
                                    SettingsStore.update { it.copy(tado = it.tado.copy(zoneId = zone.id, zoneName = zone.name, enabled = true)) }
                                    Scheduler.rescheduleAll(context)
                                }, verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(selected = settings.tado.zoneId == zone.id, onClick = null)
                                    Text(zone.name, Modifier.padding(start = 8.dp))
                                }
                            }
                        }
                    }
                    TextButton(onClick = { zonesRound++ }) { Text("Räume neu laden") }
                }
                OutlinedButton(onClick = {
                    client.disconnect()
                    SettingsStore.update { it.copy(tado = it.tado.copy(enabled = false)) }
                    Scheduler.rescheduleAll(context)
                    connected = false
                    zones = null
                }) { Text("Tado trennen") }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}
