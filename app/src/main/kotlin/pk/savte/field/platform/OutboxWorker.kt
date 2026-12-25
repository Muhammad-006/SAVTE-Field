package pk.savte.field.platform

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import pk.savte.field.FieldApp
import java.util.concurrent.TimeUnit

/**
 * Sends waiting verdicts if the app is closed before it could.
 *
 * It asks for no network constraint on purpose. Android counts a network as "connected" only once it
 * has reached the internet, and an air-gapped one never will, so a constrained job would wait forever.
 */
class OutboxWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = if ((applicationContext as FieldApp).container.flushOutbox()) Result.success() else Result.retry()

    companion object {
        fun schedule(context: Context) {
            val request = OneTimeWorkRequestBuilder<OutboxWorker>()
                .setInitialDelay(15, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("outbox", ExistingWorkPolicy.REPLACE, request)
        }
    }
}
