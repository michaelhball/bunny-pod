package com.migspod.ui.screens

import android.content.Context
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.migspod.R
import com.migspod.data.Episode
import com.migspod.data.Podcast
import com.migspod.data.PodcastRepository
import com.migspod.player.PlaybackState
import com.migspod.ui.components.LeftToRight
import com.migspod.ui.deleteDownload
import com.migspod.ui.formatDayAndYear
import com.migspod.ui.formatDuration

private data class PodcastGroup(
    val podcast: Podcast,
    val episodes: List<Episode>,
    val newestDate: Long,
)

private enum class SortMode { GROUPED, BY_DATE }

private fun List<PodcastGroup>.rowIndexOf(episodeId: String?): Int {
    var row = 0
    for (group in this) {
        val i = group.episodes.indexOfFirst { it.id == episodeId }
        if (i >= 0) return row + 1 + i
        row += 1 + group.episodes.size
    }
    return -1
}

internal const val DOWNLOADS_PREFS = "downloads"
private const val KEY_GROUP_BY_PODCAST = "group_by_podcast"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadsScreen(
    repository: PodcastRepository,
    onEpisodeClick: (String) -> Unit,
) {
    val downloadedOrNull by remember { repository.getDownloadedEpisodes() }.collectAsStateWithLifecycle(null)
    val downloadedEpisodes = downloadedOrNull.orEmpty()
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences(DOWNLOADS_PREFS, Context.MODE_PRIVATE) }
    var sortMode by remember {
        mutableStateOf(if (prefs.getBoolean(KEY_GROUP_BY_PODCAST, false)) SortMode.GROUPED else SortMode.BY_DATE)
    }

    // Cache podcast metadata — single batch query
    var podcastCache by remember { mutableStateOf<Map<String, Podcast>>(emptyMap()) }
    LaunchedEffect(downloadedEpisodes) {
        val feedUrls = downloadedEpisodes.map { it.podcastFeedUrl }.distinct()
        val missing = feedUrls.filter { it !in podcastCache }
        if (missing.isNotEmpty()) {
            val fetched = repository.getPodcasts(missing)
            podcastCache = podcastCache + fetched
        }
    }

    // Group by podcast, sorted by newest episode date per group
    val groups = remember(downloadedEpisodes, podcastCache) {
        downloadedEpisodes
            .groupBy { it.podcastFeedUrl }
            .mapNotNull { (feedUrl, episodes) ->
                val podcast = podcastCache[feedUrl] ?: return@mapNotNull null
                PodcastGroup(
                    podcast = podcast,
                    episodes = episodes.sortedByDescending { it.publishedDate },
                    newestDate = episodes.maxOf { it.publishedDate },
                )
            }
            .sortedByDescending { it.newestDate }
    }

    val playingId by PlaybackState.currentEpisodeId.collectAsStateWithLifecycle()
    val listState = key(sortMode) { rememberLazyListState() }
    // Opening the screen (or switching view) lands on the episode that is loaded in
    // the player, one row down so the row above it gives context. Later changes of
    // episode leave the scroll position alone.
    val playingOnOpen = remember(sortMode) { PlaybackState.currentEpisodeId.value }
    val playingOnOpenRow = if (sortMode == SortMode.GROUPED) {
        groups.rowIndexOf(playingOnOpen)
    } else {
        downloadedEpisodes.indexOfFirst { it.id == playingOnOpen }
    }
    LaunchedEffect(sortMode, playingOnOpenRow >= 0) {
        if (playingOnOpenRow >= 0) listState.scrollToItem((playingOnOpenRow - 1).coerceAtLeast(0))
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.downloads_title)) },
            actions = {
                if (downloadedEpisodes.isNotEmpty()) {
                    TextButton(onClick = {
                        sortMode = if (sortMode == SortMode.GROUPED) SortMode.BY_DATE else SortMode.GROUPED
                        prefs.edit { putBoolean(KEY_GROUP_BY_PODCAST, sortMode == SortMode.GROUPED) }
                    }) {
                        Text(
                            stringResource(
                                if (sortMode == SortMode.GROUPED) R.string.downloads_sort_by_date
                                else R.string.downloads_sort_by_podcast
                            ),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        )

        if (downloadedOrNull == null) {
            // Still loading: render nothing rather than flashing the empty state.
        } else if (downloadedEpisodes.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.downloads_empty_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.downloads_empty_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 48.dp),
                )
            }
        } else if (sortMode == SortMode.GROUPED) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                groups.forEach { group ->
                    item(key = "header-${group.podcast.feedUrl}") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AsyncImage(
                                model = group.podcast.artworkUrl,
                                contentDescription = null,
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(8.dp)),
                                contentScale = ContentScale.Crop,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = group.podcast.title,
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = pluralStringResource(
                                        R.plurals.downloads_count,
                                        group.episodes.size,
                                        group.episodes.size,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    items(group.episodes, key = { it.id }, contentType = { "episode" }) { episode ->
                        DownloadedEpisodeRow(
                            episode = episode,
                            showPodcastInfo = false,
                            podcastTitle = "",
                            podcastArtworkUrl = "",
                            indented = true,
                            isPlaying = episode.id == playingId,
                            onClick = { onEpisodeClick(episode.id) },
                            onDeleteDownload = { deleteDownload(repository, episode.id) },
                        )
                    }
                }
            }
        } else {
            // Flat date-sorted view
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(downloadedEpisodes, key = { it.id }, contentType = { "episode" }) { episode ->
                    val podcast = podcastCache[episode.podcastFeedUrl]
                    DownloadedEpisodeRow(
                        episode = episode,
                        showPodcastInfo = true,
                        podcastTitle = podcast?.title ?: "",
                        podcastArtworkUrl = podcast?.artworkUrl ?: "",
                        indented = false,
                        isPlaying = episode.id == playingId,
                        onClick = { onEpisodeClick(episode.id) },
                        onDeleteDownload = { deleteDownload(repository, episode.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadedEpisodeRow(
    episode: Episode,
    showPodcastInfo: Boolean,
    podcastTitle: String,
    podcastArtworkUrl: String,
    indented: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onDeleteDownload: () -> Unit,
) {

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isPlaying) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent)
            .semantics { selected = isPlaying }
            .clickable(onClick = onClick)
            .padding(
                start = if (indented) 68.dp else 16.dp,
                end = 16.dp,
                top = 6.dp,
                bottom = 6.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showPodcastInfo) {
            AsyncImage(
                model = podcastArtworkUrl,
                contentDescription = null,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop,
            )
            Spacer(Modifier.width(12.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = episode.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (isPlaying) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.alpha(if (episode.isCompleted) 0.5f else 1f),
            )
            Spacer(Modifier.height(2.dp))
            Row {
                if (episode.isCompleted) {
                    Text(
                        text = "${stringResource(R.string.episode_played)} · ",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (showPodcastInfo && podcastTitle.isNotEmpty()) {
                    Text(
                        text = podcastTitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Text(
                        text = " · ",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (episode.publishedDate > 0) {
                    Text(
                        text = formatDayAndYear(episode.publishedDate),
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
                            .fillMaxWidth(0.5f)
                            .height(3.dp),
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        IconButton(onClick = onDeleteDownload) {
            Icon(
                Icons.Default.Delete,
                contentDescription = stringResource(R.string.action_delete_download),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
