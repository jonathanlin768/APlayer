package remix.myplayer.request.douyin

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import remix.myplayer.data.model.douyin.DouyinException
import remix.myplayer.data.model.douyin.DouyinTarget

object DouyinInputParser {
  private val urlPattern = Regex("https?://[^\\s<>\\]）]+", RegexOption.IGNORE_CASE)
  private val numericId = Regex("^[0-9]{10,25}$")

  fun parse(text: String): DouyinTarget {
    val urls = urlPattern.findAll(text).mapNotNull { it.value.trimEnd('.', ',', '，', '。').toHttpUrlOrNull() }
      .toList()
    if (urls.isEmpty()) throw DouyinException("No supported Douyin video link found")
    if (urls.size != 1) throw DouyinException("Only one Douyin video can be imported at a time")
    return parseUrl(urls.single())
  }

  fun parseUrl(url: HttpUrl): DouyinTarget {
    if (url.scheme != "https") throw DouyinException("Only HTTPS Douyin links are allowed")
    val host = url.host.lowercase()
    if (isShortHost(host)) return DouyinTarget(null, url.toString())
    if (!isLandingHost(host)) throw DouyinException("The link is not on an allowed Douyin domain")
    val segments = url.pathSegments.filter { it.isNotBlank() }
    val id = when {
      host == "www.douyin.com" && segments.size >= 2 && segments[0] == "video" -> segments[1]
      host.endsWith(".iesdouyin.com") && segments.size >= 3 &&
        segments[0] == "share" && segments[1] == "video" -> segments[2]
      else -> null
    }
    if (id == null || !numericId.matches(id)) {
      throw DouyinException("The Douyin link does not contain a supported video ID")
    }
    return DouyinTarget(id, null)
  }

  fun isShortHost(host: String): Boolean = host.lowercase() == "v.douyin.com"

  fun isLandingHost(host: String): Boolean {
    val value = host.lowercase()
    return value == "www.douyin.com" || value == "m.iesdouyin.com" ||
      value == "www.iesdouyin.com"
  }
}
