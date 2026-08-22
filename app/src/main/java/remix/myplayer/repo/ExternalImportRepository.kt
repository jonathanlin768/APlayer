package remix.myplayer.repo

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import remix.myplayer.data.db.room.dao.ExternalImportDao
import remix.myplayer.data.db.room.dao.ExternalPendingWork
import remix.myplayer.data.db.room.dao.PlayListDao
import remix.myplayer.data.db.room.entity.ExternalImportItem
import remix.myplayer.data.db.room.entity.ExternalImportSource
import remix.myplayer.data.db.room.entity.ExternalImportTask
import remix.myplayer.data.db.room.entity.ExternalItemState
import remix.myplayer.data.db.room.entity.ExternalTaskState
import remix.myplayer.data.db.room.entity.PlayList
import remix.myplayer.data.model.external.ExternalImportDescriptor
import remix.myplayer.data.model.external.ExternalSourceKey
import remix.myplayer.misc.external.ExternalImportWorker
import java.util.Date
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ExternalImportRepository @Inject constructor(
  @ApplicationContext private val context: Context,
  private val dao: ExternalImportDao,
  private val playListDao: PlayListDao
) {
  fun observeTasks(platform: String): Flow<List<ExternalImportTask>> = dao.observeTasks(platform)
  fun observeItems(taskId: String): Flow<List<ExternalImportItem>> = dao.observeItems(taskId)
  fun observeAllItems(): Flow<List<ExternalImportItem>> = dao.observeAllItems()
  fun observeAllItems(platform: String): Flow<List<ExternalImportItem>> = dao.observeAllItems(platform)
  fun observeSources(platform: String): Flow<List<ExternalImportSource>> = dao.observeSources(platform)

  suspend fun createTask(
    platform: String,
    descriptors: List<ExternalImportDescriptor>,
    playlistName: String,
    wifiOnly: Boolean,
    sourceType: String,
    remoteCollectionId: String? = null
  ): String {
    require(descriptors.isNotEmpty())
    require(descriptors.all { it.key.platform == platform })
    cleanupOldTasks()
    val now = System.currentTimeMillis()
    val playlist = playListDao.selectByName(playlistName) ?: run {
      val id = playListDao.insert(PlayList(0, playlistName, ArrayList(), Date().time))
      playListDao.selectById(id) ?: error("Failed to create playlist")
    }
    val taskId = UUID.randomUUID().toString()
    dao.insertTask(
      ExternalImportTask(
        id = taskId,
        platform = platform,
        playlistId = playlist.id,
        playlistName = playlist.name,
        sourceType = sourceType,
        remoteCollectionId = remoteCollectionId,
        wifiOnly = wifiOnly,
        state = ExternalTaskState.QUEUED,
        createdAt = now,
        updatedAt = now
      )
    )
    val items = descriptors.distinctBy { it.key }.mapIndexed { index, descriptor ->
      ExternalImportItem(
        taskId = taskId,
        sourceId = ensureSource(descriptor),
        state = ExternalItemState.QUEUED,
        createdAt = now + index,
        updatedAt = now
      )
    }
    dao.insertItems(items)
    enqueue(items, wifiOnly)
    return taskId
  }

  suspend fun ensureSource(descriptor: ExternalImportDescriptor): Long {
    val key = descriptor.key
    dao.sourceByKey(key.platform, key.remoteItemId, key.remotePartId, key.variant)?.let { existing ->
      dao.updateSource(
        existing.copy(
          canonicalUrl = descriptor.canonicalUrl,
          title = descriptor.title,
          album = descriptor.album,
          artist = descriptor.artist,
          artworkUrl = descriptor.artworkUrl,
          artworkCachePath = descriptor.artworkCachePath,
          durationSeconds = descriptor.durationSeconds,
          trackNumber = descriptor.trackNumber
        )
      )
      return existing.id
    }
    val inserted = dao.insertSource(
      ExternalImportSource(
        platform = key.platform,
        remoteItemId = key.remoteItemId,
        remotePartId = key.remotePartId,
        variant = key.variant,
        canonicalUrl = descriptor.canonicalUrl,
        title = descriptor.title,
        album = descriptor.album,
        artist = descriptor.artist,
        artworkUrl = descriptor.artworkUrl,
        artworkCachePath = descriptor.artworkCachePath,
        durationSeconds = descriptor.durationSeconds,
        trackNumber = descriptor.trackNumber
      )
    )
    return if (inserted != -1L) inserted else
      dao.sourceByKey(key.platform, key.remoteItemId, key.remotePartId, key.variant)?.id
        ?: error("Failed to save external source")
  }

  suspend fun source(key: ExternalSourceKey): ExternalImportSource? =
    dao.sourceByKey(key.platform, key.remoteItemId, key.remotePartId, key.variant)

  suspend fun retryFailed(taskId: String) {
    val task = dao.task(taskId) ?: return
    val now = System.currentTimeMillis()
    val retry = dao.items(taskId).filter { it.state == ExternalItemState.FAILED }.map {
      it.copy(
        workId = null,
        state = ExternalItemState.QUEUED,
        downloadedBytes = 0,
        totalBytes = 0,
        retryCount = 0,
        failureCode = null,
        error = null,
        updatedAt = now
      )
    }
    if (retry.isEmpty()) return
    dao.insertItems(retry)
    dao.updateTask(task.copy(state = ExternalTaskState.QUEUED, updatedAt = now))
    enqueue(retry, task.wifiOnly)
  }

  suspend fun cancelTask(taskId: String) {
    val task = dao.task(taskId) ?: return
    val now = System.currentTimeMillis()
    dao.updateTask(task.copy(state = ExternalTaskState.CANCELED, updatedAt = now))
    dao.cancelActiveItems(taskId, now)
    rebuildQueue()
  }

  suspend fun repairQueue() = queueMutex.withLock {
    if (!legacyHandOffDone) {
      withContext(Dispatchers.IO) {
        WorkManager.getInstance(context).cancelUniqueWork(LEGACY_BILIBILI_QUEUE).result.get()
      }
      legacyHandOffDone = true
    }
    val now = System.currentTimeMillis()
    val canceledItems = dao.repairCanceledItems(now)
    val staleWorkIds = dao.clearCanceledWorkIds(now)
    val waitingWithoutActiveWorker = dao.activeItemCount() == 0 && dao.queuedItemCount() > 0
    if (canceledItems + staleWorkIds > 0 || waitingWithoutActiveWorker) rebuildQueue()
  }

  suspend fun cleanupOldTasks() {
    dao.deleteOldTasks(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30))
  }

  suspend fun clearTaskHistory(platform: String) {
    dao.deleteTaskHistory(platform)
  }

  private suspend fun enqueue(items: List<ExternalImportItem>, wifiOnly: Boolean) {
    enqueuePending(items.map { ExternalPendingWork(it.taskId, it.sourceId, wifiOnly) })
  }

  private suspend fun rebuildQueue() {
    val manager = WorkManager.getInstance(context)
    withContext(Dispatchers.IO) {
      manager.cancelUniqueWork(LEGACY_BILIBILI_QUEUE).result.get()
      manager.cancelUniqueWork(WORK_QUEUE).result.get()
    }
    val now = System.currentTimeMillis()
    dao.clearCanceledWorkIds(now)
    dao.resetActiveItems(now)
    dao.resetRunningTasks(now)
    enqueuePending(dao.pendingWork())
  }

  private suspend fun enqueuePending(items: List<ExternalPendingWork>) {
    if (items.isEmpty()) return
    val requests = items.map { item ->
      OneTimeWorkRequestBuilder<ExternalImportWorker>()
        .setInputData(
          Data.Builder().putString(ExternalImportWorker.KEY_TASK_ID, item.taskId)
            .putLong(ExternalImportWorker.KEY_SOURCE_ID, item.sourceId).build()
        )
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.NOT_REQUIRED).build())
        .setBackoffCriteria(
          if (item.wifiOnly) BackoffPolicy.LINEAR else BackoffPolicy.EXPONENTIAL,
          10,
          TimeUnit.SECONDS
        )
        .addTag("external-import-task-${item.taskId}")
        .build()
    }
    requests.forEachIndexed { index, request ->
      dao.setWorkId(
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
    const val WORK_QUEUE = "external-import-queue"
    const val LEGACY_BILIBILI_QUEUE = "bilibili-import-queue"
    private val queueMutex = Mutex()
    @Volatile private var legacyHandOffDone = false
  }
}
