package dev.mobilix.launcher

import android.app.Service
import android.content.Intent
import android.os.IBinder

/** Живёт в процессе игры и замечает, что игрок смахнул приложение из недавних. */
class CloseWatcher : Service() {
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY

    override fun onTaskRemoved(rootIntent: Intent?) {
        try {
            val root = getExternalFilesDir(null) ?: filesDir
            WorldBackup.closedMarker(root).writeText("1")
            WorldBackup.endedMarker(root).writeText("1")
        } catch (_: Exception) {}
        stopSelf()
    }
}
