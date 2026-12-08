package de.stufenwecker.app.ui

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.stufenwecker.app.data.HueConfig
import de.stufenwecker.app.data.HueLightRef
import de.stufenwecker.app.data.SettingsStore
import de.stufenwecker.app.hue.FoundBridge
import de.stufenwecker.app.hue.HueActions
import de.stufenwecker.app.hue.HueClient
import de.stufenwecker.app.hue.HueException
import de.stufenwecker.app.hue.HueLight
import de.stufenwecker.app.hue.HueRoom
import de.stufenwecker.app.schedule.Scheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HueSetupScreen(onBack: () -> Unit, onPaired: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var searching by remember { mutableStateOf(true) }
    var found by remember { mutableStateOf<List<FoundBridge>>(emptyList()) }
    var searchRound by remember { mutableStateOf(0) }
    var manualIp by remember { mutableStateOf("") }
    var pairingWith by remember { mutableStateOf<FoundBridge?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pairJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(searchRound) {
        searching = true
        found = HueActions.discover(context, 6000L)
        searching = false
    }

    fun pair(bridge: FoundBridge) {
        pairingWith = bridge
        error = null
        pairJob?.cancel()
        pairJob = scope.launch {
            try {
                var fingerprint = ""
                val probe = HueClient(bridge.ip, "", bridge.id, null) { fingerprint = it }
                val cfg = probe.config()
                val deviceName = "stufenwecker#" + Build.MODEL.take(19)
                val deadline = System.currentTimeMillis() + 30_000L
                var key: String? = null
                while (key == null) {
                    try {
                        key = probe.pair(deviceName)
                    } catch (e: HueException) {
                        if (!e.linkButton || System.currentTimeMillis() > deadline) throw e
                        delay(2000)
                    }
                }
                SettingsStore.update {
                    it.copy(hue = HueConfig(bridge.ip, cfg.bridgeId, cfg.name.ifBlank { bridge.name ?: "Hue Bridge" }, key,
                        fingerprint, if (it.hue.bridgeId.equals(cfg.bridgeId, true)) it.hue.lights else emptyList()))
                }
                Scheduler.rescheduleAll(context)
                pairingWith = null
                onPaired()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Kopplung fehlgeschlagen"
            }
        }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Hue Bridge") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
        )
    }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Hint("Handy und Bridge müssen im selben WLAN sein. Wähle deine Bridge aus und drücke danach den runden Knopf oben auf der Bridge.")
            }
            pairingWith?.let { bridge ->
                item {
                    SectionCard(bridge.name ?: bridge.ip) {
                        if (error == null) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                CircularProgressIndicator()
                                Text("Drücke jetzt den runden Knopf oben auf der Bridge …")
                            }
                            TextButton(onClick = { pairJob?.cancel(); pairingWith = null }) { Text("Abbrechen") }
                        } else {
                            Text(error!!, color = MaterialTheme.colorScheme.error)
                            Row {
                                Button(onClick = { pair(bridge) }) { Text("Erneut versuchen") }
                                TextButton(onClick = { pairingWith = null; error = null }) { Text("Abbrechen") }
                            }
                        }
                    }
                }
            }
            if (searching) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator()
                        Text("Suche Bridges …")
                    }
                }
            } else if (found.isEmpty()) {
                item { Hint("Keine Bridge gefunden. Gib die IP-Adresse unten ein – du findest sie in der Hue-App unter Einstellungen → Bridges → (i).") }
            }
            items(found, key = { it.ip }) { bridge ->
                Card(Modifier.fillMaxWidth().clickable { pair(bridge) }) {
                    Column(Modifier.padding(16.dp)) {
                        Text(bridge.name ?: "Hue Bridge", style = MaterialTheme.typography.titleMedium)
                        Hint(bridge.ip)
                    }
                }
            }
            item {
                TextButton(enabled = !searching, onClick = { searchRound++ }) { Text("Erneut suchen") }
            }
            item {
                SectionCard("IP-Adresse") {
                    OutlinedTextField(value = manualIp, onValueChange = { manualIp = it.trim() }, singleLine = true,
                        label = { Text("z. B. 192.168.178.20") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth())
                    Button(enabled = manualIp.isNotBlank(), onClick = { pair(FoundBridge(manualIp, null, null)) }) {
                        Text("Mit dieser IP verbinden")
                    }
                }
            }
        }
    }
}

private sealed interface LightsLoad {
    data object Loading : LightsLoad
    data class Failed(val message: String) : LightsLoad
    data class Loaded(val client: HueClient, val groups: List<Pair<String, List<HueLight>>>) : LightsLoad
}

private fun capability(light: HueLight) = when {
    light.hasColor -> "Farbe"
    light.hasColorTemp -> "Weißtöne"
    light.dimmable -> "Dimmbar"
    else -> "Nur an/aus"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HueLightsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var load by remember { mutableStateOf<LightsLoad>(LightsLoad.Loading) }
    var round by remember { mutableStateOf(0) }
    var selected by remember { mutableStateOf(SettingsStore.current.hue.lights.map { it.id }.toSet()) }

    LaunchedEffect(round) {
        load = LightsLoad.Loading
        load = try {
            val client = HueActions.connect(context, SettingsStore.current)
            val lights = client.lights()
            val rooms: List<HueRoom> = runCatching { client.rooms() }.getOrDefault(emptyList())
            val groups = rooms.map { room -> room.name to lights.filter { it.ownerId in room.deviceIds }.sortedBy { it.name } }
                .filter { it.second.isNotEmpty() }
            val inRooms = groups.flatMap { g -> g.second.map { it.id } }.toSet()
            val rest = lights.filter { it.id !in inRooms }.sortedBy { it.name }
            LightsLoad.Loaded(client, groups + if (rest.isNotEmpty()) listOf("Ohne Raum" to rest) else emptyList())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LightsLoad.Failed(e.message ?: "Unbekannter Fehler")
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Lampen fürs Aufwachen") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
            )
        },
        bottomBar = {
            val loaded = load as? LightsLoad.Loaded
            if (loaded != null) {
                Button(modifier = Modifier.fillMaxWidth().padding(16.dp), onClick = {
                    val all = loaded.groups.flatMap { it.second }
                    val refs = all.filter { it.id in selected }.map { HueLightRef(it.id, it.name) }
                    SettingsStore.update { it.copy(hue = it.hue.copy(lights = refs)) }
                    Scheduler.rescheduleAll(context)
                    onBack()
                }) {
                    Text(when (selected.size) { 0 -> "Ohne Lampen speichern"; 1 -> "1 Lampe speichern"; else -> "${selected.size} Lampen speichern" })
                }
            }
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Hint("Wähle die Lampen, die beim Aufwachen langsam heller werden sollen – meist die im Schlafzimmer. Mit „Blinken“ erkennst du, welche Lampe welche ist.") }
            when (val l = load) {
                LightsLoad.Loading -> item { CircularProgressIndicator() }
                is LightsLoad.Failed -> item {
                    Column {
                        Text(l.message, color = MaterialTheme.colorScheme.error)
                        Button(onClick = { round++ }) { Text("Erneut versuchen") }
                    }
                }
                is LightsLoad.Loaded -> l.groups.forEach { (room, lights) ->
                    item(key = "room-$room") { Text(room, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
                    items(lights, key = { it.id }) { light ->
                        Row(Modifier.fillMaxWidth().clickable {
                            selected = if (light.id in selected) selected - light.id else selected + light.id
                        }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = light.id in selected, onCheckedChange = {
                                selected = if (it) selected + light.id else selected - light.id
                            })
                            Column(Modifier.weight(1f)) {
                                Text(light.name)
                                Hint(capability(light))
                            }
                            TextButton(onClick = { scope.launch { runCatching { l.client.identify(light.id) } } }) { Text("Blinken") }
                        }
                    }
                }
            }
        }
    }
}
