package remix.myplayer.misc.bilibili

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import remix.myplayer.repo.BilibiliImportRepository

class BilibiliCancelReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return
    val pending = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
      try {
        EntryPointAccessors.fromApplication(
          context.applicationContext,
          BilibiliCancelEntryPoint::class.java
        ).repository().cancelTask(taskId)
      } finally {
        pending.finish()
      }
    }
  }

  companion object {
    const val EXTRA_TASK_ID = "task_id"
  }
}

@dagger.hilt.EntryPoint
@dagger.hilt.InstallIn(dagger.hilt.components.SingletonComponent::class)
interface BilibiliCancelEntryPoint {
  fun repository(): BilibiliImportRepository
}
