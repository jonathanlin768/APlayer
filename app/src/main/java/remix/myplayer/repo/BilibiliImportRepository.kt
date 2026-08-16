package remix.myplayer.repo

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import remix.myplayer.data.db.room.dao.BilibiliDao
import remix.myplayer.data.db.room.dao.BilibiliPendingWork
import remix.myplayer.data.db.room.dao.PlayListDao
import remix.myplayer.data.db.room.entity.BilibiliCollectionLink
import remix.myplayer.data.db.room.entity.BilibiliImportItem
import remix.myplayer.data.db.room.entity.BilibiliImportTask
import remix.myplayer.data.db.room.entity.BilibiliItemState
import remix.myplayer.data.db.room.entity.BilibiliSource
import remix.myplayer.data.db.room.entity.BilibiliTaskState
import remix.myplayer.data.db.room.entity.PlayList
import remix.myplayer.data.model.bilibili.BilibiliFavoriteFolder
import remix.myplayer.data.model.bilibili.BilibiliPart
import remix.myplayer.misc.bilibili.BilibiliImportWorker
import java.util.Date
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BilibiliImportRepository @Inject constructor(
  @ApplicationContext private val context: Context,
  private val bilibiliDao: BilibiliDao,
  private val playListDao: PlayListDao
) {
  fun observeTasks(): Flow<List<BilibiliImportTask>> = bilibiliDao.observeTasks()
  fun observeItems(taskId: String): Flow<List<BilibiliImportItem>> = bilibiliDao.observeItems(taskId)
  fun observeCollectionLinks(): Flow<List<BilibiliCollectionLink>> = bilibiliDao.observeCollectionLinks()
  fun observeAllItems(): Flow<List<BilibiliImportItem>> = bilibiliDao.observeAllItems()
  fun observeSources(): Flow<List<BilibiliSource>> = bilibiliDao.observeSources()

  suspend fun createTask(
    parts: List<BilibiliPart>,
    playlistName: String,
    wifiOnly: Boolean,
    sourceType: String,
    favorite: BilibiliFavoriteFolder? = null
  ): String {
    require(parts.isNotEmpty())
    cleanupOldTasks()
    val now = System.currentTimeMillis()
    val playlist = playListDao.selectByName(playlistName) ?: run {
      val id = playListDao.insert(PlayList(0, playlistName, ArrayList(), Date().time))
      playListDao.selectById(id) ?: error("Failed to create playlist")
    }
    favorite?.let {
      bilibiliDao.upsertCollectionLink(
        BilibiliCollectionLink(it.id, it.mid, it.title, playlist.id, now)
      )
    }
    val taskId = UUID.randomUUID().toString()
    bilibiliDao.insertTask(
      BilibiliImportTask(
        id = taskId,
        playlistId = playlist.id,
        playlistName = playlist.name,
        sourceType = sourceType,
        favoriteId = favorite?.id,
        wifiOnly = wifiOnly,
        state = BilibiliTaskState.QUEUED,
        createdAt = now,
        updatedAt = now
      )
    )
    val items = parts.distinctBy { it.bvid to it.cid }.mapIndexed { index, part ->
      val sourceId = ensureSource(part)
      BilibiliImportItem(
        taskId = taskId,
        sourceId = sourceId,
        state = BilibiliItemState.QUEUED,
        createdAt = now + index,
        updatedAt = now
      )
    }
    bilibiliDao.insertItems(items)
    enqueue(items, wifiOnly)
    return taskId
  }

  suspend fun retryFailed(taskId: String) {
    val task = bilibiliDao.task(taskId) ?: return
    val now = System.currentTimeMillis()
    val retry = bilibiliDao.items(taskId).filter { it.state == BilibiliItemState.FAILED }.map {
      it.copy(
        workId = null,
        state = BilibiliItemState.QUEUED,
        retryCount = 0,
        error = null,
        updatedAt = now
      )
    }
    if (retry.isEmpty()) return
    bilibiliDao.insertItems(retry)
    bilibiliDao.updateTask(task.copy(state = BilibiliTaskState.QUEUED, updatedAt = now))
    enqueue(retry, task.wifiOnly)
  }

  suspend fun cancelTask(taskId: String) {
    val task = bilibiliDao.task(taskId) ?: return
    val now = System.currentTimeMillis()
    bilibiliDao.updateTask(
      task.copy(state = BilibiliTaskState.CANCELED, updatedAt = now)
    )
    bilibiliDao.cancelActiveItems(taskId, now)
    rebuildQueue()
  }

  /** Repairs queues created before cancellation also rebuilt the WorkManager dependency chain. */
  suspend fun repairQueue() {
    val now = System.currentTimeMillis()
    val canceledItems = bilibiliDao.repairCanceledItems(now)
    val staleWorkIds = bilibiliDao.clearCanceledWorkIds(now)
    val waitingWithoutActiveWorker =
      bilibiliDao.activeItemCount() == 0 && bilibiliDao.queuedItemCount() > 0
    if (canceledItems + staleWorkIds > 0 || waitingWithoutActiveWorker) rebuildQueue()
  }

  suspend fun source(bvid: String, cid: Long): BilibiliSource? = bilibiliDao.sourceByKey(bvid, cid)

  suspend fun linkedCollection(favoriteId: Long): BilibiliCollectionLink? =
    bilibiliDao.collectionLink(favoriteId)

  suspend fun markCollectionChecked(favorite: BilibiliFavoriteFolder) {
    val link = bilibiliDao.collectionLink(favorite.id) ?: return
    bilibiliDao.upsertCollectionLink(
      link.copy(remoteTitle = favorite.title, lastCheckedAt = System.currentTimeMillis())
    )
  }

  suspend fun isPartInLinkedPlaylist(favoriteId: Long, part: BilibiliPart): Boolean {
    val link = bilibiliDao.collectionLink(favoriteId) ?: return false
    val source = bilibiliDao.sourceByKey(part.bvid, part.cid) ?: return false
    val mediaId = source.mediaStoreId ?: return false
    return playListDao.selectById(link.playlistId)?.audioIds?.contains(mediaId) == true
  }

  suspend fun cleanupOldTasks() {
    bilibiliDao.deleteOldTasks(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30))
  }

  suspend fun clearTaskHistory() {
    bilibiliDao.deleteTaskHistory()
  }

  private suspend fun ensureSource(part: BilibiliPart): Long {
    bilibiliDao.sourceByKey(part.bvid, part.cid)?.let { existing ->
      bilibiliDao.updateSource(
        existing.copy(
          page = part.page,
          videoTitle = part.videoTitle,
          partTitle = part.partTitle,
          uploader = part.uploader,
          coverUrl = part.coverUrl,
          durationSeconds = part.durationSeconds
        )
      )
      return existing.id
    }
    val source = BilibiliSource(
      bvid = part.bvid,
      cid = part.cid,
      page = part.page,
      videoTitle = part.videoTitle,
      partTitle = part.partTitle,
      uploader = part.uploader,
      coverUrl = part.coverUrl,
      durationSeconds = part.durationSeconds
    )
    val inserted = bilibiliDao.insertSource(source)
    return if (inserted != -1L) inserted else
      bilibiliDao.sourceByKey(part.bvid, part.cid)?.id ?: error("Failed to save Bilibili source")
  }

  private suspend fun enqueue(items: List<BilibiliImportItem>, wifiOnly: Boolean) {
    enqueuePending(items.map { BilibiliPendingWork(it.taskId, it.sourceId, wifiOnly) })
  }

  private suspend fun rebuildQueue() {
    val manager = WorkManager.getInstance(context)
    withContext(Dispatchers.IO) {
      manager.cancelUniqueWork(WORK_QUEUE).result.get()
    }
    val now = System.currentTimeMillis()
    bilibiliDao.clearCanceledWorkIds(now)
    bilibiliDao.resetActiveItems(now)
    bilibiliDao.resetRunningTasks(now)
    enqueuePending(bilibiliDao.pendingWork())
  }

  private suspend fun enqueuePending(items: List<BilibiliPendingWork>) {
    if (items.isEmpty()) return
    val requests = items.map { item ->
      val constraints = Constraints.Builder()
        // Android's CONNECTED/UNMETERED constraints require a VALIDATED network. Bilibili can
        // still be reachable when captive-portal probes are blocked, so enforce Wi-Fi policy in
        // the Worker and let actual I/O determine reachability.
        .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
        .build()
      OneTimeWorkRequestBuilder<BilibiliImportWorker>()
        .setInputData(
          Data.Builder().putString(BilibiliImportWorker.KEY_TASK_ID, item.taskId)
            .putLong(BilibiliImportWorker.KEY_SOURCE_ID, item.sourceId).build()
        )
        .setConstraints(constraints)
        .setBackoffCriteria(
          if (item.wifiOnly) BackoffPolicy.LINEAR else BackoffPolicy.EXPONENTIAL,
          10,
          TimeUnit.SECONDS
        )
        .addTag("bilibili-task-${item.taskId}")
        .build()
    }
    requests.forEachIndexed { index, request ->
      bilibiliDao.setWorkId(
        items[index].taskId,
        items[index].sourceId,
        request.id.toString(),
        System.currentTimeMillis()
      )
    }
    val manager = WorkManager.getInstance(context)
    var continuation = manager.beginUniqueWork(
      WORK_QUEUE,
      ExistingWorkPolicy.APPEND_OR_REPLACE,
      requests.first()
    )
    requests.drop(1).forEach { continuation = continuation.then(it) }
    continuation.enqueue()
  }

  companion object {
    const val WORK_QUEUE = "bilibili-import-queue"
    const val DEFAULT_PLAYLIST = "Bilibili Music"
  }
}
