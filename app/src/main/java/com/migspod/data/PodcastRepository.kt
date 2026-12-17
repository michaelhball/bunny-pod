package com.migspod.data

import android.content.Context
import androidx.annotation.StringRes
import com.migspod.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParserException
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

class PodcastRepository(
    private val podcastDao: PodcastDao,
    private val episodeDao: EpisodeDao,
    private val downloadsDir: File,
    private val maxFeedBytes: Long = 50L * 1024 * 1024,
    private val maxDownloadBytes: Long = 2L * 1024 * 1024 * 1024,
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .connectionPool(ConnectionPool(5, 30, TimeUnit.SECONDS))
        .build()

    // Feeds and search are small; a server that trickles bytes must not hold a refresh
    // open. Downloads keep the plain client, since an episode can take many minutes.
    private val feedClient = client.newBuilder().callTimeout(2, TimeUnit.MINUTES).build()

    private val refreshSlots = Semaphore(MAX_PARALLEL_REFRESHES)

    // --- Podcasts ---

    fun getAllPodcasts(): Flow<List<Podcast>> = podcastDao.getAllPodcasts()

    suspend fun subscribeToPodcast(feedUrl: String): Result<Podcast> = withContext(Dispatchers.IO) {
        try {
            // Already subscribed under the other scheme: the same show, not a second one.
            otherScheme(feedUrl)?.let { podcastDao.getPodcast(it) }?.let { return@withContext Result.success(it) }
            val fetched = fetchFeed(feedUrl) ?: throw UserFacingException(R.string.error_feed_empty)
            val feed = fetched.feed
            val podcast = Podcast(
                feedUrl = feedUrl,
                title = feed.title.ifBlank { feedUrl },
                author = feed.author,
                description = feed.description,
                artworkUrl = feed.artworkUrl,
                lastRefreshed = System.currentTimeMillis(),
            )
            podcastDao.upsertPodcast(podcast)
            episodeDao.saveFeedEpisodes(feedUrl, feed.toEpisodes(feedUrl))
            // Validators go in last: saved before the episodes, a subscribe that died
            // in between would leave every later refresh answering 304 with no episodes.
            podcastDao.updatePodcast(podcast.copy(feedEtag = fetched.etag, feedLastModified = fetched.lastModified))
            Result.success(podcast)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun getPodcast(feedUrl: String): Podcast? = podcastDao.getPodcast(feedUrl)

    suspend fun getPodcasts(feedUrls: List<String>): Map<String, Podcast> {
        return podcastDao.getPodcasts(feedUrls).associateBy { it.feedUrl }
    }

    suspend fun unsubscribe(podcast: Podcast) = withContext(Dispatchers.IO) {
        // The cascade removes the episode rows; the audio files are ours to clean up.
        val downloads = episodeDao.getDownloadPathsForPodcast(podcast.feedUrl)
        podcastDao.deletePodcast(podcast)
        downloads.forEach { File(it).delete() }
    }

    suspend fun refreshPodcast(feedUrl: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val cached = podcastDao.getPodcast(feedUrl)
                ?: return@withContext Result.success(Unit) // not subscribed
            val fetched = fetchFeed(feedUrl, cached)
                ?: return@withContext Result.success(Unit) // 304: nothing new
            val feed = fetched.feed
            episodeDao.saveFeedEpisodes(feedUrl, feed.toEpisodes(feedUrl))
            val existing = podcastDao.getPodcast(feedUrl)
                ?: return@withContext Result.success(Unit) // unsubscribed during refresh
            podcastDao.updatePodcast(
                existing.copy(
                    lastRefreshed = System.currentTimeMillis(),
                    title = feed.title.ifBlank { existing.title },
                    author = feed.author,
                    description = feed.description,
                    artworkUrl = feed.artworkUrl.ifBlank { existing.artworkUrl },
                    feedEtag = fetched.etag,
                    feedLastModified = fetched.lastModified,
                )
            )
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Episodes ---

    fun getEpisodesForPodcast(feedUrl: String): Flow<List<Episode>> =
        episodeDao.getEpisodesForPodcast(feedUrl)

    suspend fun getEpisode(id: String): Episode? = episodeDao.getEpisode(id)

    fun getEpisodeFlow(id: String): Flow<Episode?> = episodeDao.getEpisodeFlow(id)

    suspend fun updatePlaybackPosition(episodeId: String, positionMs: Long) {
        episodeDao.updatePlaybackPosition(episodeId, positionMs)
    }

    suspend fun markCompleted(episodeId: String, completed: Boolean) {
        episodeDao.markCompleted(episodeId, completed)
    }

    // --- New episodes feed ---

    fun getRecentEpisodes(limit: Int = 500): Flow<List<Episode>> =
        episodeDao.getRecentEpisodes(limit)

    /**
     * Refreshes every subscription. Fails only when every feed failed, which means the
     * connection is down; one unreachable feed among working ones is not reported.
     */
    suspend fun refreshAllPodcasts(): Result<Unit> = withContext(Dispatchers.IO) {
        val podcasts = podcastDao.getAllPodcasts().first()
        val failures = coroutineScope {
            podcasts.map { podcast ->
                async { refreshSlots.withPermit { refreshPodcast(podcast.feedUrl) } }
            }.awaitAll()
        }.mapNotNull { it.exceptionOrNull() }
        if (podcasts.isNotEmpty() && failures.size == podcasts.size) Result.failure(failures.first())
        else Result.success(Unit)
    }

    // --- Downloads ---

    fun getDownloadedEpisodes(): Flow<List<Episode>> = episodeDao.getDownloadedEpisodes()

    private val downloadLock = Any()
    private val transferringIds = HashSet<String>()
    private var queuedIds: Set<String> = emptySet()
    private val discardOnRelease = HashSet<String>()
    private val _downloadingIds = MutableStateFlow<Set<String>>(emptySet())
    private val _downloadProgress = MutableStateFlow<Map<String, Float>>(emptyMap())

    /** Episodes with a download waiting to run or in flight, shared by every screen. */
    val downloadingIds: StateFlow<Set<String>> = _downloadingIds.asStateFlow()

    /**
     * Fraction (0 to 1) of each episode's audio received so far. An episode is absent
     * until its server has stated the audio's length.
     */
    val downloadProgress: StateFlow<Map<String, Float>> = _downloadProgress.asStateFlow()

    /** Replaces the set of episodes whose download is waiting to run or to be retried. */
    fun setQueuedDownloads(episodeIds: Set<String>) = synchronized(downloadLock) {
        queuedIds = episodeIds
        _downloadingIds.value = transferringIds + queuedIds
    }

    private fun claimTransfer(episodeId: String): Boolean = synchronized(downloadLock) {
        transferringIds.add(episodeId).also { _downloadingIds.value = transferringIds + queuedIds }
    }

    private fun releaseTransfer(episodeId: String) = synchronized(downloadLock) {
        transferringIds.remove(episodeId)
        _downloadingIds.value = transferringIds + queuedIds
        if (discardOnRelease.remove(episodeId)) deletePartialFiles(episodeId)
    }

    private fun deletePartialFiles(episodeId: String) {
        val destFile = downloadFileFor(episodeId)
        File(destFile.path + PART_SUFFIX).delete()
        File(destFile.path + VALIDATOR_SUFFIX).delete()
        _downloadProgress.update { it - episodeId }
    }

    /**
     * Downloads the episode's audio. A failure that a later attempt can get past (see
     * [isTransient]) or a cancellation keeps the bytes received so far, and the next
     * call continues from them when the server confirms the audio is unchanged. Any
     * other failure deletes them.
     */
    suspend fun downloadEpisode(episodeId: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!claimTransfer(episodeId)) return@withContext Result.success(Unit) // already downloading

        val destFile = downloadFileFor(episodeId)
        val partFile = File(destFile.path + PART_SUFFIX)
        val validatorFile = File(destFile.path + VALIDATOR_SUFFIX)
        try {
            val episode = episodeDao.getEpisode(episodeId) ?: throw UserFacingException(R.string.error_episode_not_found)
            if (episode.audioUrl.isEmpty()) throw UserFacingException(R.string.error_episode_no_audio)

            downloadsDir.mkdirs()
            fetchAudio(episode.audioUrl, partFile, validatorFile) { fraction ->
                _downloadProgress.update { it + (episodeId to fraction) }
            }
            if (!partFile.renameTo(destFile)) throw UserFacingException(R.string.error_download_save)
            validatorFile.delete()
            _downloadProgress.update { it - episodeId }
            if (episodeDao.updateDownloadPath(episodeId, destFile.absolutePath) == 0) {
                destFile.delete() // podcast was unsubscribed mid-download
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!e.isTransient()) synchronized(downloadLock) { deletePartialFiles(episodeId) }
            Result.failure(e)
        } finally {
            releaseTransfer(episodeId)
        }
    }

    /** Bytes of the episode's audio kept from an unfinished download. */
    fun partialDownloadBytes(episodeId: String): Long = File(downloadFileFor(episodeId).path + PART_SUFFIX).length()

    /**
     * Deletes what an unfinished download of the episode left behind. While a transfer
     * of the episode is still writing, the deletion waits for that transfer to stop.
     */
    fun discardPartialDownload(episodeId: String) = synchronized(downloadLock) {
        if (episodeId in transferringIds) discardOnRelease.add(episodeId) else deletePartialFiles(episodeId)
    }

    /**
     * Writes the audio at [url] to [partFile]. When [partFile] already holds bytes and
     * [validatorFile] holds the ETag or Last-Modified value the server sent with them,
     * asks the server for the remaining bytes only, on condition that the audio still
     * matches that value. Starts from the first byte in every other case.
     */
    private suspend fun fetchAudio(
        url: String,
        partFile: File,
        validatorFile: File,
        onProgress: (Float) -> Unit,
    ): Unit = coroutineScope {
        val validator = if (validatorFile.exists()) validatorFile.readText() else ""
        val offset = if (validator.isNotEmpty()) partFile.length() else 0L
        val request = Request.Builder().url(url)
            // A compressed body would not line up with the byte offsets of a later Range request.
            .header("Accept-Encoding", "identity")
            .apply {
                if (offset > 0) {
                    header("Range", "bytes=$offset-")
                    header("If-Range", validator)
                }
            }.build()
        val call = client.newCall(request)
        // A blocked socket read does not notice cancellation; cancelling the call ends it.
        val canceller = launch { try { awaitCancellation() } finally { call.cancel() } }
        var startOver = false
        try {
            call.execute().use { resp ->
                val resumed = offset > 0 && resp.code == 206 &&
                    resp.header("Content-Range")?.startsWith("bytes $offset-") == true
                if (offset > 0 && !resumed && (resp.code == 206 || resp.code == 416)) {
                    startOver = true // the server answered the range with something unusable
                    return@use
                }
                if (!resp.isSuccessful) throw UserFacingException(R.string.error_http, resp.code)
                val body = resp.body ?: throw UserFacingException(R.string.error_empty_response)
                // e.g. a Wi-Fi captive portal answering with its login page
                if (body.contentType()?.type == "text") throw UserFacingException(R.string.error_not_audio)
                if (!resumed) {
                    partFile.delete()
                    // A weak ETag (W/"…") does not promise identical bytes, so it cannot guard a resume.
                    val etag = resp.header("ETag")?.takeUnless { it.startsWith("W/") }
                    validatorFile.writeText(etag ?: resp.header("Last-Modified").orEmpty())
                }
                var received = if (resumed) offset else 0L
                val total = body.contentLength().let { if (it > 0) received + it else 0L }
                // Reports each whole percent once, so a screen redraws at most 100 times per download.
                var reportedPercent = -1
                fun reportProgress() {
                    if (total <= 0) return
                    val percent = (received * 100 / total).toInt().coerceAtMost(100)
                    if (percent != reportedPercent) {
                        reportedPercent = percent
                        onProgress(percent / 100f)
                    }
                }
                reportProgress()
                FileOutputStream(partFile, resumed).use { output ->
                    CappedInputStream(body.byteStream(), maxDownloadBytes - received, R.string.error_download_too_large)
                        .use { input ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                ensureActive()
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                received += read
                                reportProgress()
                            }
                        }
                }
            }
        } catch (e: IOException) {
            ensureActive() // a cancelled call surfaces as an IOException
            throw e
        } finally {
            canceller.cancel()
        }
        if (startOver) {
            partFile.delete()
            validatorFile.delete()
            fetchAudio(url, partFile, validatorFile, onProgress)
        }
    }

    suspend fun deleteDownload(episodeId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val episode = episodeDao.getEpisode(episodeId)
            episode?.downloadPath?.let { path ->
                val file = File(path)
                if (file.exists()) file.delete()
            }
            episodeDao.updateDownloadPath(episodeId, null)
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Brings the downloads folder and the database back in line: forgets downloads
     * whose file is gone (e.g. after a backup restore) and deletes files nothing
     * references (abandoned downloads, older unsubscribes).
     */
    suspend fun reconcileDownloads() = withContext(Dispatchers.IO) {
        // Snapshot queued and in-flight downloads first: their partial files are still
        // needed, and one finishing mid-scan must never be deleted.
        val inFlightNames = downloadingIds.value.map { downloadFileFor(it).name }.toSet()
        // Canonical paths: a stored /data/data/… path and a listed /data/user/0/… one
        // are the same file, and must never be mistaken for an orphan.
        val referencedPaths = HashSet<String>()
        for (episode in episodeDao.getDownloadedEpisodesOnce()) {
            val path = episode.downloadPath ?: continue
            val file = File(path)
            if (file.exists()) referencedPaths += file.canonicalPath
            else episodeDao.updateDownloadPath(episode.id, null)
        }
        downloadsDir.listFiles()?.forEach { file ->
            val referenced = file.canonicalPath in referencedPaths
            val inFlight = file.name.removeSuffix(PART_SUFFIX).removeSuffix(VALIDATOR_SUFFIX) in inFlightNames
            if (!referenced && !inFlight) file.delete()
        }
    }

    private fun downloadFileFor(episodeId: String) = File(downloadsDir, "${sha256Hex(episodeId)}.mp3")

    // --- Search ---

    suspend fun searchPodcasts(query: String): Result<List<SearchResult>> = withContext(Dispatchers.IO) {
        try {
            val url = "https://itunes.apple.com/search?term=${
                java.net.URLEncoder.encode(query, "UTF-8")
            }&media=podcast&limit=25"
            val request = Request.Builder().url(url).build()
            val body = feedClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw UserFacingException(R.string.error_search_unavailable)
                response.body?.string()
            } ?: return@withContext Result.success(emptyList())
            val json = JSONObject(body)
            val results = json.getJSONArray("results")
            val searchResults = mutableListOf<SearchResult>()
            for (i in 0 until results.length()) {
                val item = results.getJSONObject(i)
                searchResults.add(
                    SearchResult(
                        feedUrl = item.optString("feedUrl", ""),
                        title = item.optString("collectionName", ""),
                        author = item.optString("artistName", ""),
                        artworkUrl = item.optString("artworkUrl600",
                            item.optString("artworkUrl100", "")),
                    )
                )
            }
            Result.success(searchResults.filter { it.feedUrl.isNotEmpty() }.distinctBy { it.feedUrl })
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // --- Internal ---

    private class FetchedFeed(val feed: ParsedFeed, val etag: String?, val lastModified: String?)

    /**
     * Fetches and parses [feedUrl]. With [cached] validators, returns null when the
     * server answers 304 Not Modified, so unchanged feeds cost a few hundred bytes.
     */
    private fun fetchFeed(feedUrl: String, cached: Podcast? = null): FetchedFeed? {
        val request = Request.Builder().url(feedUrl).apply {
            cached?.feedEtag?.let { header("If-None-Match", it) }
            cached?.feedLastModified?.let { header("If-Modified-Since", it) }
        }.build()
        feedClient.newCall(request).execute().use { resp ->
            if (resp.code == 304) return null
            if (!resp.isSuccessful) throw UserFacingException(R.string.error_http, resp.code)
            val body = resp.body ?: throw UserFacingException(R.string.error_feed_empty)
            val feed = CappedInputStream(body.byteStream(), maxFeedBytes, R.string.error_feed_too_large)
                .use { RssFeedParser.parse(it) }
            if (feed.title.isBlank() && feed.episodes.isEmpty()) throw UserFacingException(R.string.error_not_a_feed)
            return FetchedFeed(feed, resp.header("ETag"), resp.header("Last-Modified"))
        }
    }

    private fun ParsedFeed.toEpisodes(feedUrl: String) = episodes.map { ep ->
        Episode(
            id = ep.guid,
            podcastFeedUrl = feedUrl,
            title = ep.title,
            description = ep.description,
            audioUrl = ep.audioUrl,
            publishedDate = ep.publishedDate,
            durationMs = ep.durationMs,
        )
    }
}

/**
 * Fails the read once more than [limit] bytes have come through. A feed or an audio
 * link is someone else's server (or, over http, anyone on the network): without a
 * limit it can fill the phone's memory or storage.
 */
private class CappedInputStream(
    input: InputStream,
    private val limit: Long,
    @StringRes private val messageRes: Int,
) : FilterInputStream(input) {
    private var count = 0L

    override fun read(): Int = super.read().also { if (it >= 0) counted(1) }

    override fun read(b: ByteArray, off: Int, len: Int): Int =
        super.read(b, off, len).also { if (it > 0) counted(it) }

    private fun counted(bytes: Int) {
        count += bytes
        if (count > limit) throw UserFacingException(messageRes)
    }
}

private const val PART_SUFFIX = ".part"
private const val VALIDATOR_SUFFIX = ".validator"
private const val MAX_PARALLEL_REFRESHES = 8

/** A failure whose reason is one of the app's own messages, shown in the phone's language. */
class UserFacingException(@StringRes val messageRes: Int, vararg val args: Any) : IOException()

/** True for a connection failure, which a later attempt can get past. */
fun Throwable.isTransient(): Boolean = this is IOException && this !is UserFacingException

/** A short, human-readable reason for a failed network/feed operation. */
fun Throwable.toUserMessage(context: Context): String = when (this) {
    is UserFacingException -> context.getString(messageRes, *args)
    is UnknownHostException, is ConnectException -> context.getString(R.string.error_no_connection)
    is SocketTimeoutException -> context.getString(R.string.error_timeout)
    is XmlPullParserException -> context.getString(R.string.error_not_a_feed)
    else -> message ?: context.getString(R.string.error_generic)
}

@androidx.compose.runtime.Immutable
data class SearchResult(
    val feedUrl: String,
    val title: String,
    val author: String,
    val artworkUrl: String,
)
