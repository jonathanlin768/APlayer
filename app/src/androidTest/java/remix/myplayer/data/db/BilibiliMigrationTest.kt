package remix.myplayer.data.db

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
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

  companion object {
    private const val DATABASE_NAME = "bilibili-migration-test"
  }
}
