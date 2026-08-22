package remix.myplayer.misc.bilibili

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.MediaStore
import android.text.format.Formatter
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.kyant.taglib.Picture
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Response
import remix.myplayer.R
import remix.myplayer.data.db.room.dao.ExternalImportDao
import remix.myplayer.data.db.room.dao.PlayListDao
import remix.myplayer.data.db.room.entity.BilibiliImportItem
import remix.myplayer.data.db.room.entity.BilibiliItemState
import remix.myplayer.data.db.room.entity.BilibiliSource
import remix.myplayer.data.db.room.entity.BilibiliTaskState
import remix.myplayer.data.db.room.entity.ExternalImportFailure
import remix.myplayer.data.db.room.entity.ExternalImportPlatform
import remix.myplayer.data.model.external.ExternalImportException
import remix.myplayer.data.model.external.ExternalImportSession
import remix.myplayer.helper.AudioTagFile
import remix.myplayer.misc.MediaScanner
import remix.myplayer.misc.external.ExternalImportCancelReceiver
import remix.myplayer.request.external.ExternalImportProviderRegistry
import timber.log.Timber
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

open class BilibiliImportWorker(
  private val context: Context,
  params: WorkerParameters
) : CoroutineWorker(context, params) {
  private val entryPoint by lazy {
    EntryPointAccessors.fromApplication(context.applicationContext, WorkerEntryPoint::class.java)
  }
  private val dao: ExternalImportDao get() = entryPoint.externalImportDao()
  private val playListDao: PlayListDao get() = entryPoint.playListDao()
  private val providers: ExternalImportProviderRegistry get() = entryPoint.providers()
  private val notificationManager by lazy {
    context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
  }

  override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
    val taskId = inputData.getString(KEY_TASK_ID) ?: return@withContext Result.failure()
    val sourceId = inputData.getLong(KEY_SOURCE_ID, -1L)
    if (sourceId < 0L) return@withContext Result.failure()
    sourceLocks.getOrPut(sourceId) { Mutex() }.withLock {
      doWorkLocked(taskId, sourceId)
    }
  }

  private suspend fun doWorkLocked(taskId: String, sourceId: Long): Result {
    val task = dao.task(taskId) ?: return Result.success()
    val item = dao.item(taskId, sourceId) ?: return Result.success()
    val source = dao.source(sourceId) ?: return Result.success()
    if (task.state == BilibiliTaskState.CANCELED) {
      markItem(item, BilibiliItemState.CANCELED)
      finishTask(taskId)
      return Result.success()
    }
    val network = selectNetwork(task.wifiOnly)
    if (task.wifiOnly && network == null) {
      // Do not rely on WorkManager's UNMETERED constraint: it also requires Android's internet
      // validation probe to pass, which can be blocked even while Bilibili itself is reachable.
      return Result.retry()
    }
    val networkSession = providers.require(source.platform).openSession(source, network)

    return try {
      createNotificationChannel()
      setForeground(createForegroundInfo(taskId, source, item.downloadedBytes, item.totalBytes))
      dao.updateTask(task.copy(state = BilibiliTaskState.RUNNING, updatedAt = System.currentTimeMillis()))
      existingMediaId(source)?.let { mediaId ->
        addToPlaylist(task.playlistId, mediaId)
        mediaFile(taskId, source.id).delete()
        markItem(item, BilibiliItemState.REUSED)
        finishTask(taskId)
        return Result.success()
      }

      val importSource = if (source.mediaStoreId != null || source.completedAt != null) {
        source.copy(
          mediaStoreId = null,
          contentUri = null,
          filePath = null,
          completedAt = null
        ).also { dao.updateSource(it) }
      } else source

      markItem(item, BilibiliItemState.RESOLVING)
      val completed = downloadWithDestinationRecovery(
        taskId, item, importSource, networkSession
      )
      dao.updateSource(completed)
      val mediaId = existingMediaId(completed) ?: throw IOException("Completed media cannot be verified")
      addToPlaylist(task.playlistId, mediaId)
      markItem(dao.item(taskId, sourceId) ?: item, BilibiliItemState.COMPLETED)
      mediaFile(taskId, source.id).delete()
      finishTask(taskId)
      Result.success()
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (cancelled: UserCanceledException) {
      cleanupPartial(source, taskId)
      markItem(dao.item(taskId, sourceId) ?: item, BilibiliItemState.CANCELED)
      finishTask(taskId)
      Result.success()
    } catch (e: Exception) {
      if (source.platform == ExternalImportPlatform.DOUYIN) {
        // OkHttp exception messages can contain the full signed URL. Never emit those short-lived
        // Douyin credentials to logcat.
        Timber.e("Douyin import failed (%s)", e.javaClass.simpleName)
      } else {
        Timber.e(e, "External import failed")
      }
      val current = dao.item(taskId, sourceId) ?: item
      if (isForegroundQuotaExhausted(e)) {
        // Android 15 dataSync quota resets later. Keep the item queued instead of turning a
        // platform scheduling limit into a permanent business failure.
        dao.updateItemState(
          taskId, sourceId, BilibiliItemState.QUEUED, current.downloadedBytes,
          current.totalBytes, current.retryCount, null, null, System.currentTimeMillis()
        )
        Result.retry()
      } else if (runAttemptCount < MAX_RETRIES && isRetryable(e)) {
        dao.updateItemState(
          taskId, sourceId, BilibiliItemState.QUEUED, current.downloadedBytes,
          current.totalBytes, runAttemptCount + 1, null, null, System.currentTimeMillis()
        )
        Result.retry()
      } else {
        cleanupPartial(source, taskId)
        dao.updateItemState(
          taskId, sourceId, BilibiliItemState.FAILED, current.downloadedBytes,
          current.totalBytes, runAttemptCount, failureCodeFor(e, source),
          errorMessageFor(e, source),
          System.currentTimeMillis()
        )
        finishTask(taskId)
        Result.success()
      }
    } finally {
      networkSession.close()
    }
  }

  private suspend fun downloadWithDestinationRecovery(
    taskId: String,
    initialItem: BilibiliImportItem,
    source: BilibiliSource,
    networkSession: ExternalImportSession
  ): BilibiliSource {
    var currentSource = source
    for (destinationAttempt in 0..MAX_DESTINATION_RECOVERIES) {
      val destination = prepareDestination(currentSource)
      try {
        download(taskId, initialItem, currentSource, destination, networkSession)
        markItem(
          dao.item(taskId, currentSource.id) ?: initialItem,
          "tagging"
        )
        return finalizeDestination(currentSource, destination, networkSession)
      } catch (error: FileNotFoundException) {
        if (destination !is Destination.Media ||
          destinationAttempt == MAX_DESTINATION_RECOVERIES) throw error

        // A stale pending row can disappear while MediaStore is still finishing its deletion.
        // Let that cleanup settle before creating a replacement with the same display name.
        Timber.w("Bilibili MediaStore destination vanished; recreating it")
        runCatching { context.contentResolver.delete(destination.uri, null, null) }
        currentSource = currentSource.copy(
          mediaStoreId = null,
          contentUri = null,
          completedAt = null
        )
        dao.updateSource(currentSource)
        val currentItem = dao.item(taskId, currentSource.id) ?: initialItem
        markItem(currentItem, BilibiliItemState.RESOLVING, 0L, 0L)
        setForeground(createForegroundInfo(taskId, currentSource, 0L, 0L))
        delay(DESTINATION_RECREATE_DELAY_MS)
      }
    }
    throw IOException("Unable to create a stable MediaStore destination")
  }

  private suspend fun download(
    taskId: String,
    initialItem: BilibiliImportItem,
    source: BilibiliSource,
    destination: Destination,
    networkSession: ExternalImportSession
  ) {
    val temporary = mediaFile(taskId, source.id)
    var lastError: Exception? = null
    var activeRepresentation: String? = null
    resolveLoop@ for (resolveAttempt in 0 until MAX_CDN_RESOLVES) {
      if (resolveAttempt > 0) {
        networkSession.discardConnections()
        delay(CDN_REFRESH_DELAY_MS shl (resolveAttempt - 1))
      }
      val plan = networkSession.resolve()
      for (candidate in plan.candidates) {
        if (activeRepresentation != null && activeRepresentation != candidate.representationKey) {
          temporary.truncate()
          markItem(dao.item(taskId, source.id) ?: initialItem, BilibiliItemState.DOWNLOADING, 0L, 0L)
        }
        activeRepresentation = candidate.representationKey
        val current = dao.item(taskId, source.id) ?: initialItem
        if (temporary.length() > 0L && current.totalBytes > 0L &&
          candidate.expectedBytes > 0L && current.totalBytes != candidate.expectedBytes) {
          temporary.truncate()
          markItem(current, BilibiliItemState.DOWNLOADING, 0L, 0L)
        }
        if (temporary.length() > 0L && current.totalBytes > 0L &&
          temporary.length() == current.totalBytes) {
          try {
            extractDownloadedAudio(taskId, initialItem, source, temporary, destination)
            return
          } catch (error: ExternalImportException) {
            lastError = error
            temporary.truncate()
          }
        }
        for (url in (listOf(candidate.url) + candidate.backupUrls).distinct()) {
        val offset = temporary.length()
        val response = try {
          networkSession.execute(url, offset)
        } catch (error: ExternalImportException) {
          lastError = error
          continue
        } catch (error: IOException) {
          lastError = error
          continue
        }
        if (!response.isSuccessful) {
          Timber.w(
            "External media HTTP %d from %s (resolve %d)",
            response.code, response.request.url.host, resolveAttempt + 1
          )
          lastError = CdnHttpException(response.code)
          response.close()
          continue
        }

        val bodyLength = response.body?.contentLength()
          ?: run {
            response.close()
            throw IOException("Empty progressive response")
          }
        val total = responseTotal(response, offset, bodyLength)
        val previousTotal = (dao.item(taskId, source.id) ?: initialItem).totalBytes
        if (offset > 0L && response.code == 206 && previousTotal > 0L && total > 0L &&
          previousTotal != total) {
          response.close()
          temporary.truncate()
          val latest = dao.item(taskId, source.id) ?: initialItem
          markItem(latest, BilibiliItemState.DOWNLOADING, 0L, 0L)
          lastError = IOException("Progressive representation changed while resuming")
          continue@resolveLoop
        }

        response.use {
          val append = offset > 0L && it.code == 206
          val start = if (append) offset else 0L
          if (offset > 0L && !append) temporary.truncate()
          val body = it.body ?: throw IOException("Empty progressive response")
          val latest = dao.item(taskId, source.id) ?: initialItem
          markItem(latest, BilibiliItemState.DOWNLOADING, start, total)
          setForeground(createForegroundInfo(taskId, source, start, total))
          FileOutputStream(temporary, append).use { output ->
            if (append) output.channel.position(start)
            body.byteStream().use { input ->
              val buffer = ByteArray(64 * 1024)
              var downloaded = start
              var lastReported = downloaded
              var lastReportedAt = SystemClock.elapsedRealtime()
              while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                downloaded += count
                val now = SystemClock.elapsedRealtime()
                if (downloaded - lastReported >= NOTIFICATION_PROGRESS_STEP_BYTES &&
                  now - lastReportedAt >= NOTIFICATION_PROGRESS_INTERVAL_MS) {
                  if (dao.task(taskId)?.state == BilibiliTaskState.CANCELED) {
                    throw UserCanceledException()
                  }
                  val progress = dao.item(taskId, source.id) ?: initialItem
                  markItem(progress, BilibiliItemState.DOWNLOADING, downloaded, total)
                  setForeground(createForegroundInfo(taskId, source, downloaded, total))
                  lastReported = downloaded
                  lastReportedAt = now
                }
              }
              output.flush()
              if (total > 0L && downloaded != total) {
                throw IOException("Incomplete progressive response: $downloaded of $total bytes")
              }
              if (candidate.expectedBytes > 0L && downloaded != candidate.expectedBytes) {
                throw IOException("Unexpected media size: $downloaded of ${candidate.expectedBytes} bytes")
              }
              val progress = dao.item(taskId, source.id) ?: initialItem
              markItem(progress, BilibiliItemState.DOWNLOADING, downloaded, total)
              setForeground(createForegroundInfo(taskId, source, downloaded, total))
            }
          }
        }
        try {
          extractDownloadedAudio(taskId, initialItem, source, temporary, destination)
          return
        } catch (error: ExternalImportException) {
          lastError = error
          temporary.truncate()
          destination.truncate()
        }
        }
      }
    }
    throw lastError ?: IOException("No external media URL succeeded")
  }

  private suspend fun extractDownloadedAudio(
    taskId: String,
    initialItem: BilibiliImportItem,
    source: BilibiliSource,
    input: File,
    destination: Destination
  ) {
    val current = dao.item(taskId, source.id) ?: initialItem
    markItem(current, "extracting", input.length(), input.length())
    setForeground(createForegroundInfo(taskId, source, input.length(), input.length()))
    extractProgressiveAudio(input, destination)
  }

  private suspend fun extractProgressiveAudio(input: File, destination: Destination) {
    if (containsProtectedIsoBmff(input)) {
      throw ExternalImportException(
        "The media track is encrypted",
        ExternalImportFailure.ENCRYPTED_MEDIA
      )
    }
    destination.truncate()
    val extractor = MediaExtractor()
    var outputDescriptor: ParcelFileDescriptor? = null
    var muxer: MediaMuxer? = null
    var muxerStarted = false
    var inputValidated = false
    var failure: Throwable? = null
    try {
      extractor.setDataSource(input.absolutePath)
      val inputTrack = (0 until extractor.trackCount).firstOrNull { index ->
        extractor.getTrackFormat(index).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
      } ?: throw ExternalImportException(
        "The downloaded media has no audio track",
        ExternalImportFailure.NO_AUDIO_TRACK
      )
      val format = extractor.getTrackFormat(inputTrack)
      val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
      if (mime != MediaFormat.MIMETYPE_AUDIO_AAC && !mime.contains("mp4a", ignoreCase = true)) {
        throw ExternalImportException(
          "The downloaded audio is not AAC: $mime",
          ExternalImportFailure.UNSUPPORTED_AUDIO_CODEC
        )
      }
      inputValidated = true
      extractor.selectTrack(inputTrack)
      muxer = when (destination) {
        is Destination.Media -> {
          outputDescriptor = context.contentResolver.openFileDescriptor(destination.uri, "rw")
            ?: throw IOException("Unable to open MediaStore item for AAC extraction")
          MediaMuxer(outputDescriptor!!.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }
        is Destination.Legacy ->
          MediaMuxer(destination.partial.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
      }
      val outputTrack = muxer.addTrack(format)
      muxer.start()
      muxerStarted = true
      val maximumInput = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
        format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
      } else DEFAULT_MUX_BUFFER_BYTES
      val buffer = ByteBuffer.allocateDirect(maxOf(maximumInput, DEFAULT_MUX_BUFFER_BYTES))
      val info = MediaCodec.BufferInfo()
      while (true) {
        currentCoroutineContext().ensureActive()
        buffer.clear()
        val size = extractor.readSampleData(buffer, 0)
        if (size < 0) break
        info.set(0, size, extractor.sampleTime, extractor.sampleFlags)
        muxer.writeSampleData(outputTrack, buffer, info)
        extractor.advance()
      }
      muxer.stop()
      muxerStarted = false
    } catch (error: Throwable) {
      failure = error
    } finally {
      if (muxerStarted) runCatching { muxer?.stop() }
      runCatching { muxer?.release() }
      runCatching { extractor.release() }
      runCatching { outputDescriptor?.close() }
    }
    failure?.let { error ->
      runCatching { destination.truncate() }
      if (error is CancellationException) throw error
      if (error is ExternalImportException) throw error
      if (error is IOException && inputValidated) throw error
      throw ExternalImportException(
        "Unable to read the downloaded MP4",
        ExternalImportFailure.UNSUPPORTED_MEDIA_TYPE,
        cause = error
      )
    }
  }

  private fun containsProtectedIsoBmff(file: File): Boolean {
    val needles = listOf("cenc".toByteArray(), "cbcs".toByteArray())
    file.inputStream().buffered().use { input ->
      val buffer = ByteArray(64 * 1024 + 3)
      var retained = 0
      while (true) {
        val count = input.read(buffer, retained, buffer.size - retained)
        if (count < 0) return false
        val length = retained + count
        for (needle in needles) {
          for (index in 0..length - needle.size) {
            if (needle.indices.all { offset -> buffer[index + offset] == needle[offset] }) return true
          }
        }
        retained = minOf(3, length)
        buffer.copyInto(buffer, 0, length - retained, length)
      }
    }
  }

  private fun responseTotal(response: Response, offset: Long, bodyLength: Long): Long {
    val rangeTotal = response.header("Content-Range")
      ?.substringAfterLast('/')
      ?.takeUnless { it == "*" }
      ?.toLongOrNull()
    val responseStart = if (response.code == 206) offset else 0L
    return rangeTotal ?: bodyLength.takeIf { it >= 0L }?.plus(responseStart) ?: 0L
  }

  private fun mediaFile(taskId: String, sourceId: Long): File {
    val root = File(context.externalCacheDir ?: context.cacheDir, "external-import-media")
    if (!root.exists() && !root.mkdirs()) throw IOException("Unable to create import cache")
    return File(root, "$taskId-$sourceId.mp4.part")
  }

  private fun File.truncate() {
    FileOutputStream(this, false).close()
  }

  private suspend fun prepareDestination(source: BilibiliSource): Destination {
    val fileName = safeFileName(source)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      source.contentUri?.toUri()?.let { uri ->
        runCatching { context.contentResolver.openFileDescriptor(uri, "rw")?.close() }
          .getOrNull()?.let { return Destination.Media(context.applicationContext, uri) }
      }
      val values = ContentValues().apply {
        put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
        put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
        put(MediaStore.Audio.Media.RELATIVE_PATH, "${relativeDir(source)}/")
        put(MediaStore.Audio.Media.IS_PENDING, 1)
        put(MediaStore.Audio.Media.TITLE, source.partTitle)
        put(MediaStore.Audio.Media.ARTIST, source.uploader)
        put(MediaStore.Audio.Media.ALBUM, source.videoTitle)
        put(MediaStore.Audio.Media.TRACK, source.page)
        put(MediaStore.Audio.Media.DURATION, source.durationSeconds * 1000)
      }
      val uri = context.contentResolver.insert(
        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values
      ) ?: throw IOException("Unable to create MediaStore item")
      dao.updateSource(source.copy(contentUri = uri.toString()))
      return Destination.Media(context.applicationContext, uri)
    }
    val dir = File(
      Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC),
      if (source.platform == ExternalImportPlatform.DOUYIN) "APlayer/Douyin" else "APlayer/Bilibili"
    )
    if (!dir.exists() && !dir.mkdirs()) throw IOException("Unable to create music directory")
    val partial = source.filePath?.let(::File)?.takeIf { it.exists() } ?: File(dir, "$fileName.part")
    dao.updateSource(source.copy(filePath = partial.absolutePath))
    return Destination.Legacy(partial, File(dir, fileName))
  }

  private suspend fun finalizeDestination(
    source: BilibiliSource,
    destination: Destination,
    networkSession: ExternalImportSession
  ): BilibiliSource {
    val properties = hashMapOf(
      "TITLE" to arrayOf(source.partTitle),
      "ARTIST" to arrayOf(source.uploader),
      "ALBUM" to arrayOf(source.videoTitle),
      "COMMENT" to arrayOf(source.canonicalUrl)
    )
    if (source.trackNumber > 0) {
      properties["TRACKNUMBER"] = arrayOf(source.trackNumber.toString())
    }
    val coverData = source.artworkCachePath?.let(::File)?.takeIf(File::isFile)?.let {
      it.readBytes() to "image/jpeg"
    } ?: runCatching { networkSession.fetchArtwork() }.getOrNull()
    val cover = coverData?.let {
      arrayOf(
        Picture(
          data = it.first,
          description = "Front Cover",
          pictureType = "Front Cover",
          mimeType = it.second
        )
      )
    }
    return when (destination) {
      is Destination.Media -> {
        runCatching { AudioTagFile.savePropertyMap(context, destination.uri, properties) }
        cover?.let { runCatching { AudioTagFile.savePictures(context, destination.uri, it) } }
        context.contentResolver.update(
          destination.uri,
          ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) },
          null,
          null
        )
        val id = destination.uri.lastPathSegment?.toLongOrNull()
          ?: throw IOException("Invalid MediaStore URI")
        source.copy(
          mediaStoreId = id,
          contentUri = destination.uri.toString(),
          filePath = null,
          completedAt = System.currentTimeMillis()
        )
      }
      is Destination.Legacy -> {
        if (destination.final.exists()) destination.final.delete()
        if (!destination.partial.renameTo(destination.final)) throw IOException("Unable to finalize audio file")
        runCatching { AudioTagFile.savePropertyMap(destination.final, properties) }
        cover?.let { runCatching { AudioTagFile.savePictures(destination.final, it) } }
        val uri = MediaScanner(context).scanSingleFile(context, destination.final)
          ?: throw IOException("Media scan failed")
        source.copy(
          mediaStoreId = uri.lastPathSegment?.toLongOrNull(),
          contentUri = uri.toString(),
          filePath = destination.final.absolutePath,
          completedAt = System.currentTimeMillis()
        )
      }
    }
  }

  private fun existingMediaId(source: BilibiliSource): Long? {
    val id = source.mediaStoreId ?: return null
    val uri = source.contentUri?.toUri()
      ?: ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id)
    return runCatching {
      context.contentResolver.openFileDescriptor(uri, "r")?.use { if (it.statSize != 0L) id else null }
    }.getOrNull()
  }

  private suspend fun addToPlaylist(playlistId: Long, mediaId: Long) {
    val playlist = playListDao.selectById(playlistId) ?: throw IOException("Target playlist was deleted")
    if (!playlist.audioIds.contains(mediaId)) {
      playlist.audioIds.add(mediaId)
      playListDao.update(playlist)
    }
  }

  private suspend fun markItem(
    item: BilibiliImportItem,
    state: String,
    downloaded: Long = item.downloadedBytes,
    total: Long = item.totalBytes
  ) {
    dao.updateItemState(
      item.taskId, item.sourceId, state, downloaded, total, item.retryCount,
      if (state == BilibiliItemState.FAILED) item.failureCode else null,
      if (state == BilibiliItemState.FAILED) item.error else null,
      System.currentTimeMillis()
    )
  }

  private suspend fun finishTask(taskId: String) {
    val task = dao.task(taskId) ?: return
    val items = dao.items(taskId)
    if (items.any { it.state in ACTIVE_STATES }) return
    val state = when {
      task.state == BilibiliTaskState.CANCELED || items.all { it.state == BilibiliItemState.CANCELED } ->
        BilibiliTaskState.CANCELED
      items.any { it.state == BilibiliItemState.FAILED } -> BilibiliTaskState.PARTIAL
      else -> BilibiliTaskState.COMPLETED
    }
    dao.updateTask(task.copy(state = state, updatedAt = System.currentTimeMillis()))
  }

  private suspend fun cleanupPartial(source: BilibiliSource, taskId: String) {
    // Read the latest row while holding the per-source lock. A canceled, stale Worker must never
    // delete a replacement destination created by a newer attempt for the same source.
    val latest = dao.source(source.id)
    if (latest != null && latest.completedAt == null) {
      latest.contentUri?.toUri()?.let {
        runCatching { context.contentResolver.delete(it, null, null) }
      }
      latest.filePath?.let(::File)?.takeIf { it.name.endsWith(".part") }?.delete()
      dao.updateSource(
        latest.copy(mediaStoreId = null, contentUri = null, filePath = null, completedAt = null)
      )
    }
    runCatching { mediaFile(taskId, source.id).delete() }
  }

  private fun safeFileName(source: BilibiliSource): String {
    val clean = source.partTitle.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
      .trim().take(120).ifBlank { "Bilibili audio" }
    return if (source.platform == ExternalImportPlatform.DOUYIN) {
      "$clean [${source.remoteItemId}].m4a"
    } else {
      "$clean [${source.bvid}-P${source.page}-${source.cid}].m4a"
    }
  }

  private fun relativeDir(source: BilibiliSource): String =
    if (source.platform == ExternalImportPlatform.DOUYIN) "Music/APlayer/Douyin" else "Music/APlayer/Bilibili"

  private fun isRetryable(error: Exception): Boolean =
    error is IOException || (error is ExternalImportException && error.retryable) ||
      (error is CdnHttpException && error.status in setOf(403, 408, 429, 500, 502, 503, 504))

  private fun failureCodeFor(error: Exception, source: BilibiliSource): String = when {
    error is ExternalImportException && error.failureCode != null -> error.failureCode
    error is CdnHttpException && error.status == 403 &&
      source.platform == ExternalImportPlatform.DOUYIN -> ExternalImportFailure.RESOLUTION_EXPIRED
    error is FileNotFoundException -> ExternalImportFailure.STORAGE
    error is IOException && error.message.orEmpty().contains("MediaStore", ignoreCase = true) ->
      ExternalImportFailure.STORAGE
    error is IOException && error.message.orEmpty().contains("music directory", ignoreCase = true) ->
      ExternalImportFailure.STORAGE
    else -> ExternalImportFailure.NETWORK
  }

  private fun errorMessageFor(error: Exception, source: BilibiliSource): String {
    if (source.platform != ExternalImportPlatform.DOUYIN) {
      return error.localizedMessage ?: error.javaClass.simpleName
    }
    return when (error) {
      is ExternalImportException -> error.message ?: "Douyin import failed"
      is CdnHttpException -> "Douyin media request failed with HTTP ${error.status}"
      is FileNotFoundException -> "The destination file is unavailable"
      is IOException -> "A temporary network or storage error interrupted the import"
      else -> "Douyin import failed (${error.javaClass.simpleName})"
    }
  }

  @Suppress("DEPRECATION")
  private fun selectNetwork(wifiOnly: Boolean): Network? {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    if (!wifiOnly) return manager.activeNetwork
    return manager.allNetworks.firstOrNull { network ->
      val capabilities = manager.getNetworkCapabilities(network) ?: return@firstOrNull false
      capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }
  }

  private fun isForegroundQuotaExhausted(error: Exception): Boolean {
    if (Build.VERSION.SDK_INT < 35) return false
    val name = error.javaClass.simpleName
    val message = error.message.orEmpty()
    return name.contains("ForegroundServiceStartNotAllowed") ||
      (message.contains("dataSync", ignoreCase = true) &&
        (message.contains("quota", ignoreCase = true) || message.contains("time limit", ignoreCase = true)))
  }

  private fun createNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      notificationManager.createNotificationChannel(
        NotificationChannel(CHANNEL_ID, context.getString(R.string.external_import), NotificationManager.IMPORTANCE_LOW)
      )
    }
  }

  private fun createForegroundInfo(
    taskId: String,
    source: BilibiliSource,
    downloaded: Long,
    total: Long
  ): ForegroundInfo {
    val cancel = Intent(context, ExternalImportCancelReceiver::class.java)
      .putExtra(ExternalImportCancelReceiver.EXTRA_TASK_ID, taskId)
    val pending = PendingIntent.getBroadcast(
      context,
      taskId.hashCode(),
      cancel,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    val percentage = if (total > 0L) {
      ((downloaded.toDouble() / total.toDouble()) * 100.0).toInt().coerceIn(0, 100)
    } else 0
    val progressText = if (total > 0L) {
      context.getString(
        R.string.bilibili_notification_progress,
        Formatter.formatShortFileSize(context, downloaded.coerceAtLeast(0L)),
        Formatter.formatShortFileSize(context, total),
        percentage
      )
    } else {
      context.getString(R.string.bilibili_notification_preparing)
    }
    val notificationTitle = if (source.partTitle == source.videoTitle) {
      source.partTitle
    } else {
      "${source.partTitle} · ${source.videoTitle}"
    }
    val notification = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.icon_notifbar)
      .setContentTitle(notificationTitle)
      .setContentText(progressText)
      .setSubText(
        context.getString(
          if (source.platform == ExternalImportPlatform.DOUYIN) R.string.douyin_import
          else R.string.bilibili_import
        )
      )
      .setStyle(
        NotificationCompat.BigTextStyle().bigText("$progressText\n${source.videoTitle}")
      )
      .setCategory(NotificationCompat.CATEGORY_PROGRESS)
      .setOnlyAlertOnce(true)
      .setOngoing(true)
      .setProgress(100, percentage, total <= 0L)
      .addAction(R.drawable.ic_delete_black_24dp, context.getString(R.string.cancel), pending)
      .build()
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    } else ForegroundInfo(NOTIFICATION_ID, notification)
  }

  private sealed interface Destination {
    fun length(): Long
    fun truncate()
    fun open(offset: Long): FileOutputStream

    data class Media(val context: Context, val uri: Uri) : Destination {
      // A newly inserted MediaStore row does not always have a backing file until its first
      // writable open. Using "r" here can therefore report a misleading ENOENT before download
      // has even started; "rw" materializes the file and still lets us inspect its resume size.
      override fun length(): Long = context.contentResolver.openFileDescriptor(uri, "rw")
        ?.use { it.statSize.coerceAtLeast(0) } ?: 0L
      override fun truncate() {
        context.contentResolver.openFileDescriptor(uri, "rwt")?.close()
      }
      override fun open(offset: Long): FileOutputStream {
        val descriptor = context.contentResolver.openFileDescriptor(uri, "rw")
          ?: throw IOException("Unable to open MediaStore item")
        return ParcelFileDescriptor.AutoCloseOutputStream(descriptor).also {
          it.channel.position(offset)
        }
      }
    }

    data class Legacy(val partial: File, val final: File) : Destination {
      override fun length(): Long = partial.length()
      override fun truncate() { FileOutputStream(partial, false).close() }
      override fun open(offset: Long): FileOutputStream = FileOutputStream(partial, offset > 0).also {
        if (offset > 0) it.channel.position(offset)
      }
    }
  }

  @EntryPoint
  @InstallIn(SingletonComponent::class)
  interface WorkerEntryPoint {
    fun externalImportDao(): ExternalImportDao
    fun playListDao(): PlayListDao
    fun providers(): ExternalImportProviderRegistry
  }

  private class UserCanceledException : Exception()
  private class CdnHttpException(val status: Int) : IOException("CDN HTTP $status")

  companion object {
    const val KEY_TASK_ID = "task_id"
    const val KEY_SOURCE_ID = "source_id"
    private const val CHANNEL_ID = "external_import"
    private const val NOTIFICATION_ID = 23
    private const val MAX_RETRIES = 3
    private const val MAX_DESTINATION_RECOVERIES = 3
    private const val DESTINATION_RECREATE_DELAY_MS = 250L
    // One refresh satisfies the signed-URL retry contract. More refreshes repeatedly return the
    // same forbidden route family and only delay the independently signed fallback.
    private const val MAX_CDN_RESOLVES = 2
    private const val CDN_REFRESH_DELAY_MS = 1_000L
    private const val DEFAULT_MUX_BUFFER_BYTES = 512 * 1024
    private const val NOTIFICATION_PROGRESS_STEP_BYTES = 256 * 1024L
    private const val NOTIFICATION_PROGRESS_INTERVAL_MS = 500L
    private val sourceLocks = ConcurrentHashMap<Long, Mutex>()
    private val ACTIVE_STATES = setOf(
      BilibiliItemState.QUEUED,
      BilibiliItemState.RESOLVING,
      BilibiliItemState.DOWNLOADING,
      "extracting",
      BilibiliItemState.FINALIZING
    )
  }
}
