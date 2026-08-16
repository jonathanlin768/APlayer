package remix.myplayer.request.bilibili

import remix.myplayer.data.model.bilibili.BilibiliTarget
import remix.myplayer.data.model.bilibili.BilibiliVideoTarget
import java.net.URI

object BilibiliInputParser {
  private val bvidRegex = Regex("(?i)(?<![A-Za-z0-9])BV[0-9A-Za-z]{10}(?![A-Za-z0-9])")
  private val avidRegex = Regex("(?i)(?:^|[/\\s])av(\\d+)(?!\\d)")
  private val urlRegex = Regex("https?://[^\\s<>]+", RegexOption.IGNORE_CASE)
  private val shortHosts = setOf("b23.tv", "bili2233.cn")

  fun parse(text: String, expectedUserTarget: Boolean? = null): BilibiliTarget? =
    parseDirect(text, expectedUserTarget)

  fun parseDirect(text: String, expectUser: Boolean? = null): BilibiliTarget? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null

    val urls = urlRegex.findAll(trimmed).map { it.value.trimEnd('。', '，', ',', ')', ']', '}') }.toList()
    val parsedTargets = urls.mapNotNull { parseUrl(it, expectUser) }
    if (parsedTargets.size > 1 && parsedTargets.distinct().size > 1) {
      throw IllegalArgumentException("Multiple Bilibili targets found")
    }
    parsedTargets.firstOrNull()?.let { return it }

    // Never extract an otherwise valid-looking BV/AV token from an untrusted URL.
    // Short links are deliberately returned as null here and resolved by BilibiliClient.
    if (urls.isNotEmpty()) return null

    if (expectUser == true && trimmed.matches(Regex("\\d+"))) {
      return BilibiliTarget.User(trimmed.toLong())
    }
    if (expectUser != true) {
      val candidates = buildList {
        bvidRegex.findAll(trimmed).forEach {
          add(BilibiliTarget.Video(BilibiliVideoTarget(bvid = normalizeBvid(it.value))))
        }
        avidRegex.findAll(" $trimmed").forEach {
          it.groupValues[1].toLongOrNull()?.let { aid ->
            add(BilibiliTarget.Video(BilibiliVideoTarget(aid = aid)))
          }
        }
      }
      val distinct = candidates.distinct()
      if (distinct.size > 1) throw IllegalArgumentException("Multiple Bilibili targets found")
      distinct.firstOrNull()?.let { return it }
    }
    return null
  }

  fun findShortUrls(text: String): List<String> = urlRegex.findAll(text)
    .map { it.value.trimEnd('。', '，', ',', ')', ']', '}') }
    .filter {
    runCatching { URI(it).host?.lowercase() in shortHosts }.getOrDefault(false)
    }.toList()

  fun findShortUrl(text: String): String? = findShortUrls(text).firstOrNull()

  fun isShortHost(host: String?): Boolean = host?.lowercase() in shortHosts

  fun isAllowedLandingHost(host: String?): Boolean {
    val normalized = host?.lowercase() ?: return false
    return normalized == "bilibili.com" || normalized.endsWith(".bilibili.com")
  }

  private fun parseUrl(value: String, expectUser: Boolean?): BilibiliTarget? {
    val uri = runCatching { URI(value) }.getOrNull() ?: return null
    val host = uri.host?.lowercase() ?: return null
    if (host in shortHosts) return null
    if (!isAllowedLandingHost(host) || uri.scheme.lowercase() != "https") return null

    val path = uri.path.orEmpty()
    if (expectUser != false && host == "space.bilibili.com") {
      Regex("^/(\\d+)(?:/|$)").find(path)?.groupValues?.get(1)?.toLongOrNull()?.let {
        return BilibiliTarget.User(it)
      }
    }
    if (expectUser == true) return null

    bvidRegex.find(path)?.value?.let {
      return BilibiliTarget.Video(
        BilibiliVideoTarget(bvid = normalizeBvid(it), page = queryPage(uri.rawQuery))
      )
    }
    Regex("(?i)/video/av(\\d+)").find(path)?.groupValues?.get(1)?.toLongOrNull()?.let {
      return BilibiliTarget.Video(BilibiliVideoTarget(aid = it, page = queryPage(uri.rawQuery)))
    }
    return null
  }

  private fun queryPage(query: String?): Int? = query.orEmpty().split('&').firstNotNullOfOrNull {
    val pieces = it.split('=', limit = 2)
    if (pieces.firstOrNull() == "p") pieces.getOrNull(1)?.toIntOrNull()?.takeIf { page -> page > 0 }
    else null
  }

  private fun normalizeBvid(value: String): String = "BV" + value.substring(2)
}
