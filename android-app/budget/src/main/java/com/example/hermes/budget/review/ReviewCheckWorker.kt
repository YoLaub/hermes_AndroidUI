package com.example.hermes.budget.review

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.hermes.budget.MainActivity
import com.example.hermes.budget.R
import com.example.hermes.budget.data.BudgetSettings
import com.example.hermes.budget.overview.BudgetApi
import com.example.hermes.budget.overview.Review
import java.util.concurrent.TimeUnit

/**
 * Every few hours, asks the relay for Mario's latest review and announces it once, unless it was already opened in
 * the app. The phone fetches; nothing is pushed to it, so the notice can come a few hours after the review.
 */
class ReviewCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val settings = BudgetSettings(applicationContext)
        val connection = settings.connection() ?: return Result.success()
        val token = connection.budgetToken ?: return Result.success()
        val latest = runCatching { BudgetApi(connection.relayUrl, token).reviews(limit = 1).firstOrNull() }
            .getOrElse { error ->
                Log.w(TAG, "event=review_check_failed reason=${error.javaClass.simpleName}")
                return Result.retry()
            }
        if (!ReviewNotice.shouldNotify(latest?.id, settings.seenReviewId(), settings.notifiedReviewId())) {
            return Result.success()
        }
        if (notify(applicationContext, latest!!)) settings.saveNotifiedReviewId(latest.id)
        return Result.success()
    }

    companion object {
        private const val TAG = "ReviewCheck"
        private const val WORK = "review-check"
        private const val CHANNEL = "reviews"
        private const val NOTIFICATION_ID = 10
        const val EXTRA_OPEN_REVIEW = "open_review"

        /** Keeps one periodic check (every 6 hours, with network); calling it again changes nothing. */
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<ReviewCheckWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** False when notifications are not allowed: the review is then announced at the next check. */
        private fun notify(context: Context, review: Review): Boolean {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context,
                    Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL,
                context.getString(R.string.review_channel), NotificationManager.IMPORTANCE_DEFAULT))
            val open = Intent(context, MainActivity::class.java)
                .putExtra(EXTRA_OPEN_REVIEW, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val tap = PendingIntent.getActivity(context, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_review_notification)
                .setContentTitle(context.getString(R.string.review_notification_title))
                .setContentText(review.headline)
                .setStyle(NotificationCompat.BigTextStyle().bigText(review.headline))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            return true
        }
    }
}
