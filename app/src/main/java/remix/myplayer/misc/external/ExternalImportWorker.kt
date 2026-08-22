package remix.myplayer.misc.external

import android.content.Context
import androidx.work.WorkerParameters
import remix.myplayer.misc.bilibili.BilibiliImportWorker

/**
 * Stable generic WorkManager entry point. The legacy class remains instantiable so queued work
 * created by version 8 can be canceled or completed safely during the version 9 handoff.
 */
class ExternalImportWorker(context: Context, params: WorkerParameters) :
  BilibiliImportWorker(context, params) {
  companion object {
    const val KEY_TASK_ID = BilibiliImportWorker.KEY_TASK_ID
    const val KEY_SOURCE_ID = BilibiliImportWorker.KEY_SOURCE_ID
  }
}
