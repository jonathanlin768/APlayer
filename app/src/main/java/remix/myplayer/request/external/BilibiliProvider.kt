package remix.myplayer.request.external

import android.net.Network
import remix.myplayer.data.db.room.entity.ExternalImportPlatform
import remix.myplayer.data.db.room.entity.ExternalImportSource
import remix.myplayer.data.model.bilibili.BilibiliException
import remix.myplayer.data.model.external.ExternalImportException
import remix.myplayer.data.model.external.ExternalImportProvider
import remix.myplayer.data.model.external.ExternalImportSession
import remix.myplayer.data.model.external.ExternalMediaCandidate
import remix.myplayer.data.model.external.ExternalMediaKind
import remix.myplayer.data.model.external.ResolvedMediaPlan
import remix.myplayer.request.bilibili.BilibiliClient
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BilibiliProvider @Inject constructor(
  private val client: BilibiliClient
) : ExternalImportProvider {
  override val platform: String = ExternalImportPlatform.BILIBILI

  override fun openSession(source: ExternalImportSource, network: Network?): ExternalImportSession {
    val delegate = client.newNetworkSession(network)
    return object : ExternalImportSession {
      override suspend fun resolve(): ResolvedMediaPlan {
        val candidates = mutableListOf<ExternalMediaCandidate>()
        var lastFailure: Throwable? = null
        try {
          delegate.resolveAudioStreams(source.bvid, source.cid).forEach { stream ->
            candidates += ExternalMediaCandidate(
              url = stream.url,
              backupUrls = stream.backupUrls,
              representationKey = "dash-${stream.bandwidth}",
              kind = ExternalMediaKind.DIRECT_AUDIO
            )
          }
        } catch (error: Throwable) {
          lastFailure = error
        }
        try {
          val progressive = delegate.resolveProgressiveStream(source.bvid, source.cid)
          progressive.urls.firstOrNull()?.let { main ->
            candidates += ExternalMediaCandidate(
              url = main,
              backupUrls = progressive.urls.drop(1),
              representationKey = "progressive-${progressive.size}",
              kind = ExternalMediaKind.VIDEO_CONTAINER,
              expectedBytes = progressive.size
            )
          }
        } catch (error: Throwable) {
          lastFailure = lastFailure ?: error
        }
        if (candidates.isEmpty()) {
          throw ExternalImportException(
            lastFailure?.message ?: "No anonymous Bilibili audio is available",
            retryable = lastFailure is BilibiliException &&
              lastFailure.code in setOf(403, 408, 412, 429, 500, 502, 503, 504),
            cause = lastFailure
          )
        }
        return ResolvedMediaPlan(candidates)
      }

      override fun execute(candidateUrl: String, rangeStart: Long) =
        delegate.executeDownload(candidateUrl, source.bvid, rangeStart)

      override fun discardConnections() = delegate.discardConnections()

      override fun fetchArtwork(): Pair<ByteArray, String>? =
        source.artworkUrl?.let { delegate.fetchCover(it, source.bvid) }

      override fun close() = delegate.close()
    }
  }
}
