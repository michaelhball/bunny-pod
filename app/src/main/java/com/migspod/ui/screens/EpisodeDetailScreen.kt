package com.migspod.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RemoveDone
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.migspod.BunnypodApp
import com.migspod.R
import com.migspod.data.Podcast
import com.migspod.data.PodcastRepository
import com.migspod.player.PlayerController
import com.migspod.ui.components.DownloadProgressRing
import com.migspod.ui.components.LeftToRight
import com.migspod.ui.components.LinkifiedText
import com.migspod.ui.cancelDownload
import com.migspod.ui.deleteDownload
import com.migspod.ui.formatFullDate
import com.migspod.ui.startDownload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpisodeDetailSheet(
    episodeId: String,
    repository: PodcastRepository,
    sheetState: SheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    showDeleteAction: Boolean = true,
    onDismiss: () -> Unit,
    onNowPlaying: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        EpisodeDetailContent(
            episodeId = episodeId,
            repository = repository,
            showDeleteAction = showDeleteAction,
            onNowPlaying = onNowPlaying,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EpisodeDetailContent(
    episodeId: String,
    repository: PodcastRepository,
    showDeleteAction: Boolean = true,
    onNowPlaying: () -> Unit,
) {
    val episodeFlow = remember(episodeId) { repository.getEpisodeFlow(episodeId) }
    val episode by episodeFlow.collectAsStateWithLifecycle(null)
    var podcast by remember { mutableStateOf<Podcast?>(null) }
    val downloadingIds by repository.downloadingIds.collectAsStateWithLifecycle()
    val isDownloading = episodeId in downloadingIds
    val downloadProgress by repository.downloadProgress.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    LaunchedEffect(episode?.podcastFeedUrl) {
        val feedUrl = episode?.podcastFeedUrl ?: return@LaunchedEffect
        podcast = withContext(Dispatchers.IO) { repository.getPodcast(feedUrl) }
    }

    val ep = episode
    if (ep != null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 32.dp),
        ) {
            // Artwork + title
            Row(verticalAlignment = Alignment.Top) {
                AsyncImage(
                    model = podcast?.artworkUrl ?: "",
                    contentDescription = null,
                    modifier = Modifier
                        .size(80.dp)
                        .clip(RoundedCornerShape(12.dp)),
                    contentScale = ContentScale.Crop,
                )
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = ep.title,
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = podcast?.title ?: "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            // Date + duration
            Row {
                if (ep.publishedDate > 0) {
                    Text(
                        text = formatFullDate(ep.publishedDate),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (ep.durationMs > 0) {
                    Text(
                        text = " · ${formatDurationLong(ep.durationMs)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Progress bar
            if (ep.playbackPositionMs > 0 && !ep.isCompleted && ep.durationMs > 0) {
                Spacer(Modifier.height(8.dp))
                LeftToRight {
                    LinearProgressIndicator(
                        progress = { ep.playbackPositionMs.toFloat() / ep.durationMs.toFloat() },
                        modifier = Modifier.fillMaxWidth().height(4.dp),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                // Inserted ads can make the audio longer than the length the feed states.
                if (ep.playbackPositionMs < ep.durationMs) {
                    Text(
                        text = stringResource(
                            R.string.episode_time_remaining,
                            formatTime(ep.durationMs - ep.playbackPositionMs),
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // Play button
            Button(
                onClick = {
                    scope.launch {
                        PlayerController.playEpisode(ep)
                        onNowPlaying()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(if (ep.playbackPositionMs > 0 && !ep.isCompleted) R.string.action_resume else R.string.action_play))
            }

            Spacer(Modifier.height(8.dp))

            // Download button
            if (ep.downloadPath != null) {
                if (showDeleteAction) {
                    OutlinedButton(
                        onClick = { deleteDownload(repository, ep.id) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.action_delete_download))
                    }
                }
            } else if (isDownloading) {
                OutlinedButton(
                    onClick = { cancelDownload(repository, ep.id) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    DownloadProgressRing(downloadProgress[ep.id], Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_cancel_download))
                }
            } else if (ep.audioUrl.isNotEmpty()) {
                OutlinedButton(
                    onClick = { startDownload(ep.id) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.action_download))
                }
            }

            val showsDownloadButton =
                if (ep.downloadPath != null) showDeleteAction else isDownloading || ep.audioUrl.isNotEmpty()
            if (showsDownloadButton) Spacer(Modifier.height(8.dp))

            OutlinedButton(
                onClick = {
                    BunnypodApp.instance.appScope.launch { repository.markCompleted(ep.id, !ep.isCompleted) }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    if (ep.isCompleted) Icons.Default.RemoveDone else Icons.Default.Done,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(stringResource(if (ep.isCompleted) R.string.action_mark_unplayed else R.string.action_mark_played))
            }

            // Description
            if (ep.description.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                LinkifiedText(
                    text = ep.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    } else {
        // The sheet stays at the height it measures when it opens if system animations
        // are off, so it needs its full height before the episode has loaded.
        Spacer(Modifier.fillMaxSize())
    }
}

@Composable
@ReadOnlyComposable
private fun formatDurationLong(ms: Long): String {
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    return if (hours > 0) {
        stringResource(R.string.duration_long_hours_minutes, hours, minutes)
    } else {
        stringResource(R.string.duration_long_minutes, minutes)
    }
}
