package remix.myplayer.request.douyin

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import remix.myplayer.data.model.douyin.DouyinException
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DouyinClient @Inject constructor() {
  private val client = OkHttpClient.Builder()
    .followRedirects(false)
    .connectTimeout(20, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .build()

  suspend fun parseTarget(text: String): String = withContext(Dispatchers.IO) {
    val target = DouyinInputParser.parse(text)
    target.awemeId ?: resolveShortLink(target.shortUrl!!)
  }

  private fun resolveShortLink(value: String): String {
    var current = value.toHttpUrl()
    repeat(MAX_REDIRECTS + 1) { hop ->
      if (current.scheme != "https" ||
        !(DouyinInputParser.isShortHost(current.host) || DouyinInputParser.isLandingHost(current.host))) {
        throw DouyinException("Blocked redirect outside Douyin")
      }
      client.newCall(
        Request.Builder().url(current)
          .header("User-Agent", USER_AGENT)
          .build()
      ).execute().use { response ->
        if (!response.isRedirect) {
          if (!response.isSuccessful) {
            throw DouyinException(
              "Douyin short link failed: HTTP ${response.code}",
              retryable = response.code == 429 || response.code >= 500
            )
          }
          return DouyinInputParser.parseUrl(current).awemeId!!
        }
        if (hop == MAX_REDIRECTS) throw DouyinException("Too many Douyin redirects")
        val location = response.header("Location") ?: throw IOException("Redirect without Location")
        val next = current.resolve(location) ?: throw DouyinException("Invalid Douyin redirect")
        if (next.scheme != "https" ||
          !(DouyinInputParser.isShortHost(next.host) || DouyinInputParser.isLandingHost(next.host))) {
          throw DouyinException("Blocked redirect outside Douyin")
        }
        current = next
      }
    }
    throw DouyinException("Too many Douyin redirects")
  }

  companion object {
    const val USER_AGENT =
      "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"
    const val MAX_REDIRECTS = 5
  }
}
