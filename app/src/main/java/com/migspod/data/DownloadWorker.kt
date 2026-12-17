package com.migspod.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.migspod.BunnypodApp
import com.migspod.R
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.util.concurrent.TimeUnit

/**
 * Downloads one episode as background work. Android freezes an app shortly after it
 * leaves the screen and closes its connections, unless the app has work like this
 * running. The system may also stop the work (after about 10 minutes, or when the
 * network drops) and run it again later; each run continues the partial file.
 */
class DownloadWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val episodeId = episodeIdOf(tags) ?: return Result.failure()
        val app = BunnypodApp.instance
        val repository = app.repository
        if (repository.getEpisode(episodeId) == null) { // unsubscribed while the download waited
            repository.discardPartialDownload(episodeId)
            return Result.success()
        }

        val bytesBefore = repository.partialDownloadBytes(episodeId)
        val failure = repository.downloadEpisode(episodeId).exceptionOrNull()
        if (failure == null) {
            // Success without a stored file means an earlier run still holds the episode.
            val stored = repository.getEpisode(episodeId)?.let { it.downloadPath != null } ?: true
            return if (stored) Result.success() else Result.retry()
        }
        val progressed = repository.partialDownloadBytes(episodeId) > bytesBefore
        return if (shouldRetryDownload(failure, runAttemptCount, progressed)) {
            Result.retry()
        } else {
            repository.discardPartialDownload(episodeId)
            app.showFailureToast(R.string.failed_download, failure)
            Result.failure()
        }
    }

    companion object {
        private const val TAG = "download"
        private const val EPISODE_TAG_PREFIX = "download-episode:"

        /** Queues the download; a second request for an episode already queued changes nothing. */
        fun enqueue(context: Context, episodeId: String) {
            val request = OneTimeWorkRequestBuilder<DownloadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                .addTag(TAG)
                .addTag(EPISODE_TAG_PREFIX + episodeId)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(workName(episodeId), ExistingWorkPolicy.KEEP, request)
        }

        /** Stops the episode's download, whether the download is waiting or running. */
        fun cancel(context: Context, episodeId: String) {
            WorkManager.getInstance(context).cancelUniqueWork(workName(episodeId))
        }

        private fun workName(episodeId: String) = "$TAG:${sha256Hex(episodeId)}"

        /** Episodes whose download is waiting, running, or due to be retried. */
        fun queuedEpisodeIds(context: Context): Flow<Set<String>> =
            WorkManager.getInstance(context).getWorkInfosByTagFlow(TAG).map { infos ->
                infos.filterNot { it.state.isFinished }.mapNotNull { episodeIdOf(it.tags) }.toSet()
            }

        // The work carries its episode id as a tag, the one field readable both here and from outside.
        private fun episodeIdOf(tags: Set<String>): String? =
            tags.firstOrNull { it.startsWith(EPISODE_TAG_PREFIX) }?.removePrefix(EPISODE_TAG_PREFIX)
    }
}

private const val MAX_ATTEMPTS_WITHOUT_PROGRESS = 6

/**
 * A download is retried after a connection failure. Once [attemptsSoFar] reaches the
 * limit, only a run that added bytes earns another try, so a long download on a slow
 * connection finishes over many runs while a dead link fails after a few minutes.
 */
internal fun shouldRetryDownload(failure: Throwable, attemptsSoFar: Int, progressed: Boolean): Boolean =
    failure.isTransient() && (progressed || attemptsSoFar < MAX_ATTEMPTS_WITHOUT_PROGRESS - 1)
