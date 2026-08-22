package remix.myplayer.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaLibraryFilteringTest {
  @Test
  fun externalImportDirectoriesBypassSmallFileFilter() {
    val selection = buildBaseMediaSelection(1024 * 1024)

    assertTrue(selection.contains("%/Music/APlayer/Bilibili/%"))
    assertTrue(selection.contains("%/Music/APlayer/Douyin/%"))
  }

  @Test
  fun filteredButExistingPlaylistEntryIsPreserved() {
    assertEquals(
      emptyList<Long>(),
      confirmedMissingAudioIds(candidateIds = listOf(41L), existingIds = setOf(41L))
    )
  }

  @Test
  fun failedMediaStoreCheckPreservesPlaylistEntries() {
    assertEquals(
      emptyList<Long>(),
      confirmedMissingAudioIds(candidateIds = listOf(41L), existingIds = null)
    )
  }

  @Test
  fun onlyConfirmedMissingPlaylistEntriesAreRemoved() {
    assertEquals(
      listOf(42L),
      confirmedMissingAudioIds(candidateIds = listOf(41L, 42L), existingIds = setOf(41L))
    )
  }
}
