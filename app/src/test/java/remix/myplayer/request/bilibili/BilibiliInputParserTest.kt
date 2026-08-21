package remix.myplayer.request.bilibili

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import remix.myplayer.data.model.bilibili.BilibiliTarget

class BilibiliInputParserTest {
  @Test
  fun parsesRawBvid() {
    val target = BilibiliInputParser.parseDirect("BV1xx411c7mD") as BilibiliTarget.Video
    assertEquals("BV1xx411c7mD", target.value.bvid)
  }

  @Test
  fun parsesRawAid() {
    val target = BilibiliInputParser.parseDirect("av170001") as BilibiliTarget.Video
    assertEquals(170001L, target.value.aid)
  }

  @Test
  fun parsesVideoPageFromShareText() {
    val target = BilibiliInputParser.parseDirect(
      "分享视频 https://www.bilibili.com/video/BV1xx411c7mD/?spm_id_from=333&p=3"
    ) as BilibiliTarget.Video
    assertEquals(3, target.value.page)
  }

  @Test
  fun parsesSpaceUserAndNumericUid() {
    assertEquals(
      BilibiliTarget.User(12345),
      BilibiliInputParser.parseDirect("https://space.bilibili.com/12345/dynamic", true)
    )
    assertEquals(BilibiliTarget.User(12345), BilibiliInputParser.parseDirect("12345", true))
  }

  @Test
  fun identifiesBothSupportedShortHosts() {
    assertEquals("https://b23.tv/abcd", BilibiliInputParser.findShortUrl("看这个 https://b23.tv/abcd。"))
    assertEquals("https://bili2233.cn/abcd", BilibiliInputParser.findShortUrl("https://bili2233.cn/abcd"))
  }

  @Test
  fun rejectsInsecureAndMaliciousHosts() {
    assertNull(BilibiliInputParser.parseDirect("http://www.bilibili.com/video/BV1xx411c7mD"))
    assertNull(BilibiliInputParser.parseDirect("https://evil.example/video/BV1xx411c7mD"))
  }

  @Test
  fun rejectsAmbiguousInput() {
    assertThrows(IllegalArgumentException::class.java) {
      BilibiliInputParser.parseDirect("BV1xx411c7mD BV1Q541167Qg")
    }
  }

  @Test
  fun createsHardenedRangeRequest() {
    val request = BilibiliClient().downloadRequest(
      "https://upos-sz-mirrorcos.bilivideo.com/audio.m4s",
      "BV1xx411c7mD",
      1024
    )
    assertEquals("bytes=1024-", request.header("Range"))
    assertEquals("https://www.bilibili.com", request.header("Origin"))
    assertTrue(request.header("Referer").orEmpty().contains("BV1xx411c7mD"))
    assertTrue(request.header("User-Agent").orEmpty().startsWith("Mozilla/"))
    BilibiliClient().downloadRequest(
      "https://edge.mcdn.bilivideo.cn/audio.m4s",
      "BV1xx411c7mD"
    )
    BilibiliClient().downloadRequest(
      "https://upos-hz-mirrorakam.akamaized.net/audio.m4s",
      "BV1xx411c7mD"
    )
  }

  @Test
  fun rejectsInsecureAndForeignCdnUrls() {
    assertThrows(Exception::class.java) {
      BilibiliClient().downloadRequest("http://x.bilivideo.com/audio.m4s", "BV1xx411c7mD")
    }
    assertThrows(Exception::class.java) {
      BilibiliClient().downloadRequest("https://evil.example/audio.m4s", "BV1xx411c7mD")
    }
    assertThrows(Exception::class.java) {
      BilibiliClient().downloadRequest("https://evil.akamaized.net/audio.m4s", "BV1xx411c7mD")
    }
  }
}
