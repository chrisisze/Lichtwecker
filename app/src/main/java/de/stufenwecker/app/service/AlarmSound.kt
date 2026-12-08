package de.stufenwecker.app.service

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.Log
import de.stufenwecker.app.data.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Der Weckton: gewählter Ton, sonst Standard-Weckton, sonst Klingelton, zuletzt ein Piepton. Wird über crescendoSec
 * langsam lauter. Steht der Wecker-Lautstärkeregler auf 0, wird er für die Dauer auf 60 % gestellt.
 */
class AlarmSound(private val context: Context, private val settings: AppSettings) {
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()
    private var player: MediaPlayer? = null
    private var tone: ToneGenerator? = null
    private var vibrator: Vibrator? = null
    private var job: Job? = null
    private var restoreVolume: Int? = null

    fun start(scope: CoroutineScope) {
        val audio = context.getSystemService(AudioManager::class.java)
        runCatching {
            if (audio != null && audio.getStreamVolume(AudioManager.STREAM_ALARM) == 0) {
                val target = (audio.getStreamMaxVolume(AudioManager.STREAM_ALARM) * 0.6f).roundToInt().coerceAtLeast(1)
                audio.setStreamVolume(AudioManager.STREAM_ALARM, target, 0)
                restoreVolume = 0
            }
        }
        val candidates = buildList {
            settings.ringtoneUri.takeIf { it.isNotBlank() }?.let { add(Uri.parse(it)) }
            runCatching { RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM) }.getOrNull()?.let { add(it) }
            add(Settings.System.DEFAULT_ALARM_ALERT_URI)
            runCatching { RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE) }.getOrNull()?.let { add(it) }
        }
        for (uri in candidates) {
            val mp = MediaPlayer()
            try {
                mp.setAudioAttributes(attributes)
                mp.setDataSource(context, uri)
                mp.isLooping = true
                volume(mp, 0f)
                mp.prepare()
                mp.start()
                player = mp
                break
            } catch (e: Exception) {
                Log.w("AlarmSound", "Weckton $uri nicht abspielbar", e)
                mp.release()
            }
        }
        player?.setOnErrorListener { mp, _, _ ->
            Log.w("AlarmSound", "Weckton abgebrochen, wechsle auf Piepton")
            mp.release()
            player = null
            job?.cancel()
            job = scope.launch { beep() }
            true
        }
        job = scope.launch { player?.let { crescendo(it) } ?: beep() }
        if (settings.vibrate) vibrate()
    }

    private fun volume(mp: MediaPlayer, level: Float) {
        val v = 10.0.pow((level.coerceIn(0f, 1f) * 40.0 - 40.0) / 20.0).toFloat()
        mp.setVolume(v, v)
    }

    private suspend fun crescendo(mp: MediaPlayer) {
        val total = settings.crescendoSec * 1000L
        if (total <= 0) { volume(mp, 1f); return }
        val start = System.currentTimeMillis()
        while (true) {
            val f = ((System.currentTimeMillis() - start).toFloat() / total).coerceIn(0f, 1f)
            runCatching { volume(mp, f) }
            if (f >= 1f) break
            delay(250)
        }
    }

    private suspend fun beep() {
        val gen = try {
            ToneGenerator(AudioManager.STREAM_ALARM, 100)
        } catch (e: Exception) {
            Log.w("AlarmSound", "Auch kein Piepton möglich", e)
            return
        }
        tone = gen
        while (true) {
            gen.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 600)
            delay(1500)
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrate() {
        val v = if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            context.getSystemService(Vibrator::class.java)
        }
        if (v == null || !v.hasVibrator()) return
        vibrator = v
        val effect = VibrationEffect.createWaveform(longArrayOf(0, 700, 900), 0)
        if (Build.VERSION.SDK_INT >= 33) v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        else v.vibrate(effect, attributes)
    }

    fun stop() {
        job?.cancel()
        job = null
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        tone?.release()
        tone = null
        vibrator?.cancel()
        vibrator = null
        restoreVolume?.let { vol ->
            runCatching { context.getSystemService(AudioManager::class.java)?.setStreamVolume(AudioManager.STREAM_ALARM, vol, 0) }
        }
        restoreVolume = null
    }
}
