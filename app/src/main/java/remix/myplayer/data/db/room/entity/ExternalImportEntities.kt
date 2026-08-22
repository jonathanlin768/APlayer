package remix.myplayer.data.db.room.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

@Entity(
  tableName = "ExternalImportSource",
  indices = [
    Index(
      value = ["platform", "remoteItemId", "remotePartId", "variant"],
      unique = true
    )
  ]
)
data class ExternalImportSource(
  @androidx.room.PrimaryKey(autoGenerate = true) val id: Long = 0,
  val platform: String,
  val remoteItemId: String,
  val remotePartId: String,
  val variant: String,
  val canonicalUrl: String,
  val title: String,
  val album: String,
  val artist: String,
  val artworkUrl: String? = null,
  val artworkCachePath: String? = null,
  val durationSeconds: Long,
  val trackNumber: Int = 0,
  val mediaStoreId: Long? = null,
  val contentUri: String? = null,
  val filePath: String? = null,
  val completedAt: Long? = null
) {
  // Compatibility accessors keep the Bilibili UI and collection feature focused on its own
  // vocabulary while the persisted task pipeline is shared by every external provider.
  val bvid: String get() = remoteItemId
  val cid: Long get() = remotePartId.toLongOrNull() ?: 0L
  val page: Int get() = trackNumber
  val videoTitle: String get() = album
  val partTitle: String get() = title
  val uploader: String get() = artist
  val coverUrl: String get() = artworkUrl.orEmpty()
}

@Entity(tableName = "ExternalImportTask", indices = [Index("platform")])
data class ExternalImportTask(
  @androidx.room.PrimaryKey val id: String,
  val platform: String,
  val playlistId: Long,
  val playlistName: String,
  val sourceType: String,
  val remoteCollectionId: String? = null,
  val wifiOnly: Boolean,
  val state: String,
  val createdAt: Long,
  val updatedAt: Long
)

@Entity(
  tableName = "ExternalImportItem",
  primaryKeys = ["taskId", "sourceId"],
  foreignKeys = [
    ForeignKey(
      entity = ExternalImportTask::class,
      parentColumns = ["id"],
      childColumns = ["taskId"],
      onDelete = ForeignKey.CASCADE
    ),
    ForeignKey(
      entity = ExternalImportSource::class,
      parentColumns = ["id"],
      childColumns = ["sourceId"]
    )
  ],
  indices = [Index("taskId"), Index("sourceId")]
)
data class ExternalImportItem(
  val taskId: String,
  val sourceId: Long,
  val workId: String? = null,
  val state: String,
  val downloadedBytes: Long = 0,
  val totalBytes: Long = 0,
  val retryCount: Int = 0,
  val failureCode: String? = null,
  val error: String? = null,
  val createdAt: Long,
  val updatedAt: Long
)

object ExternalImportPlatform {
  const val BILIBILI = "bilibili"
  const val DOUYIN = "douyin"
}

object ExternalImportVariant {
  const val FULL_AUDIO = "full_audio"
  const val FULL_MIX = "full_mix"
}

object ExternalTaskState {
  const val QUEUED = "queued"
  const val RUNNING = "running"
  const val COMPLETED = "completed"
  const val PARTIAL = "partial"
  const val CANCELED = "canceled"
}

object ExternalItemState {
  const val QUEUED = "queued"
  const val RESOLVING = "resolving"
  const val DOWNLOADING = "downloading"
  const val EXTRACTING = "extracting"
  const val TAGGING = "tagging"
  const val COMPLETED = "completed"
  const val REUSED = "reused"
  const val FAILED = "failed"
  const val CANCELED = "canceled"
}

object ExternalImportFailure {
  const val INVALID_INPUT = "invalid_input"
  const val PAID_CONTENT = "paid_content"
  const val PRIVATE_OR_UNAVAILABLE = "private_or_unavailable"
  const val NO_AUDIO_TRACK = "no_audio_track"
  const val ENCRYPTED_MEDIA = "encrypted_media"
  const val UNSUPPORTED_MEDIA_TYPE = "unsupported_media_type"
  const val UNSUPPORTED_AUDIO_CODEC = "unsupported_audio_codec"
  const val WEBVIEW_UNSUPPORTED = "webview_unsupported"
  const val VERIFICATION_REQUIRED = "verification_required"
  const val RESOLUTION_EXPIRED = "resolution_expired"
  const val TEMPORARY_PARSE_FAILURE = "temporary_parse_failure"
  const val NETWORK = "network"
  const val STORAGE = "storage"
}
