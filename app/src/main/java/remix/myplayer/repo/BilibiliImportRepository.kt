package remix.myplayer.repo

import kotlinx.coroutines.flow.Flow
import remix.myplayer.data.db.room.dao.ExternalImportDao
import remix.myplayer.data.db.room.dao.PlayListDao
import remix.myplayer.data.db.room.entity.BilibiliCollectionLink
import remix.myplayer.data.db.room.entity.BilibiliImportItem
import remix.myplayer.data.db.room.entity.BilibiliImportTask
import remix.myplayer.data.db.room.entity.BilibiliSource
import remix.myplayer.data.db.room.entity.ExternalImportPlatform
import remix.myplayer.data.db.room.entity.ExternalImportVariant
import remix.myplayer.data.model.bilibili.BilibiliFavoriteFolder
import remix.myplayer.data.model.bilibili.BilibiliPart
import remix.myplayer.data.model.external.ExternalImportDescriptor
import remix.myplayer.data.model.external.ExternalSourceKey
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BilibiliImportRepository @Inject constructor(
  private val external: ExternalImportRepository,
  private val dao: ExternalImportDao,
  private val playListDao: PlayListDao
) {
  fun observeTasks(): Flow<List<BilibiliImportTask>> =
    external.observeTasks(ExternalImportPlatform.BILIBILI)
  fun observeItems(taskId: String): Flow<List<BilibiliImportItem>> = external.observeItems(taskId)
  fun observeCollectionLinks(): Flow<List<BilibiliCollectionLink>> = dao.observeCollectionLinks()
  fun observeAllItems(): Flow<List<BilibiliImportItem>> =
    external.observeAllItems(ExternalImportPlatform.BILIBILI)
  fun observeSources(): Flow<List<BilibiliSource>> =
    external.observeSources(ExternalImportPlatform.BILIBILI)

  suspend fun createTask(
    parts: List<BilibiliPart>,
    playlistName: String,
    wifiOnly: Boolean,
    sourceType: String,
    favorite: BilibiliFavoriteFolder? = null
  ): String {
    val now = System.currentTimeMillis()
    val taskId = external.createTask(
      platform = ExternalImportPlatform.BILIBILI,
      descriptors = parts.map(::descriptor),
      playlistName = playlistName,
      wifiOnly = wifiOnly,
      sourceType = sourceType,
      remoteCollectionId = favorite?.id?.toString()
    )
    favorite?.let {
      val task = dao.task(taskId) ?: return@let
      dao.upsertCollectionLink(BilibiliCollectionLink(it.id, it.mid, it.title, task.playlistId, now))
    }
    return taskId
  }

  suspend fun retryFailed(taskId: String) = external.retryFailed(taskId)
  suspend fun cancelTask(taskId: String) = external.cancelTask(taskId)
  suspend fun repairQueue() = external.repairQueue()
  suspend fun cleanupOldTasks() = external.cleanupOldTasks()
  suspend fun clearTaskHistory() = external.clearTaskHistory(ExternalImportPlatform.BILIBILI)

  suspend fun source(bvid: String, cid: Long): BilibiliSource? = external.source(
    ExternalSourceKey(
      ExternalImportPlatform.BILIBILI,
      bvid,
      cid.toString(),
      ExternalImportVariant.FULL_AUDIO
    )
  )

  suspend fun linkedCollection(favoriteId: Long): BilibiliCollectionLink? =
    dao.collectionLink(favoriteId)

  suspend fun markCollectionChecked(favorite: BilibiliFavoriteFolder) {
    val link = dao.collectionLink(favorite.id) ?: return
    dao.upsertCollectionLink(
      link.copy(remoteTitle = favorite.title, lastCheckedAt = System.currentTimeMillis())
    )
  }

  suspend fun isPartInLinkedPlaylist(favoriteId: Long, part: BilibiliPart): Boolean {
    val link = dao.collectionLink(favoriteId) ?: return false
    val source = source(part.bvid, part.cid) ?: return false
    val mediaId = source.mediaStoreId ?: return false
    return playListDao.selectById(link.playlistId)?.audioIds?.contains(mediaId) == true
  }

  private fun descriptor(part: BilibiliPart) = ExternalImportDescriptor(
    key = ExternalSourceKey(
      ExternalImportPlatform.BILIBILI,
      part.bvid,
      part.cid.toString(),
      ExternalImportVariant.FULL_AUDIO
    ),
    canonicalUrl = "https://www.bilibili.com/video/${part.bvid}/?p=${part.page}",
    title = part.partTitle,
    album = part.videoTitle,
    artist = part.uploader,
    artworkUrl = part.coverUrl,
    durationSeconds = part.durationSeconds,
    trackNumber = part.page
  )

  companion object {
    const val DEFAULT_PLAYLIST = "Bilibili Music"
  }
}
