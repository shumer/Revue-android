package com.shumer.revue.android

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.shumer.revue.PullRequestRef
import com.shumer.revue.ReviewRequestMessage
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Where a tap on a notification leads: an account, and a pull request or, without one, the review queue. */
data class OpenTarget(val account: String, val ref: PullRequestRef?)

/** The notifications about pull requests that started waiting for a review, and the look that finds them. */
object Notifications {
    private const val CHANNEL = "review-requests"
    private const val JOB = 1
    private const val EXTRA_ACCOUNT = "revue.account"
    private const val EXTRA_REPOSITORY = "revue.repository"
    private const val EXTRA_NUMBER = "revue.number"

    /** Android 13 and later ask the person; before that notifications are allowed unless switched off in the system settings. */
    val needsPermission: Boolean get() = Build.VERSION.SDK_INT >= 33

    fun isAllowed(context: Context): Boolean {
        val granted = !needsPermission || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return granted && context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    }

    fun post(context: Context, messages: List<ReviewRequestMessage>) {
        if (messages.isEmpty() || !isAllowed(context)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Review requests", NotificationManager.IMPORTANCE_DEFAULT))
        for (message in messages) {
            val open = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(EXTRA_ACCOUNT, message.account)
                .putExtra(EXTRA_REPOSITORY, message.ref?.repository)
                .putExtra(EXTRA_NUMBER, message.ref?.number ?: 0)
            // One intent per notification: the request code tells them apart, or the extras of the last one would win.
            val tap = PendingIntent.getActivity(context, message.id.hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_review)
                .setContentTitle(message.title)
                .setContentText("${message.subtitle}: ${message.body}")
                .setStyle(Notification.BigTextStyle().bigText("${message.subtitle}\n${message.body}"))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .build()
            manager.notify(message.id.hashCode(), notification)
        }
    }

    /** What the intent of a tapped notification asks to open. Null for any other intent. */
    fun target(intent: Intent?): OpenTarget? {
        val account = intent?.getStringExtra(EXTRA_ACCOUNT) ?: return null
        val repository = intent.getStringExtra(EXTRA_REPOSITORY)
        val number = intent.getIntExtra(EXTRA_NUMBER, 0)
        return OpenTarget(account, if (repository != null && number > 0) PullRequestRef(repository, number) else null)
    }

    /**
     * Has the system run the look in the background about every 15 minutes, the shortest it allows, while
     * there is a network; or stops that. The system keeps the schedule across launches of the app.
     */
    fun schedule(context: Context, enabled: Boolean) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (!enabled) {
            scheduler.cancel(JOB)
            return
        }
        if (scheduler.getPendingJob(JOB) != null) return
        val job = JobInfo.Builder(JOB, ComponentName(context, ReviewRequestJob::class.java))
            .setPeriodic(15 * 60 * 1000L)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .build()
        scheduler.schedule(job)
    }
}

/** The look at the review queues that the system starts while the app is not on screen. */
class ReviewRequestJob : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = AppState.get(applicationContext)
        running = app.scope.launch {
            try {
                app.checkReviewRequests()
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        // The next period looks again; nothing is owed for this one.
        return false
    }
}
