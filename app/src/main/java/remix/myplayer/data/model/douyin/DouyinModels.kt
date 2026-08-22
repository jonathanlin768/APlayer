package remix.myplayer.data.model.douyin

import kotlinx.serialization.Serializable

data class DouyinTarget(val awemeId: String?, val shortUrl: String?) {
  val isShort: Boolean get() = shortUrl != null
}

@Serializable
data class DouyinMediaUrl(
  val url: String,
  val contentLength: Long = 0
)

@Serializable
data class DouyinResolvedVideo(
  val awemeId: String,
  val description: String,
  val author: String,
  val durationSeconds: Long,
  val artworkUrl: String? = null,
  val audioUrls: List<DouyinMediaUrl>,
  val videoUrls: List<DouyinMediaUrl>,
  val isPrivate: Boolean = false,
  val isPaid: Boolean = false,
  val isImagePost: Boolean = false,
  val isLive: Boolean = false,
  val resolvedAt: Long = System.currentTimeMillis()
) {
  val canonicalUrl: String get() = "https://www.douyin.com/video/$awemeId"
}

class DouyinException(
  message: String,
  val failureCode: String? = null,
  val retryable: Boolean = false,
  cause: Throwable? = null
) : Exception(message, cause)
