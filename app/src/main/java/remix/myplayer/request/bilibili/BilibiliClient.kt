package remix.myplayer.request.bilibili

import android.net.Network
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import remix.myplayer.data.model.bilibili.BilibiliAudioStream
import remix.myplayer.data.model.bilibili.BilibiliException
import remix.myplayer.data.model.bilibili.BilibiliFavoriteFolder
import remix.myplayer.data.model.bilibili.BilibiliFavoriteResource
import remix.myplayer.data.model.bilibili.BilibiliPart
import remix.myplayer.data.model.bilibili.BilibiliProgressiveStream
import remix.myplayer.data.model.bilibili.BilibiliTarget
import remix.myplayer.data.model.bilibili.BilibiliVideo
import remix.myplayer.data.model.bilibili.BilibiliVideoTarget
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BilibiliClient @Inject constructor() : BilibiliRepository {
  private val json = Json { ignoreUnknownKeys = true }
  private val client = OkHttpClient.Builder()
    .followRedirects(false)
    .connectTimeout(30, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .build()

  suspend fun parseTarget(
    text: String,
    expectUser: Boolean? = null
  ): BilibiliTarget = withContext(Dispatchers.IO) {
    val direct = BilibiliInputParser.parseDirect(text, expectUser)
    val shorts = BilibiliInputParser.findShortUrls(text)
    if ((direct != null && shorts.isNotEmpty()) || shorts.size > 1) {
      throw BilibiliException("Multiple Bilibili targets found")
    }
    direct?.let { return@withContext it }
    val short = shorts.firstOrNull()
      ?: throw BilibiliException("No supported Bilibili link or identifier found")
    val landing = resolveShortLink(short)
    BilibiliInputParser.parseDirect(landing, expectUser)
      ?: throw BilibiliException("The Bilibili short link does not point to a supported target")
  }

  override suspend fun getVideo(target: BilibiliVideoTarget): BilibiliVideo = withContext(Dispatchers.IO) {
    val url = apiUrl("/x/web-interface/view") {
      target.bvid?.let { addQueryParameter("bvid", it) }
      target.aid?.let { addQueryParameter("aid", it.toString()) }
    }
    val data = apiData(url)
    val bvid = data.string("bvid")
    val title = data.string("title")
    val owner = data.obj("owner")
    val uploader = owner.string("name")
    val cover = data.string("pic").replaceFirst("http://", "https://")
    val pages = data.array("pages").map { element ->
      val page = element.jsonObject
      BilibiliPart(
        bvid = bvid,
        cid = page.long("cid"),
        page = page.int("page"),
        videoTitle = title,
        partTitle = page.stringOrNull("part").orEmpty().ifBlank { title },
        uploader = uploader,
        coverUrl = cover,
        durationSeconds = page.longOrNull("duration") ?: 0L
      )
    }
    BilibiliVideo(bvid, title, uploader, cover, pages)
  }

  override suspend fun getPublicFavoriteFolders(mid: Long): List<BilibiliFavoriteFolder> =
    withContext(Dispatchers.IO) {
      val result = mutableListOf<BilibiliFavoriteFolder>()
      var page = 1
      do {
        val data = apiData(
          apiUrl("/x/v3/fav/folder/created/list") {
            addQueryParameter("up_mid", mid.toString())
            addQueryParameter("pn", page.toString())
            addQueryParameter("ps", "20")
            addQueryParameter("platform", "web")
          },
          referer = favoriteListReferer(mid)
        )
        val entries = data.arrayOrEmpty("list")
        entries.forEach { element ->
          result += element.jsonObject.toFavoriteFolder(mid)
        }
        page++
        val hasMore = data.booleanOrFalse("has_more")
      } while (hasMore)

      // The paged endpoint can occasionally return code=0 with an empty list on mobile
      // networks. list-all is used only as a fallback so a risk-control false negative does not
      // look like an unresponsive Parse button.
      if (result.isEmpty()) {
        val fallback = apiData(
          apiUrl("/x/v3/fav/folder/created/list-all") {
            addQueryParameter("up_mid", mid.toString())
            addQueryParameter("platform", "web")
          },
          referer = favoriteListReferer(mid)
        )
        fallback.arrayOrEmpty("list").forEach { element ->
          result += element.jsonObject.toFavoriteFolder(mid)
        }
      }
      result.distinctBy { it.id }
    }

  override suspend fun getFavoriteResources(favoriteId: Long): List<BilibiliFavoriteResource> =
    withContext(Dispatchers.IO) {
      val result = mutableListOf<BilibiliFavoriteResource>()
      var page = 1
      var hasMore: Boolean
      do {
        val data = apiData(apiUrl("/x/v3/fav/resource/list") {
          addQueryParameter("media_id", favoriteId.toString())
          addQueryParameter("pn", page.toString())
          addQueryParameter("ps", "20")
          addQueryParameter("order", "mtime")
          addQueryParameter("type", "0")
          addQueryParameter("platform", "web")
        })
        data.arrayOrEmpty("medias").forEach { element ->
          val media = element.jsonObject
          if ((media.intOrNull("type") ?: 2) == 2) {
            media.stringOrNull("bvid")?.takeIf { it.isNotBlank() }?.let {
              result += BilibiliFavoriteResource(it, media.stringOrNull("title").orEmpty())
            }
          }
        }
        hasMore = data.booleanOrFalse("has_more")
        page++
      } while (hasMore)
      result.distinctBy { it.bvid }
    }

  override suspend fun resolveAudioStream(bvid: String, cid: Long): BilibiliAudioStream =
    resolveAudioStreams(bvid, cid, client).first()

  private suspend fun resolveAudioStreams(
    bvid: String,
    cid: Long,
    httpClient: OkHttpClient
  ): List<BilibiliAudioStream> =
    withContext(Dispatchers.IO) {
      val data = apiData(apiUrl("/x/player/playurl") {
        addQueryParameter("bvid", bvid)
        addQueryParameter("cid", cid.toString())
        addQueryParameter("fnver", "0")
        addQueryParameter("fnval", "16")
        addQueryParameter("fourk", "1")
      }, referer = videoReferer(bvid), httpClient = httpClient)
      val audio = data.objOrNull("dash")?.arrayOrEmpty("audio").orEmpty()
        .map { it.jsonObject }
        .filter { it.stringOrNull("codecs")?.startsWith("mp4a") == true }
        .sortedByDescending { it.longOrNull("bandwidth") ?: 0L }
      if (audio.isEmpty()) throw BilibiliException("No anonymous AAC audio stream is available")
      audio.map {
        BilibiliAudioStream(
          url = it.stringOrNull("baseUrl") ?: it.string("base_url"),
          backupUrls = (it.arrayOrEmpty("backupUrl") + it.arrayOrEmpty("backup_url"))
            .mapNotNull { url -> url.jsonPrimitive.contentOrNull }.distinct(),
          bandwidth = it.longOrNull("bandwidth") ?: 0L,
          mimeType = it.stringOrNull("mimeType") ?: "audio/mp4",
          codecs = it.stringOrNull("codecs") ?: "mp4a.40.2"
        )
      }
    }

  private suspend fun resolveProgressiveStream(
    bvid: String,
    cid: Long,
    httpClient: OkHttpClient
  ): BilibiliProgressiveStream = withContext(Dispatchers.IO) {
    // Some anonymous DASH signatures are valid only for CDN routes that answer 403. Bilibili's
    // HTML5 progressive representation is independently signed and remains anonymously
    // available in that case. The Worker losslessly extracts its AAC track after downloading.
    val data = apiData(apiUrl("/x/player/playurl") {
      addQueryParameter("bvid", bvid)
      addQueryParameter("cid", cid.toString())
      // 64 is the highest progressive quality anonymously returned by this endpoint. Its AAC
      // track is about 178 kbps; qn=16 would silently degrade imported music to about 64 kbps.
      addQueryParameter("qn", "64")
      addQueryParameter("fnver", "0")
      addQueryParameter("fnval", "0")
      addQueryParameter("fourk", "0")
      addQueryParameter("platform", "html5")
    }, referer = videoReferer(bvid), httpClient = httpClient)
    val segment = data.arrayOrEmpty("durl").firstOrNull()?.jsonObject
      ?: throw BilibiliException("No anonymous progressive fallback is available")
    val mainUrl = segment.stringOrNull("url")
      ?: throw BilibiliException("Progressive fallback URL is missing")
    val backups = (segment.arrayOrEmpty("backup_url") + segment.arrayOrEmpty("backupUrl"))
      .mapNotNull { it.jsonPrimitive.contentOrNull }
    BilibiliProgressiveStream(
      urls = (listOf(mainUrl) + backups).distinct(),
      size = segment.longOrNull("size") ?: 0L
    )
  }

  /**
   * A download item must resolve its signed play URL and open the CDN connection through the
   * same Android network. A fresh pool also prevents a connection created on the previous
   * mobile/Wi-Fi route from being reused after connectivity changes.
   */
  fun newNetworkSession(network: Network?): NetworkSession {
    val builder = client.newBuilder().connectionPool(ConnectionPool())
    if (network != null) {
      builder.socketFactory(network.socketFactory)
      builder.dns(object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
          network.getAllByName(hostname).toList()
      })
    }
    return NetworkSession(this, builder.build())
  }

  class NetworkSession internal constructor(
    private val owner: BilibiliClient,
    private val httpClient: OkHttpClient
  ) : Closeable {
    suspend fun resolveAudioStreams(bvid: String, cid: Long): List<BilibiliAudioStream> =
      owner.resolveAudioStreams(bvid, cid, httpClient)

    suspend fun resolveProgressiveStream(bvid: String, cid: Long): BilibiliProgressiveStream =
      owner.resolveProgressiveStream(bvid, cid, httpClient)

    fun executeDownload(url: String, bvid: String, offset: Long) =
      httpClient.newCall(owner.downloadRequest(url, bvid, offset)).execute()

    fun fetchCover(url: String, bvid: String): Pair<ByteArray, String>? =
      owner.fetchCover(url, bvid, httpClient)

    fun discardConnections() {
      httpClient.connectionPool.evictAll()
    }

    override fun close() = discardConnections()
  }

  fun downloadRequest(url: String, bvid: String, rangeStart: Long = 0L): Request {
    val parsed = url.toHttpUrl()
    if (parsed.scheme != "https") throw BilibiliException("Blocked insecure CDN URL")
    val host = parsed.host.lowercase()
    if (!isAllowedCdnHost(host)) {
      throw BilibiliException("Unexpected Bilibili CDN host: $host")
    }
    return Request.Builder().url(parsed)
      .header("User-Agent", USER_AGENT)
      .header("Referer", videoReferer(bvid))
      .header("Origin", "https://www.bilibili.com")
      .apply { if (rangeStart > 0L) header("Range", "bytes=$rangeStart-") }
      .build()
  }

  private fun fetchCover(
    url: String,
    bvid: String,
    httpClient: OkHttpClient
  ): Pair<ByteArray, String>? {
    val parsed = url.toHttpUrl()
    val host = parsed.host.lowercase()
    if (parsed.scheme != "https" || !(host == "hdslb.com" || host.endsWith(".hdslb.com") ||
        host == "bilibili.com" || host.endsWith(".bilibili.com"))) return null
    httpClient.newCall(
      Request.Builder().url(parsed)
        .header("User-Agent", USER_AGENT)
        .header("Referer", videoReferer(bvid))
        .header("Origin", "https://www.bilibili.com")
        .build()
    ).execute().use { response ->
      if (!response.isSuccessful || response.isRedirect) return null
      val body = response.body ?: return null
      if (body.contentLength() > MAX_COVER_BYTES) return null
      val bytes = body.bytes()
      if (bytes.size > MAX_COVER_BYTES) return null
      return bytes to (body.contentType()?.toString() ?: "image/jpeg")
    }
  }

  private fun resolveShortLink(url: String): String {
    var current = url.toHttpUrl()
    repeat(5) {
      if (current.scheme != "https") throw BilibiliException("Blocked insecure redirect")
      if (!BilibiliInputParser.isShortHost(current.host) &&
        !BilibiliInputParser.isAllowedLandingHost(current.host)) {
        throw BilibiliException("Blocked redirect outside Bilibili")
      }
      client.newCall(
        Request.Builder().url(current)
          .header("User-Agent", USER_AGENT)
          .header("Referer", "https://www.bilibili.com/")
          .header("Origin", "https://www.bilibili.com")
          .build()
      )
        .execute().use { response ->
          if (response.isRedirect) {
            val location = response.header("Location") ?: throw IOException("Redirect without Location")
            val next = current.resolve(location) ?: throw IOException("Invalid redirect")
            if (next.scheme != "https") throw BilibiliException("Blocked insecure redirect")
            current = next
          } else {
            if (!response.isSuccessful) throw BilibiliException("Short link failed: HTTP ${response.code}")
            return current.toString()
          }
        }
    }
    throw BilibiliException("Too many Bilibili redirects")
  }

  private fun apiData(
    url: HttpUrl,
    referer: String = "https://www.bilibili.com/",
    httpClient: OkHttpClient = client
  ): JsonObject {
    var lastError: BilibiliException? = null
    repeat(3) { attempt ->
      try {
        return apiDataOnce(url, referer, httpClient)
      } catch (error: BilibiliException) {
        lastError = error
        if (attempt == 2 || error.code !in RETRYABLE_API_CODES) throw error
        Thread.sleep(500L shl attempt)
      }
    }
    throw lastError ?: BilibiliException("Bilibili request failed")
  }

  private fun apiDataOnce(url: HttpUrl, referer: String, httpClient: OkHttpClient): JsonObject {
    httpClient.newCall(
      Request.Builder().url(url)
        .header("User-Agent", USER_AGENT)
        .header("Referer", referer)
        .header("Origin", "https://www.bilibili.com")
        .header("Cache-Control", "no-cache")
        .build()
    ).execute().use { response ->
      if (!response.isSuccessful) throw BilibiliException("Bilibili HTTP ${response.code}", response.code)
      val root = json.parseToJsonElement(response.body?.string().orEmpty()).jsonObject
      val code = root.intOrNull("code") ?: -1
      if (code != 0) throw BilibiliException(root.stringOrNull("message") ?: "Bilibili error $code", code)
      return root.objOrNull("data") ?: JsonObject(emptyMap())
    }
  }

  private fun apiUrl(path: String, block: HttpUrl.Builder.() -> Unit): HttpUrl =
    HttpUrl.Builder().scheme("https").host("api.bilibili.com").addPathSegments(path.trimStart('/'))
      .apply(block).build()

  private fun videoReferer(bvid: String) = "https://www.bilibili.com/video/$bvid/"

  private fun favoriteListReferer(mid: Long) = "https://space.bilibili.com/$mid/favlist"

  private fun isAllowedCdnHost(host: String): Boolean =
    host == "bilivideo.com" || host.endsWith(".bilivideo.com") ||
      host == "bilivideo.cn" || host.endsWith(".bilivideo.cn") ||
      host == "upos-hz-mirrorakam.akamaized.net"

  companion object {
    private const val MAX_COVER_BYTES = 5 * 1024 * 1024
    private val RETRYABLE_API_CODES = setOf(-509, -412, 408, 429, 500, 502, 503, 504)
    const val USER_AGENT =
      "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126 Mobile Safari/537.36"
  }
}

interface BilibiliRepository {
  suspend fun getVideo(target: BilibiliVideoTarget): BilibiliVideo
  suspend fun getPublicFavoriteFolders(mid: Long): List<BilibiliFavoriteFolder>
  suspend fun getFavoriteResources(favoriteId: Long): List<BilibiliFavoriteResource>
  suspend fun resolveAudioStream(bvid: String, cid: Long): BilibiliAudioStream
}

private fun JsonObject.obj(key: String): JsonObject = getValue(key).jsonObject
private fun JsonObject.objOrNull(key: String): JsonObject? = get(key)?.let { runCatching { it.jsonObject }.getOrNull() }
private fun JsonObject.array(key: String): JsonArray = getValue(key).jsonArray
private fun JsonObject.arrayOrEmpty(key: String): JsonArray = get(key)?.let { runCatching { it.jsonArray }.getOrNull() } ?: JsonArray(emptyList())
private fun JsonObject.string(key: String): String = getValue(key).jsonPrimitive.content
private fun JsonObject.stringOrNull(key: String): String? = get(key)?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
private fun JsonObject.long(key: String): Long = getValue(key).jsonPrimitive.longOrNull ?: error("Missing $key")
private fun JsonObject.longOrNull(key: String): Long? = get(key)?.jsonPrimitive?.longOrNull
private fun JsonObject.int(key: String): Int = getValue(key).jsonPrimitive.intOrNull ?: error("Missing $key")
private fun JsonObject.intOrNull(key: String): Int? = get(key)?.jsonPrimitive?.intOrNull
private fun JsonObject.booleanOrFalse(key: String): Boolean = get(key)?.jsonPrimitive?.contentOrNull == "true"
private fun JsonObject.toFavoriteFolder(mid: Long) = BilibiliFavoriteFolder(
  id = long("id"),
  mid = mid,
  title = string("title"),
  mediaCount = intOrNull("media_count") ?: 0
)
