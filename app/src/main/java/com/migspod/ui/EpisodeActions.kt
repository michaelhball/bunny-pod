package com.migspod.ui

import android.net.ConnectivityManager
import com.migspod.BunnypodApp
import com.migspod.R
import com.migspod.data.DownloadWorker
import com.migspod.data.PodcastRepository
import com.migspod.data.UserFacingException
import com.migspod.player.PlayerController
import kotlinx.coroutines.launch

/** Downloads run as background work, so they continue after the app leaves the screen. */
fun startDownload(episodeId: String) {
    val app = BunnypodApp.instance
    // A queued download waits for a connection, so with none the failure is reported here.
    if (app.getSystemService(ConnectivityManager::class.java).activeNetwork == null) {
        app.showFailureToast(R.string.failed_download, UserFacingException(R.string.error_no_connection))
        return
    }
    DownloadWorker.enqueue(app, episodeId)
}

/** Stops the episode's download and deletes the bytes received so far. */
fun cancelDownload(repository: PodcastRepository, episodeId: String) {
    val app = BunnypodApp.instance
    DownloadWorker.cancel(app, episodeId)
    app.appScope.launch { repository.discardPartialDownload(episodeId) }
}

fun deleteDownload(repository: PodcastRepository, episodeId: String) {
    // Stop first: the file is about to be removed out from under the player.
    PlayerController.stopIfCurrent(episodeId)
    BunnypodApp.instance.appScope.launch { repository.deleteDownload(episodeId) }
}
