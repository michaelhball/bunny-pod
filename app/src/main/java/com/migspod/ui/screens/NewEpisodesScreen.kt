package com.migspod.ui.screens

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.migspod.BunnypodApp as App
import com.migspod.R
import com.migspod.data.Episode
import com.migspod.data.Podcast
import com.migspod.data.PodcastRepository
import com.migspod.ui.components.LeftToRight
import com.migspod.ui.formatDay
import com.migspod.ui.formatDuration
import com.migspod.ui.cancelDownload
import com.migspod.ui.components.CancelDownloadButton
import com.migspod.ui.startDownload
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

internal enum class EpisodeAge(@StringRes val label: Int) {
    TODAY(R.string.age_today),
    THIS_WEEK(R.string.age_this_week),
    EARLIER(R.string.age_earlier),
}

/** "This Week" is the six days before today, so it isn't nearly empty on a Monday. */
internal fun episodeAge(
    publishedMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
): EpisodeAge {
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val published = Instant.ofEpochMilli(publishedMs).atZone(zone).toLocalDate()
    return when {
        !published.isBefore(today) -> EpisodeAge.TODAY
        published.isAfter(today.minusDays(7)) -> EpisodeAge.THIS_WEEK
        else -> EpisodeAge.EARLIER
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewEpisodesScreen(
    repository: PodcastRepository,
    onEpisodeClick: (String) -> Unit,
) {
    val episodesOrNull by remember { repository.getRecentEpisodes() }.collectAsStateWithLifecycle(null)
    val episodes = episodesOrNull.orEmpty()
    val sections = remember(episodes) { episodes.groupBy { episodeAge(it.publishedDate) } }
    var isRefreshing by remember { mutableStateOf(false) }
    val downloadingIds by repository.downloadingIds.collectAsStateWithLifecycle()
    val downloadProgress by repository.downloadProgress.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    // Cache podcast metadata for display — single batch query
    var podcastCache by remember { mutableStateOf<Map<String, Podcast>>(emptyMap()) }
    LaunchedEffect(episodes) {
        val feedUrls = episodes.map { it.podcastFeedUrl }.distinct()
        val missing = feedUrls.filter { it !in podcastCache }
        if (missing.isNotEmpty()) {
            val fetched = repository.getPodcasts(missing)
            podcastCache = podcastCache + fetched
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(title = { Text(stringResource(R.string.new_title)) })

        if (episodesOrNull == null) return@Column
        if (episodes.isEmpty() && !isRefreshing) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.new_empty_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.new_empty_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 48.dp),
                )
            }
        } else {
            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = {
                    scope.launch {
                        isRefreshing = true
                        repository.refreshAllPodcasts().onFailure {
                            App.instance.showFailureToast(R.string.failed_refresh, it)
                        }
                        isRefreshing = false
                    }
                },
                modifier = Modifier.fillMaxSize(),
            ) {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    sections.forEach { (age, sectionEpisodes) ->
                        // An Int key: episode keys are ids from the feed, which are Strings.
                        item(key = age.ordinal, contentType = "header") {
                            Text(
                                text = stringResource(age.label),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                            )
                        }
                        items(sectionEpisodes, key = { it.id }, contentType = { "episode" }) { episode ->
                            val podcast = podcastCache[episode.podcastFeedUrl]
                            NewEpisodeRow(
                                episode = episode,
                                podcastTitle = podcast?.title ?: "",
                                podcastArtworkUrl = podcast?.artworkUrl ?: "",
                                isDownloading = episode.id in downloadingIds,
                                downloadProgress = downloadProgress[episode.id],
                                onClick = { onEpisodeClick(episode.id) },
                                onDownload = { startDownload(episode.id) },
                                onCancelDownload = { cancelDownload(repository, episode.id) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NewEpisodeRow(
    episode: Episode,
    podcastTitle: String,
    podcastArtworkUrl: String,
    isDownloading: Boolean,
    downloadProgress: Float?,
    onClick: () -> Unit,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
) {

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = podcastArtworkUrl,
            contentDescription = null,
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(8.dp)),
            contentScale = ContentScale.Crop,
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = episode.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.alpha(if (episode.isCompleted) 0.5f else 1f),
            )
            Spacer(Modifier.height(2.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (episode.isCompleted) {
                    Text(
                        text = "${stringResource(R.string.episode_played)} · ",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = podcastTitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (episode.publishedDate > 0) {
                    Text(
                        text = " · ${formatDay(episode.publishedDate)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (episode.durationMs > 0) {
                    Text(
                        text = " · ${formatDuration(episode.durationMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (episode.playbackPositionMs > 0 && !episode.isCompleted) {
                Spacer(Modifier.height(4.dp))
                LeftToRight {
                    LinearProgressIndicator(
                        progress = {
                            if (episode.durationMs > 0) {
                                episode.playbackPositionMs.toFloat() / episode.durationMs.toFloat()
                            } else 0f
                        },
                        modifier = Modifier
                            .fillMaxWidth(0.4f)
                            .height(3.dp),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        if (episode.downloadPath != null) {
            Icon(
                Icons.Default.CheckCircle,
                contentDescription = stringResource(R.string.episode_downloaded),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
        } else if (isDownloading) {
            CancelDownloadButton(progress = downloadProgress, onCancel = onCancelDownload)
        } else {
            IconButton(onClick = onDownload) {
                Icon(
                    Icons.Default.Download,
                    contentDescription = stringResource(R.string.action_download),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
