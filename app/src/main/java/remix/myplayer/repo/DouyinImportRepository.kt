package remix.myplayer.repo

import kotlinx.coroutines.flow.Flow
import remix.myplayer.data.db.room.entity.ExternalImportFailure
import remix.myplayer.data.db.room.entity.ExternalImportItem
import remix.myplayer.data.db.room.entity.ExternalImportPlatform
import remix.myplayer.data.db.room.entity.ExternalImportSource
import remix.myplayer.data.db.room.entity.ExternalImportTask
import remix.myplayer.data.db.room.entity.ExternalImportVariant
import remix.myplayer.data.model.douyin.DouyinException
import remix.myplayer.data.model.douyin.DouyinResolvedVideo
import remix.myplayer.data.model.external.ExternalImportDescriptor
import remix.myplayer.data.model.external.ExternalSourceKey
import remix.myplayer.request.douyin.DouyinResolutionCache
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DouyinImportRepository @Inject constructor(
  private val external: ExternalImportRepository,
  private val cache: DouyinResolutionCache
) {
  fun observeTasks(): Flow<List<ExternalImportTask>> =
    external.observeTasks(ExternalImportPlatform.DOUYIN)
  fun observeItems(): Flow<List<ExternalImportItem>> =
    external.observeAllItems(ExternalImportPlatform.DOUYIN)
  fun observeSources(): Flow<List<ExternalImportSource>> =
    external.observeSources(ExternalImportPlatform.DOUYIN)

  suspend fun createTask(video: DouyinResolvedVideo, wifiOnly: Boolean): String {
    validate(video)
    val descriptor = descriptor(video)
    // The Worker can start as soon as createTask enqueues it, so persist the short-lived result
    // first under the same stable source ID that createTask will reuse.
    val sourceId = external.ensureSource(descriptor)
    cache.write(sourceId, video)
    return external.createTask(
      platform = ExternalImportPlatform.DOUYIN,
      descriptors = listOf(descriptor),
      playlistName = DEFAULT_PLAYLIST,
      wifiOnly = wifiOnly,
      sourceType = "video"
    )
  }

  suspend fun repairQueue() = external.repairQueue()
  suspend fun cleanup() {
    external.cleanupOldTasks()
    cache.cleanup()
  }
  suspend fun cancelTask(id: String) = external.cancelTask(id)
  suspend fun retryFailed(id: String) = external.retryFailed(id)
  suspend fun clearTaskHistory() = external.clearTaskHistory(ExternalImportPlatform.DOUYIN)

  fun validate(video: DouyinResolvedVideo) {
    when {
      video.isPaid -> throw DouyinException(
        "Paid or member-only Douyin content is not supported",
        ExternalImportFailure.PAID_CONTENT
      )
      video.isPrivate -> throw DouyinException(
        "This Douyin video is private or unavailable",
        ExternalImportFailure.PRIVATE_OR_UNAVAILABLE
      )
      video.isImagePost || video.isLive -> throw DouyinException(
        "Only ordinary Douyin videos are supported",
        ExternalImportFailure.UNSUPPORTED_MEDIA_TYPE
      )
      video.audioUrls.isEmpty() && video.videoUrls.isEmpty() -> throw DouyinException(
        "The page did not expose a complete playable media stream",
        ExternalImportFailure.NO_AUDIO_TRACK
      )
    }
  }

  private fun descriptor(video: DouyinResolvedVideo): ExternalImportDescriptor {
    val title = video.description.replace(Regex("\\s+"), " ").trim().take(120)
      .ifBlank { video.awemeId }
    return ExternalImportDescriptor(
      key = ExternalSourceKey(
        ExternalImportPlatform.DOUYIN,
        video.awemeId,
        "",
        ExternalImportVariant.FULL_MIX
      ),
      canonicalUrl = video.canonicalUrl,
      title = title,
      album = DEFAULT_PLAYLIST,
      artist = video.author.trim().ifBlank { "Douyin" },
      artworkUrl = video.artworkUrl,
      durationSeconds = video.durationSeconds
    )
  }

  companion object {
    const val DEFAULT_PLAYLIST = "Douyin Music"
  }
}
