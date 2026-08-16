package remix.myplayer.data.db.room.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

@Entity(
  tableName = "BilibiliSource",
  indices = [Index(value = ["bvid", "cid"], unique = true)]
)
data class BilibiliSource(
  @androidx.room.PrimaryKey(autoGenerate = true) val id: Long = 0,
  val bvid: String,
  val cid: Long,
  val page: Int,
  val videoTitle: String,
  val partTitle: String,
  val uploader: String,
  val coverUrl: String,
  val durationSeconds: Long,
  val mediaStoreId: Long? = null,
  val contentUri: String? = null,
  val filePath: String? = null,
  val completedAt: Long? = null
)

@Entity(tableName = "BilibiliImportTask")
data class BilibiliImportTask(
  @androidx.room.PrimaryKey val id: String,
  val playlistId: Long,
  val playlistName: String,
  val sourceType: String,
  val favoriteId: Long? = null,
  val wifiOnly: Boolean,
  val state: String,
  val createdAt: Long,
  val updatedAt: Long
)

@Entity(
  tableName = "BilibiliImportItem",
  primaryKeys = ["taskId", "sourceId"],
  foreignKeys = [
    ForeignKey(
      entity = BilibiliImportTask::class,
      parentColumns = ["id"],
      childColumns = ["taskId"],
      onDelete = ForeignKey.CASCADE
    ),
    ForeignKey(
      entity = BilibiliSource::class,
      parentColumns = ["id"],
      childColumns = ["sourceId"]
    )
  ],
  indices = [Index("taskId"), Index("sourceId")]
)
data class BilibiliImportItem(
  val taskId: String,
  val sourceId: Long,
  val workId: String? = null,
  val state: String,
  val downloadedBytes: Long = 0,
  val totalBytes: Long = 0,
  val retryCount: Int = 0,
  val error: String? = null,
  val createdAt: Long,
  val updatedAt: Long
)

@Entity(
  tableName = "BilibiliCollectionLink",
  foreignKeys = [
    ForeignKey(
      entity = PlayList::class,
      parentColumns = ["id"],
      childColumns = ["playlistId"],
      onDelete = ForeignKey.CASCADE
    )
  ],
  indices = [Index("playlistId")]
)
data class BilibiliCollectionLink(
  @androidx.room.PrimaryKey val favoriteId: Long,
  val mid: Long,
  val remoteTitle: String,
  val playlistId: Long,
  val lastCheckedAt: Long
)

object BilibiliTaskState {
  const val QUEUED = "queued"
  const val RUNNING = "running"
  const val COMPLETED = "completed"
  const val PARTIAL = "partial"
  const val CANCELED = "canceled"
}

object BilibiliItemState {
  const val QUEUED = "queued"
  const val RESOLVING = "resolving"
  const val DOWNLOADING = "downloading"
  const val FINALIZING = "finalizing"
  const val COMPLETED = "completed"
  const val REUSED = "reused"
  const val FAILED = "failed"
  const val CANCELED = "canceled"
}
