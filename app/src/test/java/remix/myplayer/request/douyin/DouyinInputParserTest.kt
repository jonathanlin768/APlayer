package remix.myplayer.request.douyin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test
import remix.myplayer.data.model.douyin.DouyinException

class DouyinInputParserTest {
  @Test
  fun parsesCompleteShareText() {
    val target = DouyinInputParser.parse(
      "6.77 复制打开抖音，看看【作者的作品】标题 https://v.douyin.com/cJ12i4mw5BQ/ 03/22"
    )
    assertEquals("https://v.douyin.com/cJ12i4mw5BQ/", target.shortUrl)
  }

  @Test
  fun parsesCanonicalVideoUrl() {
    val target = DouyinInputParser.parse(
      "https://www.douyin.com/video/7671281450859187507?previous_page=app_code_link"
    )
    assertEquals("7671281450859187507", target.awemeId)
  }

  @Test
  fun parsesBothIesDouyinShareHosts() {
    assertEquals(
      "7671281450859187507",
      DouyinInputParser.parse("https://www.iesdouyin.com/share/video/7671281450859187507/").awemeId
    )
    assertEquals(
      "7671281450859187507",
      DouyinInputParser.parse("https://m.iesdouyin.com/share/video/7671281450859187507/").awemeId
    )
  }

  @Test
  fun recognizesShortHost() {
    assertNotNull(DouyinInputParser.parse("https://v.douyin.com/abc123/").shortUrl)
  }

  @Test
  fun rejectsMultipleTargets() {
    assertThrows(DouyinException::class.java) {
      DouyinInputParser.parse(
        "https://v.douyin.com/one/ https://www.douyin.com/video/7671281450859187507"
      )
    }
  }

  @Test
  fun rejectsHttpAndMaliciousDomains() {
    assertThrows(DouyinException::class.java) {
      DouyinInputParser.parse("http://www.douyin.com/video/7671281450859187507")
    }
    assertThrows(DouyinException::class.java) {
      DouyinInputParser.parse("https://www.douyin.com.evil.example/video/7671281450859187507")
    }
  }

  @Test
  fun rejectsUnsupportedOrMalformedIds() {
    assertThrows(DouyinException::class.java) {
      DouyinInputParser.parse("https://www.douyin.com/note/7671281450859187507")
    }
    assertThrows(DouyinException::class.java) {
      DouyinInputParser.parse("https://www.douyin.com/video/not-a-number")
    }
  }
}
