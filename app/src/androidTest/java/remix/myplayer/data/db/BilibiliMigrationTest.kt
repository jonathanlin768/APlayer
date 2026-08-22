package remix.myplayer.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import remix.myplayer.data.db.room.AppDatabase

@RunWith(AndroidJUnit4::class)
class BilibiliMigrationTest {
  @get:Rule
  val helper = MigrationTestHelper(
    InstrumentationRegistry.getInstrumentation(),
    AppDatabase::class.java,
    emptyList(),
    FrameworkSQLiteOpenHelperFactory()
  )

  @Test
  fun migrates7To8() {
    helper.createDatabase(DATABASE_NAME, 7).close()
    helper.runMigrationsAndValidate(DATABASE_NAME, 8, true, DbMigrations.migration7to8).close()
  }

  @Test
  fun migrates8To9WithoutLosingCompletedOrQueuedImports() {
    val database = helper.createDatabase(DATABASE_NAME_V9, 8)
    database.execSQL(
      "INSERT INTO BilibiliSource (id,bvid,cid,page,videoTitle,partTitle,uploader,coverUrl,durationSeconds,mediaStoreId,contentUri,filePath,completedAt) VALUES (11,'BV1xx411c7mD',22,3,'Album','Part','Uploader','https://i.example/cover.jpg',91,123,'content://media/external/audio/media/123',NULL,1000)"
    )
    database.execSQL(
      "INSERT INTO BilibiliImportTask (id,playlistId,playlistName,sourceType,favoriteId,wifiOnly,state,createdAt,updatedAt) VALUES ('task',9,'Bilibili Music','collection',77,1,'running',100,200)"
    )
    database.execSQL(
      "INSERT INTO BilibiliImportItem (taskId,sourceId,workId,state,downloadedBytes,totalBytes,retryCount,error,createdAt,updatedAt) VALUES ('task',11,'old-work','downloading',50,100,1,NULL,100,200)"
    )
    database.close()

    val migrated = helper.runMigrationsAndValidate(
      DATABASE_NAME_V9,
      9,
      true,
      DbMigrations.migration8to9
    )
    migrated.query("SELECT * FROM ExternalImportSource WHERE id = 11").use { cursor ->
      cursor.moveToFirst()
      assertEquals("bilibili", cursor.getString(cursor.getColumnIndexOrThrow("platform")))
      assertEquals("BV1xx411c7mD", cursor.getString(cursor.getColumnIndexOrThrow("remoteItemId")))
      assertEquals("22", cursor.getString(cursor.getColumnIndexOrThrow("remotePartId")))
      assertEquals("full_audio", cursor.getString(cursor.getColumnIndexOrThrow("variant")))
      assertEquals(123L, cursor.getLong(cursor.getColumnIndexOrThrow("mediaStoreId")))
    }
    migrated.query("SELECT * FROM ExternalImportTask WHERE id = 'task'").use { cursor ->
      cursor.moveToFirst()
      assertEquals("queued", cursor.getString(cursor.getColumnIndexOrThrow("state")))
      assertEquals("77", cursor.getString(cursor.getColumnIndexOrThrow("remoteCollectionId")))
    }
    migrated.query("SELECT * FROM ExternalImportItem WHERE taskId = 'task'").use { cursor ->
      cursor.moveToFirst()
      assertEquals("queued", cursor.getString(cursor.getColumnIndexOrThrow("state")))
      assertNull(cursor.getString(cursor.getColumnIndexOrThrow("workId")))
      assertEquals(50L, cursor.getLong(cursor.getColumnIndexOrThrow("downloadedBytes")))
    }
    migrated.close()
  }

  companion object {
    private const val DATABASE_NAME = "bilibili-migration-test"
    private const val DATABASE_NAME_V9 = "external-import-migration-test"
  }
}
