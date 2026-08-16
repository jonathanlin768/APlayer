package remix.myplayer.data.db.room.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import remix.myplayer.data.db.room.entity.BilibiliCollectionLink
import remix.myplayer.data.db.room.entity.BilibiliImportItem
import remix.myplayer.data.db.room.entity.BilibiliImportTask
import remix.myplayer.data.db.room.entity.BilibiliSource

data class BilibiliPendingWork(
  val taskId: String,
  val sourceId: Long,
  val wifiOnly: Boolean
)

@Dao
interface BilibiliDao {
  @Insert(onConflict = OnConflictStrategy.IGNORE)
  suspend fun insertSource(source: BilibiliSource): Long

  @Query("SELECT * FROM BilibiliSource WHERE bvid = :bvid AND cid = :cid LIMIT 1")
  suspend fun sourceByKey(bvid: String, cid: Long): BilibiliSource?

  @Query("SELECT * FROM BilibiliSource WHERE id = :id LIMIT 1")
  suspend fun source(id: Long): BilibiliSource?

  @Update
  suspend fun updateSource(source: BilibiliSource): Int

  @Insert(onConflict = OnConflictStrategy.ABORT)
  suspend fun insertTask(task: BilibiliImportTask)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun insertItems(items: List<BilibiliImportItem>)

  @Query("SELECT * FROM BilibiliImportTask ORDER BY createdAt DESC")
  fun observeTasks(): Flow<List<BilibiliImportTask>>

  @Query("SELECT * FROM BilibiliImportItem WHERE taskId = :taskId ORDER BY createdAt, sourceId")
  fun observeItems(taskId: String): Flow<List<BilibiliImportItem>>

  @Query("SELECT * FROM BilibiliImportItem ORDER BY createdAt, sourceId")
  fun observeAllItems(): Flow<List<BilibiliImportItem>>

  @Query("SELECT * FROM BilibiliSource")
  fun observeSources(): Flow<List<BilibiliSource>>

  @Query("SELECT * FROM BilibiliImportItem WHERE taskId = :taskId ORDER BY createdAt, sourceId")
  suspend fun items(taskId: String): List<BilibiliImportItem>

  @Query("SELECT * FROM BilibiliImportTask WHERE id = :id LIMIT 1")
  suspend fun task(id: String): BilibiliImportTask?

  @Query("SELECT * FROM BilibiliImportItem WHERE taskId = :taskId AND sourceId = :sourceId LIMIT 1")
  suspend fun item(taskId: String, sourceId: Long): BilibiliImportItem?

  @Update
  suspend fun updateTask(task: BilibiliImportTask): Int

  @Update
  suspend fun updateItem(item: BilibiliImportItem): Int

  @Query("UPDATE BilibiliImportItem SET workId = :workId, updatedAt = :updatedAt WHERE taskId = :taskId AND sourceId = :sourceId")
  suspend fun setWorkId(taskId: String, sourceId: Long, workId: String, updatedAt: Long)

  @Query("UPDATE BilibiliImportItem SET state = :state, downloadedBytes = :downloaded, totalBytes = :total, retryCount = :retryCount, error = :error, updatedAt = :updatedAt WHERE taskId = :taskId AND sourceId = :sourceId")
  suspend fun updateItemState(
    taskId: String,
    sourceId: Long,
    state: String,
    downloaded: Long,
    total: Long,
    retryCount: Int,
    error: String?,
    updatedAt: Long
  )

  @Query("UPDATE BilibiliImportItem SET state = 'canceled', updatedAt = :updatedAt WHERE taskId = :taskId AND state IN ('queued', 'resolving', 'downloading', 'finalizing')")
  suspend fun cancelActiveItems(taskId: String, updatedAt: Long): Int

  @Query("UPDATE BilibiliImportItem SET state = 'canceled', updatedAt = :updatedAt WHERE taskId IN (SELECT id FROM BilibiliImportTask WHERE state = 'canceled') AND state IN ('queued', 'resolving', 'downloading', 'finalizing')")
  suspend fun repairCanceledItems(updatedAt: Long): Int

  @Query("UPDATE BilibiliImportItem SET workId = NULL, updatedAt = :updatedAt WHERE taskId IN (SELECT id FROM BilibiliImportTask WHERE state = 'canceled') AND workId IS NOT NULL")
  suspend fun clearCanceledWorkIds(updatedAt: Long): Int

  @Query("UPDATE BilibiliImportItem SET state = 'queued', workId = NULL, updatedAt = :updatedAt WHERE taskId IN (SELECT id FROM BilibiliImportTask WHERE state IN ('queued', 'running')) AND state IN ('queued', 'resolving', 'downloading', 'finalizing')")
  suspend fun resetActiveItems(updatedAt: Long): Int

  @Query("UPDATE BilibiliImportTask SET state = 'queued', updatedAt = :updatedAt WHERE state = 'running'")
  suspend fun resetRunningTasks(updatedAt: Long): Int

  @Query("SELECT item.taskId AS taskId, item.sourceId AS sourceId, task.wifiOnly AS wifiOnly FROM BilibiliImportItem AS item INNER JOIN BilibiliImportTask AS task ON task.id = item.taskId WHERE task.state IN ('queued', 'running') AND item.state IN ('queued', 'resolving', 'downloading', 'finalizing') ORDER BY item.createdAt, item.sourceId")
  suspend fun pendingWork(): List<BilibiliPendingWork>

  @Query("SELECT COUNT(*) FROM BilibiliImportItem WHERE state IN ('resolving', 'downloading', 'finalizing')")
  suspend fun activeItemCount(): Int

  @Query("SELECT COUNT(*) FROM BilibiliImportItem WHERE state = 'queued' AND taskId IN (SELECT id FROM BilibiliImportTask WHERE state IN ('queued', 'running'))")
  suspend fun queuedItemCount(): Int

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsertCollectionLink(link: BilibiliCollectionLink)

  @Query("SELECT * FROM BilibiliCollectionLink ORDER BY lastCheckedAt DESC")
  fun observeCollectionLinks(): Flow<List<BilibiliCollectionLink>>

  @Query("SELECT * FROM BilibiliCollectionLink WHERE favoriteId = :favoriteId LIMIT 1")
  suspend fun collectionLink(favoriteId: Long): BilibiliCollectionLink?

  @Query("DELETE FROM BilibiliImportTask WHERE state IN ('completed', 'partial', 'canceled') AND updatedAt < :cutoff")
  suspend fun deleteOldTasks(cutoff: Long): Int

  @Query("DELETE FROM BilibiliImportTask WHERE state IN ('completed', 'partial', 'canceled')")
  suspend fun deleteTaskHistory(): Int
}
