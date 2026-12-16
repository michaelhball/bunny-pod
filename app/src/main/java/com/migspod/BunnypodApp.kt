package com.migspod

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.migspod.data.AppDatabase
import com.migspod.data.DownloadWorker
import com.migspod.data.FeedRefreshWorker
import com.migspod.data.PodcastRepository
import com.migspod.data.toUserMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit

class BunnypodApp : Application(), ImageLoaderFactory {

    lateinit var database: AppDatabase
        private set

    // One instance so in-flight download state is shared by every screen.
    val repository: PodcastRepository by lazy {
        PodcastRepository(database.podcastDao(), database.episodeDao(), File(filesDir, "downloads"))
    }

    // Long-running work (downloads, refreshes) tied to app lifetime, not the UI composition.
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        instance = this
        database = AppDatabase.create(this)
        createNotificationChannel()
        scheduleFeedRefresh()
        appScope.launch {
            var reconciled = false
            DownloadWorker.queuedEpisodeIds(this@BunnypodApp).collect { episodeIds ->
                repository.setQueuedDownloads(episodeIds)
                // After the first set is known, so partial files of queued downloads are kept.
                if (!reconciled) {
                    reconciled = true
                    repository.reconcileDownloads()
                }
            }
        }
    }

    fun showToast(message: String) {
        mainHandler.post { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
    }

    /** Shows [messageRes] with the reason for [cause] in its placeholder. */
    fun showFailureToast(@StringRes messageRes: Int, cause: Throwable) {
        showToast(getString(messageRes, cause.toUserMessage(this)))
    }

    // The system shows the channel name in the phone's settings; keep it in the phone's language.
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        createNotificationChannel()
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.3)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(50L * 1024 * 1024) // 50 MB
                    .build()
            }
            .crossfade(false)
            .build()
    }

    private fun scheduleFeedRefresh() {
        val request = PeriodicWorkRequestBuilder<FeedRefreshWorker>(1, TimeUnit.HOURS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()
        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
            "feed_refresh",
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            PLAYBACK_CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.notification_channel_description)
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }

    companion object {
        const val PLAYBACK_CHANNEL_ID = "migspod_playback"
        lateinit var instance: BunnypodApp
            private set
    }
}
