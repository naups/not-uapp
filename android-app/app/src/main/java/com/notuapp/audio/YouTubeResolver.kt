package com.notuapp.audio

import android.util.Log
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.util.concurrent.TimeUnit

data class ResolvedYouTubeAudio(
    val title: String,
    val uploader: String,
    val sourceUrl: String,
    val streamUrl: String,
    val itag: Int,
    val codec: String,
    val bitrateKbps: Int,
    val mimeType: String,
    val durationMs: Long
)

data class YouTubeTrackItem(
    val title: String,
    val uploader: String,
    val url: String,
    val durationMs: Long
)

data class ResolvedYouTubePlaylist(
    val title: String,
    val uploader: String,
    val url: String,
    val items: List<YouTubeTrackItem>
)

object YouTubeResolver {
    private const val TAG = "NotUappYt"
    private val URL_REGEX = Regex("https?://\\S+")

    @Volatile
    private var initialized = false

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private class OkHttpDownloader(private val client: OkHttpClient) : Downloader() {
        @Throws(IOException::class, ReCaptchaException::class)
        override fun execute(request: Request): Response {
            val method = request.httpMethod()
            val bytes = request.dataToSend()
            val body = when {
                bytes != null -> bytes.toRequestBody(null)
                method.equals("POST", true) || method.equals("PUT", true) -> ByteArray(0).toRequestBody(null)
                else -> null
            }
            val builder = okhttp3.Request.Builder()
                .url(request.url())
                .method(method, body)
            request.headers().forEach { (key, values) ->
                values.forEach { value -> builder.addHeader(key, value) }
            }
            client.newCall(builder.build()).execute().use { resp ->
                if (resp.code == 429) {
                    throw ReCaptchaException("reCaptcha Challenge requested", request.url())
                }
                return Response(
                    resp.code,
                    resp.message,
                    resp.headers.toMultimap(),
                    resp.body?.string(),
                    resp.request.url.toString()
                )
            }
        }
    }

    @Synchronized
    private fun ensureInit() {
        if (!initialized) {
            NewPipe.init(OkHttpDownloader(httpClient))
            initialized = true
        }
    }

    fun extractUrl(text: String?): String? {
        if (text.isNullOrBlank()) return null
        return URL_REGEX.find(text)?.value?.trimEnd('.', ',', ')', ']')
    }

    fun isPlaylistUrl(rawInput: String?): Boolean {
        val url = extractUrl(rawInput) ?: return false
        val parsed = url.toHttpUrlOrNull() ?: return false
        if (parsed.encodedPath.equals("/playlist", ignoreCase = true)) return true
        val hasList = !parsed.queryParameter("list").isNullOrBlank()
        val hasVideo = !parsed.queryParameter("v").isNullOrBlank()
        return hasList && !hasVideo && !parsed.host.equals("youtu.be", ignoreCase = true)
    }

    private const val MAX_PLAYLIST_PAGES = 10

    fun resolvePlaylist(sharedText: String, maxItems: Int = 60): ResolvedYouTubePlaylist {
        ensureInit()
        val url = extractUrl(sharedText)
            ?: throw IllegalArgumentException("No valid http/https URL in text")
        val info = PlaylistInfo.getInfo(ServiceList.YouTube, url)
        val collected = mutableListOf<YouTubeTrackItem>()
        val playlistUrl = info.url ?: url

        fun appendItems(items: List<StreamInfoItem>) {
            for (item in items) {
                if (collected.size >= maxItems) break
                val itemUrl = item.url ?: continue
                collected.add(
                    YouTubeTrackItem(
                        title = item.name ?: "YouTube Track",
                        uploader = item.uploaderName ?: info.uploaderName ?: "YouTube",
                        url = itemUrl,
                        durationMs = if (item.duration > 0) item.duration * 1000L else 0L
                    )
                )
            }
        }

        appendItems(info.relatedItems.orEmpty())
        var nextPage = info.nextPage
        var pagesFetched = 0
        val seenPages = mutableSetOf<String>()
        while (Page.isValid(nextPage) && collected.size < maxItems && pagesFetched < MAX_PLAYLIST_PAGES) {
            val pageKey = "${nextPage.url.orEmpty()}|${nextPage.id.orEmpty()}"
            if (!seenPages.add(pageKey)) break
            val prevCount = collected.size
            val page = runCatching {
                PlaylistInfo.getMoreItems(ServiceList.YouTube, playlistUrl, nextPage)
            }.onFailure {
                Log.w(TAG, "Playlist continuation failed after $prevCount tracks: ${it.message}")
            }.getOrNull() ?: break
            appendItems(page.items.orEmpty())
            if (collected.size == prevCount) break
            nextPage = page.nextPage
            pagesFetched++
        }

        return ResolvedYouTubePlaylist(
            title = info.name ?: "YouTube Playlist",
            uploader = info.uploaderName ?: "YouTube",
            url = playlistUrl,
            items = collected
        )
    }

    fun resolve(sharedText: String, preferOpus48k: Boolean = true): ResolvedYouTubeAudio {
        ensureInit()
        val url = extractUrl(sharedText)
            ?: throw IllegalArgumentException("No valid http/https URL in text")
        val info = StreamInfo.getInfo(ServiceList.YouTube, url)
        val candidates = info.audioStreams.filter {
            it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP && it.isUrl && it.content.isNotBlank()
        }
        if (candidates.isEmpty()) {
            throw IOException("No progressive URL audio streams returned for $url")
        }

        val chosen = pickBestStream(candidates, preferOpus48k)
        val fmt = chosen.format
        val codec = chosen.codec ?: fmt?.name ?: "unknown"
        val isOpus = chosen.itag == 251 ||
            fmt == MediaFormat.WEBMA_OPUS ||
            fmt == MediaFormat.OPUS ||
            codec.contains("opus", ignoreCase = true)
        val mime = fmt?.mimeType ?: if (isOpus) "audio/webm" else "audio/mp4"

        runCatching {
            Log.i(
                TAG,
                "YT_RESOLVED itag=${chosen.itag} codec=$codec bitrate=${chosen.averageBitrate}kbps mime=$mime title=${info.name}"
            )
        }
        return ResolvedYouTubeAudio(
            title = info.name ?: "YouTube Audio",
            uploader = info.uploaderName ?: "YouTube",
            sourceUrl = url,
            streamUrl = chosen.content,
            itag = chosen.itag,
            codec = codec,
            bitrateKbps = chosen.averageBitrate,
            mimeType = mime,
            durationMs = if (info.duration > 0) info.duration * 1000L else 0L
        )
    }

    internal fun pickBestStream(streams: List<AudioStream>, preferOpus48k: Boolean = true): AudioStream {
        return if (preferOpus48k) {
            streams.firstOrNull { it.itag == 251 }
                ?: streams.filter {
                    it.format == MediaFormat.WEBMA_OPUS ||
                        it.format == MediaFormat.OPUS ||
                        (it.codec?.contains("opus", ignoreCase = true) == true)
                }.maxByOrNull { it.averageBitrate }
                ?: streams.firstOrNull { it.itag == 140 }
                ?: streams.filter { it.format == MediaFormat.M4A }
                    .maxByOrNull { it.averageBitrate }
                ?: streams.maxBy { it.averageBitrate }
        } else {
            streams.firstOrNull { it.itag == 140 }
                ?: streams.filter { it.format == MediaFormat.M4A }
                    .maxByOrNull { it.averageBitrate }
                ?: streams.firstOrNull { it.itag == 251 }
                ?: streams.maxBy { it.averageBitrate }
        }
    }
}
