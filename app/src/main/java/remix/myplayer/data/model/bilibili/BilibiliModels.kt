package remix.myplayer.data.model.bilibili

data class BilibiliVideoTarget(
  val bvid: String? = null,
  val aid: Long? = null,
  val page: Int? = null
)

sealed interface BilibiliTarget {
  data class Video(val value: BilibiliVideoTarget) : BilibiliTarget
  data class User(val mid: Long) : BilibiliTarget
}

data class BilibiliPart(
  val bvid: String,
  val cid: Long,
  val page: Int,
  val videoTitle: String,
  val partTitle: String,
  val uploader: String,
  val coverUrl: String,
  val durationSeconds: Long
)

data class BilibiliVideo(
  val bvid: String,
  val title: String,
  val uploader: String,
  val coverUrl: String,
  val parts: List<BilibiliPart>
)

data class BilibiliFavoriteFolder(
  val id: Long,
  val mid: Long,
  val title: String,
  val mediaCount: Int
)

data class BilibiliFavoriteResource(
  val bvid: String,
  val title: String
)

data class BilibiliAudioStream(
  val url: String,
  val backupUrls: List<String>,
  val bandwidth: Long,
  val mimeType: String,
  val codecs: String
)

data class BilibiliProgressiveStream(
  val urls: List<String>,
  val size: Long
)

class BilibiliException(
  message: String,
  val code: Int? = null,
  cause: Throwable? = null
) : Exception(message, cause)
