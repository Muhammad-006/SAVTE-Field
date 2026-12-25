package pk.savte.field.platform

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import pk.savte.field.MainActivity
import pk.savte.field.R
import pk.savte.field.domain.logic.percent
import pk.savte.field.domain.model.FeedItem

/** Local notifications only. Nothing here depends on a push service. */
class Notifier(private val context: Context) {
    private val manager = NotificationManagerCompat.from(context)

    init {
        val system = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        system.createNotificationChannel(NotificationChannel(SIGHTINGS, "New sightings", NotificationManager.IMPORTANCE_HIGH).apply { description = "A camera may have seen a target" })
        system.createNotificationChannel(NotificationChannel(LIVE, "Live connection", NotificationManager.IMPORTANCE_LOW).apply { description = "Shown while the app listens in the background" })
    }

    fun allowed() = manager.areNotificationsEnabled()

    @SuppressLint("MissingPermission")
    fun sighting(item: FeedItem) {
        if (!allowed()) return
        val s = item.sighting
        val text = buildString {
            if (s.automatic) append("Confirmed automatically, ")
            append(percent(s.confidence)).append(" match")
            if (s.plateGuess.isNotBlank()) append(", plate read as ").append(s.plateGuess)
        }
        manager.notify(
            s.id.hashCode(),
            NotificationCompat.Builder(context, SIGHTINGS).setSmallIcon(R.drawable.ic_notification).setColor(AMBER)
                .setContentTitle("${item.target?.label ?: "Target"} at ${item.cameraName}").setContentText(text)
                .setCategory(NotificationCompat.CATEGORY_EVENT).setPriority(NotificationCompat.PRIORITY_HIGH)
                // Details stay off a locked screen.
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(NotificationCompat.Builder(context, SIGHTINGS).setSmallIcon(R.drawable.ic_notification).setContentTitle("New sighting").build())
                .setWhen(s.seenAt).setShowWhen(true).setAutoCancel(true).setGroup(SIGHTINGS).setContentIntent(open(s.id)).build(),
        )
    }

    fun clear(sightingId: String) = manager.cancel(sightingId.hashCode())
    fun clearAll() = manager.cancelAll()

    fun live(): Notification = NotificationCompat.Builder(context, LIVE).setSmallIcon(R.drawable.ic_notification).setColor(AMBER)
        .setContentTitle("Listening for sightings").setContentText("Connected to your gateway").setOngoing(true).setShowWhen(false).setContentIntent(open(null)).build()

    private fun open(sightingId: String?): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(MainActivity.SIGHTING, sightingId)
        return PendingIntent.getActivity(context, sightingId?.hashCode() ?: 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    companion object {
        const val SIGHTINGS = "sightings"
        const val LIVE = "live"
        const val LIVE_ID = 1
        private const val AMBER = 0xFFFFB238.toInt()
    }
}
