package de.stufenwecker.app.ui

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.stufenwecker.app.TimeFormat
import de.stufenwecker.app.data.SettingsStore
import de.stufenwecker.app.service.Phase
import de.stufenwecker.app.service.SessionState
import de.stufenwecker.app.service.WakeService
import kotlinx.coroutines.delay

/** Vollbild über dem Sperrbildschirm: Sonnenaufgang oder Klingeln, mit Schlummern und Ausschalten. */
class AlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { AlarmScreen(onClose = ::finish) }
    }
}

@Composable
private fun AlarmScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val session by SessionState.active.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    // Läuft kein Ablauf mehr (ausgeschaltet oder geschlummert), schließt sich der Bildschirm nach kurzer Zeit
    LaunchedEffect(session == null) { if (session == null) { delay(1500); onClose() } }

    val phase = session?.phase ?: Phase.NONE
    val colors = if (phase == Phase.RING) listOf(Color(0xFF3B1E54), Color(0xFFE8613C), Color(0xFFFFC46B))
    else listOf(Color(0xFF0F1230), Color(0xFF2B2659), Color(0xFF8C4A5E))
    val title = when (phase) { Phase.NONE -> "Stufenwecker"; Phase.SUNRISE -> "🌅 Sonnenaufgang"; Phase.RING -> "⏰ Aufwachen!" }
    val subtitle = session?.let { s ->
        when {
            s.isTest -> "Probelauf"
            phase == Phase.RING -> "Wecker " + TimeFormat.clock(s.wake)
            else -> "Handy klingelt um " + TimeFormat.clock(s.wake)
        }
    } ?: ""

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(colors)).systemBarsPadding().padding(24.dp)) {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = Color.White, fontSize = 28.sp)
            Spacer(Modifier.height(8.dp))
            Text(TimeFormat.clock(now), color = Color.White, fontSize = 84.sp, fontWeight = FontWeight.Light)
            Text(subtitle, color = Color.White.copy(alpha = 0.85f), fontSize = 18.sp)
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (phase == Phase.RING) {
                OutlinedButton(onClick = { WakeService.command(context, WakeService.ACTION_SNOOZE) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Schlummern · ${SettingsStore.current.snoozeMin} Min.", color = Color.White, fontSize = 18.sp)
                }
            }
            Button(
                onClick = { WakeService.dismiss(context); onClose() },
                modifier = Modifier.fillMaxWidth().height(64.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF3B1E54)),
            ) { Text("Ausschalten", fontSize = 20.sp) }
        }
    }
}
