package com.cleo.cleos

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat

/**
 * Keeps the process alive the way Operit's AIForegroundService does: it does no work of its own.
 * It shows one ongoing notification, and that notification is what lifts the process's priority,
 * which is the one thing the phone's own rules respect. Without it these phones freeze the app
 * within seconds of the person leaving it (ColorOS among them), and then an incoming call rings
 * late, a letter is not written, and a reply stops mid-sentence.
 *
 * It comes up when the app starts (CleosApp) and again when the phone boots (FocusReceiver), and
 * comes back on its own after the system lets it go (START_STICKY). What it costs is one quiet
 * line at the bottom of the shade, on its own channel at the lowest importance: no sound, no
 * badge, never in the way.
 *
 * The service type is "specialUse" rather than "dataSync": since Android 15 a dataSync service
 * is stopped after a few hours, and a keep-alive is meant to be there all day.
 */
class KeepAliveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Up before anything else: a service started this way that doesn't say so in time is an error.
        try {
            val notification = (application as CleosApp).container.notifier.keepAlive()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(ID, notification)
            }
        } catch (_: Exception) {
            // Not allowed now: nothing is lost, the next launch or boot asks again.
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    /**
     * Swiped out of Recents. The service is not what the person meant to end (the app has no
     * task of its own that ends); asked for again where the phone still lets that through, and
     * otherwise left to START_STICKY and the next launch.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        start(this)
    }

    companion object {
        private const val ID = 9

        /**
         * Called while the app is in front (its own start, the phone booting), never from an
         * Activity leaving: that is the one moment the phone will not let a foreground service
         * start, and a start that is refused is an error on some ROMs.
         */
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, KeepAliveService::class.java))
            } catch (_: Exception) {
            }
        }
    }
}
