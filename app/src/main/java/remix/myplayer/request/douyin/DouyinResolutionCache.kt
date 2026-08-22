package remix.myplayer.request.douyin

import android.content.Context
import android.util.AtomicFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.json.Json
import remix.myplayer.data.model.douyin.DouyinResolvedVideo
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DouyinResolutionCache @Inject constructor(
  @ApplicationContext context: Context
) {
  private val root = File(context.noBackupFilesDir, DIRECTORY)
  private val json = Json { ignoreUnknownKeys = true }

  fun write(sourceId: Long, video: DouyinResolvedVideo) {
    ensureRoot()
    val atomic = AtomicFile(file(sourceId))
    val output = atomic.startWrite()
    try {
      output.write(json.encodeToString(DouyinResolvedVideo.serializer(), video).toByteArray())
      atomic.finishWrite(output)
    } catch (error: Throwable) {
      atomic.failWrite(output)
      throw error
    }
  }

  fun read(sourceId: Long): DouyinResolvedVideo? = runCatching {
    val bytes = AtomicFile(file(sourceId)).readFully()
    json.decodeFromString(DouyinResolvedVideo.serializer(), bytes.decodeToString())
  }.getOrNull()

  fun readFresh(sourceId: Long, now: Long = System.currentTimeMillis()): DouyinResolvedVideo? =
    read(sourceId)?.takeIf { now - it.resolvedAt in 0..FRESH_FOR_MS }

  fun delete(sourceId: Long) {
    file(sourceId).delete()
  }

  fun cleanup(now: Long = System.currentTimeMillis()) {
    root.listFiles().orEmpty().forEach { entry ->
      if (now - entry.lastModified() > DELETE_AFTER_MS) entry.delete()
    }
  }

  private fun ensureRoot() {
    if (!root.exists() && !root.mkdirs()) error("Unable to create Douyin resolution cache")
  }

  private fun file(sourceId: Long) = File(root, "$sourceId.json")

  companion object {
    private const val DIRECTORY = "douyin-resolution"
    val FRESH_FOR_MS = TimeUnit.HOURS.toMillis(4)
    val DELETE_AFTER_MS = TimeUnit.HOURS.toMillis(24)
  }
}
