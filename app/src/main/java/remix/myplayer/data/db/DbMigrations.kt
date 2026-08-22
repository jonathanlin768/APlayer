package remix.myplayer.data.db

import android.annotation.SuppressLint
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import remix.myplayer.data.db.room.entity.WebDav

internal object DbMigrations {

  val migration3to4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
      db.execSQL("ALTER TABLE `PlayQueue` ADD COLUMN `title` TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE `PlayQueue` ADD COLUMN `data` TEXT NOT NULL DEFAULT ''")
      db.execSQL("ALTER TABLE `PlayQueue` ADD COLUMN `account` TEXT")
      db.execSQL("ALTER TABLE `PlayQueue` ADD COLUMN `pwd` TEXT")

      db.execSQL("CREATE TABLE IF NOT EXISTS `WebDav` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `alias` TEXT NOT NULL, `account` TEXT, `pwd` TEXT, `server` TEXT NOT NULL, `lastPath` TEXT, `createAt` INTEGER NOT NULL)")
    }
  }

  val migration4to5 = object : Migration(4, 5) {
    @SuppressLint("Range")
    override fun migrate(db: SupportSQLiteDatabase) {
      val temp = ArrayList<WebDav>()
      val cursor = db.query("select * from `Webdav`")
      while (cursor.moveToNext()) {
        temp.add(
          WebDav(
            cursor.getString(cursor.getColumnIndex("alias")),
            cursor.getString(cursor.getColumnIndex("account")),
            cursor.getString(cursor.getColumnIndex("pwd")),
            cursor.getString(cursor.getColumnIndex("server")),
            cursor.getString(cursor.getColumnIndex("server")),
            cursor.getLong(cursor.getColumnIndex("createAt"))
          ).apply {
            id = cursor.getInt(cursor.getColumnIndex("id"))
          })
      }
      print(temp)
      db.execSQL("DROP TABLE `WebDav`")
      db.execSQL("CREATE TABLE IF NOT EXISTS `WebDav` (`alias` TEXT NOT NULL, `account` TEXT NOT NULL, `pwd` TEXT NOT NULL, `server` TEXT NOT NULL, `lastUrl` TEXT NOT NULL, `createAt` INTEGER NOT NULL, `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)")
      temp.forEach { webDav ->
        db.insert("WebDav", SQLiteDatabase.CONFLICT_REPLACE, ContentValues().apply {
          put("alias", webDav.alias)
          put("account", webDav.account)
          put("pwd", webDav.pwd)
          put("server", webDav.server)
          put("lastUrl", webDav.lastUrl)
          put("createAt", webDav.createAt)
          put("id", webDav.id)
        })
      }
    }
  }

  val migration5to6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
      db.execSQL("CREATE TABLE IF NOT EXISTS `MetaDataCache` (`url` TEXT NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `duration` INTEGER NOT NULL, `fileSize` INTEGER NOT NULL, `lastModified` INTEGER NOT NULL, `year` TEXT NOT NULL, `genre` TEXT NOT NULL, `track` TEXT NOT NULL, `updateTime` INTEGER NOT NULL, PRIMARY KEY (`url`))")
    }
  }

  val migration6to7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
      db.execSQL("CREATE TABLE IF NOT EXISTS `Smb` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `alias` TEXT NOT NULL, `domain` TEXT, `account` TEXT NOT NULL, `pwd` TEXT NOT NULL, `server` TEXT NOT NULL, `share` TEXT NOT NULL, `lastUrl` TEXT NOT NULL, `createAt` INTEGER NOT NULL)")
    }
  }

  val migration7to8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
      db.execSQL("CREATE TABLE IF NOT EXISTS `BilibiliSource` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `bvid` TEXT NOT NULL, `cid` INTEGER NOT NULL, `page` INTEGER NOT NULL, `videoTitle` TEXT NOT NULL, `partTitle` TEXT NOT NULL, `uploader` TEXT NOT NULL, `coverUrl` TEXT NOT NULL, `durationSeconds` INTEGER NOT NULL, `mediaStoreId` INTEGER, `contentUri` TEXT, `filePath` TEXT, `completedAt` INTEGER)")
      db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_BilibiliSource_bvid_cid` ON `BilibiliSource` (`bvid`, `cid`)")
      db.execSQL("CREATE TABLE IF NOT EXISTS `BilibiliImportTask` (`id` TEXT NOT NULL, `playlistId` INTEGER NOT NULL, `playlistName` TEXT NOT NULL, `sourceType` TEXT NOT NULL, `favoriteId` INTEGER, `wifiOnly` INTEGER NOT NULL, `state` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
      db.execSQL("CREATE TABLE IF NOT EXISTS `BilibiliImportItem` (`taskId` TEXT NOT NULL, `sourceId` INTEGER NOT NULL, `workId` TEXT, `state` TEXT NOT NULL, `downloadedBytes` INTEGER NOT NULL, `totalBytes` INTEGER NOT NULL, `retryCount` INTEGER NOT NULL, `error` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`taskId`, `sourceId`), FOREIGN KEY(`taskId`) REFERENCES `BilibiliImportTask`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`sourceId`) REFERENCES `BilibiliSource`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION)")
      db.execSQL("CREATE INDEX IF NOT EXISTS `index_BilibiliImportItem_taskId` ON `BilibiliImportItem` (`taskId`)")
      db.execSQL("CREATE INDEX IF NOT EXISTS `index_BilibiliImportItem_sourceId` ON `BilibiliImportItem` (`sourceId`)")
      db.execSQL("CREATE TABLE IF NOT EXISTS `BilibiliCollectionLink` (`favoriteId` INTEGER NOT NULL, `mid` INTEGER NOT NULL, `remoteTitle` TEXT NOT NULL, `playlistId` INTEGER NOT NULL, `lastCheckedAt` INTEGER NOT NULL, PRIMARY KEY(`favoriteId`), FOREIGN KEY(`playlistId`) REFERENCES `PlayList`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
      db.execSQL("CREATE INDEX IF NOT EXISTS `index_BilibiliCollectionLink_playlistId` ON `BilibiliCollectionLink` (`playlistId`)")
    }
  }

  val migration8to9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
      db.execSQL("CREATE TABLE IF NOT EXISTS `ExternalImportSource` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `platform` TEXT NOT NULL, `remoteItemId` TEXT NOT NULL, `remotePartId` TEXT NOT NULL, `variant` TEXT NOT NULL, `canonicalUrl` TEXT NOT NULL, `title` TEXT NOT NULL, `album` TEXT NOT NULL, `artist` TEXT NOT NULL, `artworkUrl` TEXT, `artworkCachePath` TEXT, `durationSeconds` INTEGER NOT NULL, `trackNumber` INTEGER NOT NULL, `mediaStoreId` INTEGER, `contentUri` TEXT, `filePath` TEXT, `completedAt` INTEGER)")
      db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_ExternalImportSource_platform_remoteItemId_remotePartId_variant` ON `ExternalImportSource` (`platform`, `remoteItemId`, `remotePartId`, `variant`)")
      db.execSQL("CREATE TABLE IF NOT EXISTS `ExternalImportTask` (`id` TEXT NOT NULL, `platform` TEXT NOT NULL, `playlistId` INTEGER NOT NULL, `playlistName` TEXT NOT NULL, `sourceType` TEXT NOT NULL, `remoteCollectionId` TEXT, `wifiOnly` INTEGER NOT NULL, `state` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
      db.execSQL("CREATE INDEX IF NOT EXISTS `index_ExternalImportTask_platform` ON `ExternalImportTask` (`platform`)")
      db.execSQL("CREATE TABLE IF NOT EXISTS `ExternalImportItem` (`taskId` TEXT NOT NULL, `sourceId` INTEGER NOT NULL, `workId` TEXT, `state` TEXT NOT NULL, `downloadedBytes` INTEGER NOT NULL, `totalBytes` INTEGER NOT NULL, `retryCount` INTEGER NOT NULL, `failureCode` TEXT, `error` TEXT, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`taskId`, `sourceId`), FOREIGN KEY(`taskId`) REFERENCES `ExternalImportTask`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`sourceId`) REFERENCES `ExternalImportSource`(`id`) ON UPDATE NO ACTION ON DELETE NO ACTION)")
      db.execSQL("CREATE INDEX IF NOT EXISTS `index_ExternalImportItem_taskId` ON `ExternalImportItem` (`taskId`)")
      db.execSQL("CREATE INDEX IF NOT EXISTS `index_ExternalImportItem_sourceId` ON `ExternalImportItem` (`sourceId`)")

      db.execSQL(
        """INSERT INTO `ExternalImportSource` (`id`, `platform`, `remoteItemId`, `remotePartId`, `variant`, `canonicalUrl`, `title`, `album`, `artist`, `artworkUrl`, `artworkCachePath`, `durationSeconds`, `trackNumber`, `mediaStoreId`, `contentUri`, `filePath`, `completedAt`)
          SELECT `id`, 'bilibili', `bvid`, CAST(`cid` AS TEXT), 'full_audio', 'https://www.bilibili.com/video/' || `bvid` || '/?p=' || `page`, `partTitle`, `videoTitle`, `uploader`, `coverUrl`, NULL, `durationSeconds`, `page`, `mediaStoreId`, `contentUri`, `filePath`, `completedAt` FROM `BilibiliSource`"""
      )
      db.execSQL(
        """INSERT INTO `ExternalImportTask` (`id`, `platform`, `playlistId`, `playlistName`, `sourceType`, `remoteCollectionId`, `wifiOnly`, `state`, `createdAt`, `updatedAt`)
          SELECT `id`, 'bilibili', `playlistId`, `playlistName`, `sourceType`, CASE WHEN `favoriteId` IS NULL THEN NULL ELSE CAST(`favoriteId` AS TEXT) END, `wifiOnly`, CASE WHEN `state` = 'running' THEN 'queued' ELSE `state` END, `createdAt`, `updatedAt` FROM `BilibiliImportTask`"""
      )
      db.execSQL(
        """INSERT INTO `ExternalImportItem` (`taskId`, `sourceId`, `workId`, `state`, `downloadedBytes`, `totalBytes`, `retryCount`, `failureCode`, `error`, `createdAt`, `updatedAt`)
          SELECT `taskId`, `sourceId`, CASE WHEN `state` IN ('queued', 'resolving', 'downloading', 'finalizing') THEN NULL ELSE `workId` END, CASE WHEN `state` IN ('resolving', 'downloading', 'finalizing') THEN 'queued' ELSE `state` END, `downloadedBytes`, `totalBytes`, `retryCount`, NULL, `error`, `createdAt`, `updatedAt` FROM `BilibiliImportItem`"""
      )

      db.execSQL("DROP TABLE `BilibiliImportItem`")
      db.execSQL("DROP TABLE `BilibiliImportTask`")
      db.execSQL("DROP TABLE `BilibiliSource`")
    }
  }
}
