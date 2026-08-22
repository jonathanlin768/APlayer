package remix.myplayer.data.model.external

import android.net.Network
import okhttp3.Response
import remix.myplayer.data.db.room.entity.ExternalImportSource
import java.io.Closeable

data class ExternalSourceKey(
  val platform: String,
  val remoteItemId: String,
  val remotePartId: String,
  val variant: String
)

data class ExternalImportDescriptor(
  val key: ExternalSourceKey,
  val canonicalUrl: String,
  val title: String,
  val album: String,
  val artist: String,
  val artworkUrl: String? = null,
  val artworkCachePath: String? = null,
  val durationSeconds: Long,
  val trackNumber: Int = 0
)

enum class ExternalMediaKind { DIRECT_AUDIO, VIDEO_CONTAINER }

data class ExternalMediaCandidate(
  val url: String,
  val representationKey: String,
  val kind: ExternalMediaKind,
  val expectedBytes: Long = 0,
  val backupUrls: List<String> = emptyList()
)

data class ResolvedMediaPlan(
  val candidates: List<ExternalMediaCandidate>,
  val canRefresh: Boolean = true
)

interface ExternalImportSession : Closeable {
  suspend fun resolve(): ResolvedMediaPlan
  fun execute(candidateUrl: String, rangeStart: Long): Response
  fun discardConnections()
  fun fetchArtwork(): Pair<ByteArray, String>? = null
}

interface ExternalImportProvider {
  val platform: String
  fun openSession(source: ExternalImportSource, network: Network?): ExternalImportSession
}

class ExternalImportException(
  message: String,
  val failureCode: String? = null,
  val retryable: Boolean = false,
  cause: Throwable? = null
) : Exception(message, cause)
