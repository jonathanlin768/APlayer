package remix.myplayer.request.douyin

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import remix.myplayer.data.model.douyin.DouyinMediaUrl
import remix.myplayer.data.model.douyin.DouyinResolvedVideo
import java.io.File

@RunWith(AndroidJUnit4::class)
class DouyinResolutionCacheTest {
  private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
  private lateinit var cache: DouyinResolutionCache

  @Before
  fun setUp() {
    cache = DouyinResolutionCache(context)
    testFile().delete()
  }

  @After
  fun tearDown() {
    testFile().delete()
  }

  @Test
  fun expiresResolutionAfterFourHoursWithoutPersistingItToRoom() {
    val resolvedAt = 10_000L
    cache.write(
      SOURCE_ID,
      DouyinResolvedVideo(
        awemeId = "7671281450859187507",
        description = "title",
        author = "author",
        durationSeconds = 12,
        audioUrls = listOf(DouyinMediaUrl("https://v26-weba.douyinvod.com/media-audio-und-mp4a")),
        videoUrls = emptyList(),
        resolvedAt = resolvedAt
      )
    )
    assertEquals("7671281450859187507", cache.read(SOURCE_ID)?.awemeId)
    assertNotNull(cache.readFresh(SOURCE_ID, resolvedAt + DouyinResolutionCache.FRESH_FOR_MS))
    assertNull(cache.readFresh(SOURCE_ID, resolvedAt + DouyinResolutionCache.FRESH_FOR_MS + 1))
  }

  @Test
  fun removesCacheFilesAfterTwentyFourHours() {
    cache.write(
      SOURCE_ID,
      DouyinResolvedVideo(
        awemeId = "7671281450859187507",
        description = "title",
        author = "author",
        durationSeconds = 12,
        audioUrls = emptyList(),
        videoUrls = emptyList()
      )
    )
    val file = testFile()
    val now = System.currentTimeMillis()
    file.setLastModified(now - DouyinResolutionCache.DELETE_AFTER_MS - 1)
    cache.cleanup(now)
    assertNull(cache.read(SOURCE_ID))
  }

  private fun testFile() = File(context.noBackupFilesDir, "douyin-resolution/$SOURCE_ID.json")

  companion object {
    private const val SOURCE_ID = 9_223_372_036_854_000_000L
  }
}
