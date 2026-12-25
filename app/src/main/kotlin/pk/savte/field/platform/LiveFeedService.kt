package pk.savte.field.platform

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import pk.savte.field.FieldApp

/** Keeps the app running while the screen is off, because no push service exists on a closed network to wake it. */
class LiveFeedService : LifecycleService() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val app = application as FieldApp
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, Notifier.LIVE_ID, app.notifier.live(), type)
        lifecycleScope.launch {
            // Stops itself on sign-out or when the officer turns background listening off.
            combine(app.container.session.session, app.container.settings.settings) { session, settings -> session != null && settings.background }.first { !it }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    companion object {
        fun start(context: Context) {
            // Android may refuse if the app has just gone to the background. The next opening tries again.
            runCatching { ContextCompat.startForegroundService(context, Intent(context, LiveFeedService::class.java)) }
        }
    }
}
