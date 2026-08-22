package remix.myplayer.data.db.room.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

typealias BilibiliSource = ExternalImportSource
typealias BilibiliImportTask = ExternalImportTask
typealias BilibiliImportItem = ExternalImportItem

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
  const val QUEUED = ExternalTaskState.QUEUED
  const val RUNNING = ExternalTaskState.RUNNING
  const val COMPLETED = ExternalTaskState.COMPLETED
  const val PARTIAL = ExternalTaskState.PARTIAL
  const val CANCELED = ExternalTaskState.CANCELED
}

object BilibiliItemState {
  const val QUEUED = ExternalItemState.QUEUED
  const val RESOLVING = ExternalItemState.RESOLVING
  const val DOWNLOADING = ExternalItemState.DOWNLOADING
  const val FINALIZING = ExternalItemState.TAGGING
  const val COMPLETED = ExternalItemState.COMPLETED
  const val REUSED = ExternalItemState.REUSED
  const val FAILED = ExternalItemState.FAILED
  const val CANCELED = ExternalItemState.CANCELED
}
