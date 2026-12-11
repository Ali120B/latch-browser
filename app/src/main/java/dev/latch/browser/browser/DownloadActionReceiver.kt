package dev.latch.browser.browser

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri

/** Notification actions for downloads: Cancel, Cancel all, Retry. */
class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(EXTRA_ID, -1L)
        val notifId = intent.getIntExtra(EXTRA_NOTIF, -1)
        when (intent.action) {
            ACTION_CANCEL -> if (id >= 0) Downloads.cancel(context, id)
            ACTION_CANCEL_ALL -> Downloads.cancelAll(context)
            ACTION_RETRY -> if (id >= 0) Downloads.retry(context, id, intent.getStringExtra(EXTRA_SOURCE))
            ACTION_PAUSE -> if (id >= 0) Downloads.pause(context, id)
            ACTION_RESUME -> if (id >= 0) Downloads.resume(context, id)
            ACTION_PAUSE_ALL -> Downloads.pauseAll(context)
            ACTION_RESUME_ALL -> Downloads.resumeAll(context)
            ACTION_CLEAR_FINISHED -> Notifier.clearFinished(context)
            ACTION_DISMISS_FINISHED -> if (notifId >= 0) Notifier.dismissFinished(context, notifId)
        }
    }

    companion object {
        const val ACTION_CANCEL = "dev.latch.browser.DOWNLOAD_CANCEL"
        const val ACTION_RETRY = "dev.latch.browser.DOWNLOAD_RETRY"
        const val ACTION_CANCEL_ALL = "dev.latch.browser.DOWNLOAD_CANCEL_ALL"
        const val ACTION_PAUSE = "dev.latch.browser.DOWNLOAD_PAUSE"
        const val ACTION_RESUME = "dev.latch.browser.DOWNLOAD_RESUME"
        const val ACTION_PAUSE_ALL = "dev.latch.browser.DOWNLOAD_PAUSE_ALL"
        const val ACTION_RESUME_ALL = "dev.latch.browser.DOWNLOAD_RESUME_ALL"
        const val ACTION_CLEAR_FINISHED = "dev.latch.browser.DOWNLOAD_CLEAR_FINISHED"
        const val ACTION_DISMISS_FINISHED = "dev.latch.browser.DOWNLOAD_DISMISS_FINISHED"
        private const val EXTRA_ID = "id"
        private const val EXTRA_NOTIF = "notif"
        private const val EXTRA_SOURCE = "source"
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT

        fun cancelPending(ctx: Context, id: Long): PendingIntent = pending(ctx, ACTION_CANCEL, id, null)

        fun retryPending(ctx: Context, id: Long, source: String?): PendingIntent = pending(ctx, ACTION_RETRY, id, source)

        fun pausePending(ctx: Context, id: Long): PendingIntent = pending(ctx, ACTION_PAUSE, id, null)

        fun resumePending(ctx: Context, id: Long): PendingIntent = pending(ctx, ACTION_RESUME, id, null)

        fun cancelAllPending(ctx: Context): PendingIntent = allPending(ctx, ACTION_CANCEL_ALL, 1)

        fun pauseAllPending(ctx: Context): PendingIntent = allPending(ctx, ACTION_PAUSE_ALL, 2)

        fun resumeAllPending(ctx: Context): PendingIntent = allPending(ctx, ACTION_RESUME_ALL, 3)

        fun clearFinishedPending(ctx: Context): PendingIntent = allPending(ctx, ACTION_CLEAR_FINISHED, 4)

        /** Swiping one finished download away removes just that one, and refreshes the group summary. */
        fun dismissFinishedPending(ctx: Context, notifId: Int): PendingIntent {
            val i = Intent(ctx, DownloadActionReceiver::class.java).setAction(ACTION_DISMISS_FINISHED)
                .putExtra(EXTRA_NOTIF, notifId)
                .setData(Uri.parse("ark://download/$ACTION_DISMISS_FINISHED/$notifId"))
            return PendingIntent.getBroadcast(ctx, notifId, i, FLAGS)
        }

        private fun allPending(ctx: Context, action: String, code: Int): PendingIntent =
            PendingIntent.getBroadcast(ctx, code, Intent(ctx, DownloadActionReceiver::class.java).setAction(action), FLAGS)

        private fun pending(ctx: Context, action: String, id: Long, source: String?): PendingIntent {
            val i = Intent(ctx, DownloadActionReceiver::class.java).setAction(action)
                .putExtra(EXTRA_ID, id)
                // Data makes each download's PendingIntent distinct, so FLAG_UPDATE_CURRENT cannot overwrite another.
                .setData(Uri.parse("ark://download/$action/$id"))
            if (source != null) i.putExtra(EXTRA_SOURCE, source)
            return PendingIntent.getBroadcast(ctx, 0, i, FLAGS)
        }
    }
}
