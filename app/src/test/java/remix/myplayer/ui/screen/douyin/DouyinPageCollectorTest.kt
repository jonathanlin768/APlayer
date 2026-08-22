package remix.myplayer.ui.screen.douyin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DouyinPageCollectorTest {
  @Test
  fun `accepts Jingxuan progressive video metadata`() {
    val collector = DouyinPageCollector(AWEME_ID)

    collector.acceptMessage(
      """{"type":"media","url":"https://v11-qingtao.douyinvod.com/token/video/tos/item/","kind":"video","contentLength":27431344}"""
    )
    collector.acceptMessage(
      """{"type":"meta","awemeId":"$AWEME_ID","description":"A public video","author":"Creator","durationMs":65945,"artworkUrl":"https://example.com/cover.jpg","isPrivate":false,"isPaid":false,"isImagePost":false,"isLive":false}"""
    )

    val resolved = collector.build(allowVideoFallback = true)
    assertNotNull(resolved)
    assertEquals("A public video", resolved?.description)
    assertEquals("Creator", resolved?.author)
    assertEquals(65L, resolved?.durationSeconds)
    assertEquals(1, resolved?.videoUrls?.size)
    assertEquals(27431344L, resolved?.videoUrls?.single()?.contentLength)
  }

  @Test
  fun `does not use progressive video before fallback is allowed`() {
    val collector = DouyinPageCollector(AWEME_ID)
    collector.acceptMessage(
      """{"type":"media","url":"https://v26-qingtao.douyinvod.com/token/video/tos/item/","kind":"video"}"""
    )
    collector.acceptMessage(
      """{"type":"meta","awemeId":"$AWEME_ID","description":"Title","author":"Author","durationMs":1000}"""
    )

    assertNull(collector.build(allowVideoFallback = false))
    assertNotNull(collector.build(allowVideoFallback = true))
  }

  @Test
  fun `rejects metadata for a different work`() {
    val collector = DouyinPageCollector(AWEME_ID)
    collector.acceptMessage(
      """{"type":"meta","awemeId":"0000000000000000000","description":"Wrong work"}"""
    )

    assertNull(collector.build(allowVideoFallback = true))
  }

  private companion object {
    const val AWEME_ID = "7660061608801996068"
  }
}
