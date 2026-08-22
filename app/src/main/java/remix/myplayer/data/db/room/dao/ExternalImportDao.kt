package remix.myplayer.data.db.room.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import remix.myplayer.data.db.room.entity.BilibiliCollectionLink
import remix.myplayer.data.db.room.entity.ExternalImportItem
import remix.myplayer.data.db.room.entity.ExternalImportSource
import remix.myplayer.data.db.room.entity.ExternalImportTask

data class ExternalPendingWork(
  val taskId: String,
  val sourceId: Long,
  val wifiOnly: Boolean
)

@Dao
interface ExternalImportDao {
  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertSource(source: ExternalImportSource): Long

  @Query("SELECT * FROM ExternalImportSource WHERE platform = :platform AND remoteItemId = :remoteItemId AND remotePartId = :remotePartId AND variant = :variant LIMIT 1")
  suspend fun sourceByKey(
    platform: String,
    remoteItemId: String,
    remotePartId: String,
    variant: String
  ): ExternalImportSource?

  @Query("SELECT * FROM ExternalImportSource WHERE id = :id LIMIT 1")
  suspend fun source(id: Long): ExternalImportSource?

  @Update
  suspend fun updateSource(source: ExternalImportSource): Int

  @Insert(onConflict = OnConflictStrategy.ABORT)
  suspend fun insertTask(task: ExternalImportTask)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertItems(items: List<ExternalImportItem>)

  @Query("SELECT * FROM ExternalImportTask ORDER BY createdAt DESC")
  fun observeTasks(): Flow<List<ExternalImportTask>>

  @Query("SELECT * FROM ExternalImportTask WHERE platform = :platform ORDER BY createdAt DESC")
  fun observeTasks(platform: String): Flow<List<ExternalImportTask>>

  @Query("SELECT * FROM ExternalImportItem WHERE taskId = :taskId ORDER BY createdAt, sourceId")
  fun observeItems(taskId: String): Flow<List<ExternalImportItem>>

  @Query("SELECT * FROM ExternalImportItem ORDER BY createdAt, sourceId")
  fun observeAllItems(): Flow<List<ExternalImportItem>>

  @Query("SELECT item.* FROM ExternalImportItem AS item INNER JOIN ExternalImportSource AS source ON source.id = item.sourceId WHERE source.platform = :platform ORDER BY item.createdAt, item.sourceId")
  fun observeAllItems(platform: String): Flow<List<ExternalImportItem>>

  @Query("SELECT * FROM ExternalImportSource")
  fun observeSources(): Flow<List<ExternalImportSource>>

  @Query("SELECT * FROM ExternalImportSource WHERE platform = :platform")
  fun observeSources(platform: String): Flow<List<ExternalImportSource>>

  @Query("SELECT * FROM ExternalImportItem WHERE taskId = :taskId ORDER BY createdAt, sourceId")
  suspend fun items(taskId: String): List<ExternalImportItem>

  @Query("SELECT * FROM ExternalImportTask WHERE id = :id LIMIT 1")
  suspend fun task(id: String): ExternalImportTask?

  @Query("SELECT * FROM ExternalImportItem WHERE taskId = :taskId AND sourceId = :sourceId LIMIT 1")
  suspend fun item(taskId: String, sourceId: Long): ExternalImportItem?

  @Update
  suspend fun updateTask(task: ExternalImportTask): Int

  @Update
  suspend fun updateItem(item: ExternalImportItem): Int

  @Query("UPDATE ExternalImportItem SET workId = :workId, updatedAt = :updatedAt WHERE taskId = :taskId AND sourceId = :sourceId")
  suspend fun setWorkId(taskId: String, sourceId: Long, workId: String, updatedAt: Long)

  @Query("UPDATE ExternalImportItem SET state = :state, downloadedBytes = :downloaded, totalBytes = :total, retryCount = :retryCount, failureCode = :failureCode, error = :error, updatedAt = :updatedAt WHERE taskId = :taskId AND sourceId = :sourceId")
  suspend fun updateItemState(
    taskId: String,
    sourceId: Long,
    state: String,
    downloaded: Long,
    total: Long,
    retryCount: Int,
    failureCode: String?,
    error: String?,
    updatedAt: Long
  )

  @Query("UPDATE ExternalImportItem SET state = 'canceled', updatedAt = :updatedAt WHERE taskId = :taskId AND state IN ('queued', 'resolving', 'downloading', 'extracting', 'tagging', 'finalizing')")
  suspend fun cancelActiveItems(taskId: String, updatedAt: Long): Int

  @Query("UPDATE ExternalImportItem SET state = 'canceled', updatedAt = :updatedAt WHERE taskId IN (SELECT id FROM ExternalImportTask WHERE state = 'canceled') AND state IN ('queued', 'resolving', 'downloading', 'extracting', 'tagging', 'finalizing')")
  suspend fun repairCanceledItems(updatedAt: Long): Int

  @Query("UPDATE ExternalImportItem SET workId = NULL, updatedAt = :updatedAt WHERE taskId IN (SELECT id FROM ExternalImportTask WHERE state = 'canceled') AND workId IS NOT NULL")
  suspend fun clearCanceledWorkIds(updatedAt: Long): Int

  @Query("UPDATE ExternalImportItem SET state = 'queued', workId = NULL, updatedAt = :updatedAt WHERE taskId IN (SELECT id FROM ExternalImportTask WHERE state IN ('queued', 'running')) AND state IN ('queued', 'resolving', 'downloading', 'extracting', 'tagging', 'finalizing')")
  suspend fun resetActiveItems(updatedAt: Long): Int

  @Query("UPDATE ExternalImportTask SET state = 'queued', updatedAt = :updatedAt WHERE state = 'running'")
  suspend fun resetRunningTasks(updatedAt: Long): Int

  @Query("SELECT item.taskId AS taskId, item.sourceId AS sourceId, task.wifiOnly AS wifiOnly FROM ExternalImportItem AS item INNER JOIN ExternalImportTask AS task ON task.id = item.taskId WHERE task.state IN ('queued', 'running') AND item.state IN ('queued', 'resolving', 'downloading', 'extracting', 'tagging', 'finalizing') ORDER BY item.createdAt, item.sourceId")
  suspend fun pendingWork(): List<ExternalPendingWork>

  @Query("SELECT COUNT(*) FROM ExternalImportItem WHERE state IN ('resolving', 'downloading', 'extracting', 'tagging', 'finalizing')")
  suspend fun activeItemCount(): Int

  @Query("SELECT COUNT(*) FROM ExternalImportItem WHERE state = 'queued' AND taskId IN (SELECT id FROM ExternalImportTask WHERE state IN ('queued', 'running'))")
  suspend fun queuedItemCount(): Int

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertCollectionLink(link: BilibiliCollectionLink)

  @Query("SELECT * FROM BilibiliCollectionLink ORDER BY lastCheckedAt DESC")
  fun observeCollectionLinks(): Flow<List<BilibiliCollectionLink>>

  @Query("SELECT * FROM BilibiliCollectionLink WHERE favoriteId = :favoriteId LIMIT 1")
  suspend fun collectionLink(favoriteId: Long): BilibiliCollectionLink?

  @Query("DELETE FROM ExternalImportTask WHERE state IN ('completed', 'partial', 'canceled') AND updatedAt < :cutoff")
  suspend fun deleteOldTasks(cutoff: Long): Int

  @Query("DELETE FROM ExternalImportTask WHERE state IN ('completed', 'partial', 'canceled') AND (:platform IS NULL OR platform = :platform)")
  suspend fun deleteTaskHistory(platform: String? = null): Int
}
