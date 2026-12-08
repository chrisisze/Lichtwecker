package de.stufenwecker.app

import android.app.Application
import de.stufenwecker.app.data.AlarmStore
import de.stufenwecker.app.data.SettingsStore
import de.stufenwecker.app.service.Notifications
import de.stufenwecker.app.service.SessionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class StufenweckerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // geräteverschlüsselter Speicher: Wecker klingeln auch nach einem Neustart vor dem Entsperren
        val prefs = createDeviceProtectedStorageContext().getSharedPreferences("stufenwecker", MODE_PRIVATE)
        AlarmStore.init(prefs)
        SettingsStore.init(prefs)
        SessionState.init(prefs)
        Notifications.createChannels(this)
    }

    companion object {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }
}
