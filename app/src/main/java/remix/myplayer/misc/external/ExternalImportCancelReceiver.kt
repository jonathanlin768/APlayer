package remix.myplayer.misc.external

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.EntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import remix.myplayer.repo.ExternalImportRepository

class ExternalImportCancelReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return
    val pending = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
      try {
        EntryPointAccessors.fromApplication(
          context.applicationContext,
          ExternalImportCancelEntryPoint::class.java
        ).externalRepository().cancelTask(taskId)
      } finally {
        pending.finish()
      }
    }
  }

  companion object {
    const val EXTRA_TASK_ID = "task_id"
  }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ExternalImportCancelEntryPoint {
  fun externalRepository(): ExternalImportRepository
}
