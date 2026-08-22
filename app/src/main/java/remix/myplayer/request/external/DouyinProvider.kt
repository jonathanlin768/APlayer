package remix.myplayer.request.external

import android.net.Network
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import remix.myplayer.data.db.room.entity.ExternalImportFailure
import remix.myplayer.data.db.room.entity.ExternalImportPlatform
import remix.myplayer.data.db.room.entity.ExternalImportSource
import remix.myplayer.data.model.external.ExternalImportException
import remix.myplayer.data.model.external.ExternalImportProvider
import remix.myplayer.data.model.external.ExternalImportSession
import remix.myplayer.data.model.external.ExternalMediaCandidate
import remix.myplayer.data.model.external.ExternalMediaKind
import remix.myplayer.data.model.external.ResolvedMediaPlan
import remix.myplayer.request.douyin.DouyinClient
import remix.myplayer.request.douyin.DouyinResolutionCache
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DouyinProvider @Inject constructor(
  private val cache: DouyinResolutionCache
) : ExternalImportProvider {
  override val platform: String = ExternalImportPlatform.DOUYIN

  override fun openSession(source: ExternalImportSource, network: Network?): ExternalImportSession {
    val builder = OkHttpClient.Builder()
      .followRedirects(false)
      .connectionPool(ConnectionPool())
      .connectTimeout(30, TimeUnit.SECONDS)
      .readTimeout(30, TimeUnit.SECONDS)
    if (network != null) {
      builder.socketFactory(network.socketFactory)
      builder.dns(object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
          network.getAllByName(hostname).toList()
      })
    }
    val client = builder.build()
    return object : ExternalImportSession {
      override suspend fun resolve(): ResolvedMediaPlan {
        val resolved = cache.readFresh(source.id) ?: throw ExternalImportException(
          "The Douyin page result expired. Parse the video again.",
          ExternalImportFailure.RESOLUTION_EXPIRED
        )
        if (resolved.awemeId != source.remoteItemId) {
          throw ExternalImportException("The Douyin page result does not match this video")
        }
        val audio = resolved.audioUrls
          .map { media ->
            val length = media.contentLength.takeIf { it > 0 } ?: probeLength(client, source, media.url)
            candidate(media.url, length, ExternalMediaKind.DIRECT_AUDIO)
          }
        val video = resolved.videoUrls.map { media ->
          val length = media.contentLength.takeIf { it > 0 } ?: probeLength(client, source, media.url)
          candidate(media.url, length, ExternalMediaKind.VIDEO_CONTAINER)
        }.sortedBy { it.expectedBytes.takeIf { size -> size > 0 } ?: Long.MAX_VALUE }
        val candidates = (audio + video).distinctBy { it.url }
        if (candidates.isEmpty()) throw ExternalImportException(
          "The Douyin page did not expose a supported audio stream",
          ExternalImportFailure.NO_AUDIO_TRACK
        )
        return ResolvedMediaPlan(candidates)
      }

      override fun execute(candidateUrl: String, rangeStart: Long) =
        client.newCall(mediaRequest(source, candidateUrl, rangeStart)).execute()

      override fun discardConnections() = client.connectionPool.evictAll()

      override fun close() = discardConnections()
    }
  }

  private fun candidate(url: String, length: Long, kind: ExternalMediaKind): ExternalMediaCandidate {
    val parsed = allowedUrl(url)
    return ExternalMediaCandidate(
      url = parsed.toString(),
      expectedBytes = length,
      representationKey = "${kind.name.lowercase()}-${length}-${parsed.encodedPath}",
      kind = kind
    )
  }

  private fun probeLength(
    client: OkHttpClient,
    source: ExternalImportSource,
    value: String
  ): Long = runCatching {
    client.newCall(
      mediaRequest(source, value, 0).newBuilder().header("Range", "bytes=0-0").build()
    ).execute().use { response ->
      if (!response.isSuccessful) return@use 0L
      response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
        ?: response.body?.contentLength()?.takeIf { it > 0 }
        ?: 0L
    }
  }.getOrDefault(0L)

  private fun mediaRequest(
    source: ExternalImportSource,
    value: String,
    rangeStart: Long
  ): Request = Request.Builder().url(allowedUrl(value))
    .header("User-Agent", DouyinClient.USER_AGENT)
    .header("Referer", "https://jingxuan.douyin.com/m/video/${source.remoteItemId}")
    .header("Origin", "https://jingxuan.douyin.com")
    .apply { if (rangeStart > 0) header("Range", "bytes=$rangeStart-") }
    .build()

  private fun allowedUrl(value: String) = value.toHttpUrl().also { url ->
    val host = url.host.lowercase()
    if (url.scheme != "https" || !(host == "douyinvod.com" || host.endsWith(".douyinvod.com"))) {
      throw ExternalImportException("Blocked unverified Douyin media host: $host")
    }
  }
}
