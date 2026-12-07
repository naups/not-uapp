package com.notuapp.audio

import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.IOException
import java.util.concurrent.TimeUnit

data class ResolvedYouTubeAudio(
    val title: String,
    val streamUrl: String,
    val itag: Int,
    val codec: String,
    val bitrateKbps: Int,
    val mimeType: String,
    val expectedSampleRate: Int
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

    fun resolve(sharedText: String): ResolvedYouTubeAudio {
        ensureInit()
        val url = extractUrl(sharedText)
            ?: throw IllegalArgumentException("No valid http/https URL in text")
        val info = StreamInfo.getInfo(ServiceList.YouTube, url)
        val candidates = info.audioStreams.filter { it.isUrl && it.content.isNotBlank() }
        if (candidates.isEmpty()) {
            throw IOException("No progressive URL audio streams returned for $url")
        }

        val chosen = pickBestStream(candidates)
        val fmt = chosen.format
        val codec = chosen.codec ?: fmt?.name ?: "unknown"
        val isOpus = chosen.itag == 251 ||
            fmt == MediaFormat.WEBMA_OPUS ||
            fmt == MediaFormat.OPUS ||
            codec.contains("opus", ignoreCase = true)
        val expectedRate = if (isOpus) 48000 else 44100
        val mime = fmt?.mimeType ?: if (isOpus) "audio/webm" else "audio/mp4"

        Log.i(
            TAG,
            "YT_RESOLVED itag=${chosen.itag} codec=$codec bitrate=${chosen.averageBitrate}kbps mime=$mime expectedRate=$expectedRate title=${info.name}"
        )
        return ResolvedYouTubeAudio(
            title = info.name ?: "YouTube Audio",
            streamUrl = chosen.content,
            itag = chosen.itag,
            codec = codec,
            bitrateKbps = chosen.averageBitrate,
            mimeType = mime,
            expectedSampleRate = expectedRate
        )
    }

    private fun pickBestStream(streams: List<AudioStream>): AudioStream {
        return streams.firstOrNull { it.itag == 251 }
            ?: streams.filter {
                it.format == MediaFormat.WEBMA_OPUS ||
                    it.format == MediaFormat.OPUS ||
                    (it.codec?.contains("opus", ignoreCase = true) == true)
            }.maxByOrNull { it.averageBitrate }
            ?: streams.firstOrNull { it.itag == 140 }
            ?: streams.filter { it.format == MediaFormat.M4A }
                .maxByOrNull { it.averageBitrate }
            ?: streams.maxBy { it.averageBitrate }
    }
}
