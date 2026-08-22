package remix.myplayer.ui.screen.douyin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import remix.myplayer.R
import remix.myplayer.data.db.room.entity.ExternalImportItem
import remix.myplayer.data.db.room.entity.ExternalImportSource
import remix.myplayer.data.db.room.entity.ExternalImportTask
import remix.myplayer.data.db.room.entity.ExternalItemState
import remix.myplayer.data.db.room.entity.ExternalTaskState
import remix.myplayer.ui.nav.LocalNavController
import remix.myplayer.ui.nav.RouteDouyinSingle
import remix.myplayer.ui.nav.RouteDouyinTasks
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.widget.common.CommonAppBar
import remix.myplayer.viewmodel.DouyinImportViewModel
import remix.myplayer.viewmodel.douyinImportViewModel

@Composable
fun DouyinImportHomeScreen(vm: DouyinImportViewModel = douyinImportViewModel) {
  val nav = LocalNavController.current
  Scaffold(
    topBar = { CommonAppBar(title = stringResource(R.string.douyin_import)) },
    containerColor = LocalTheme.current.mainBackground
  ) { padding ->
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      item { Text(stringResource(R.string.douyin_experimental_notice)) }
      item { Text(stringResource(R.string.douyin_rights_notice)) }
      item {
        ImportChoice(stringResource(R.string.douyin_import_single)) {
          nav.navigate(RouteDouyinSingle)
        }
      }
      item {
        ImportChoice(stringResource(R.string.douyin_import_tasks)) {
          nav.navigate(RouteDouyinTasks)
        }
      }
    }
  }
}

@Composable
private fun ImportChoice(title: String, onClick: () -> Unit) {
  Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
    Text(title, modifier = Modifier.padding(20.dp))
  }
}

@Composable
fun DouyinSingleScreen(vm: DouyinImportViewModel = douyinImportViewModel) {
  val state by vm.state.collectAsStateWithLifecycle()
  val nav = LocalNavController.current
  Scaffold(
    topBar = { CommonAppBar(title = stringResource(R.string.douyin_import_single)) },
    containerColor = LocalTheme.current.mainBackground
  ) { padding ->
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      item { Text(stringResource(R.string.douyin_rights_notice)) }
      item {
        OutlinedTextField(
          value = state.input,
          onValueChange = vm::setInput,
          label = { Text(stringResource(R.string.douyin_input_hint)) },
          modifier = Modifier.fillMaxWidth(),
          minLines = 3
        )
      }
      item {
        Button(
          onClick = vm::parse,
          enabled = !state.parsing && !state.resolvingPage && state.input.isNotBlank()
        ) { Text(stringResource(R.string.douyin_parse)) }
      }
      if (state.parsing || state.resolvingPage) {
        item {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
          ) {
            CircularProgressIndicator()
            Text(stringResource(R.string.douyin_resolving))
          }
        }
      }
      state.error?.let { error -> item { Text(error) } }
      state.video?.let { video ->
        item {
          Card(modifier = Modifier.fillMaxWidth()) {
            Column(
              modifier = Modifier.padding(14.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
              Text(video.description.replace(Regex("\\s+"), " ").trim().ifBlank { video.awemeId })
              Text(stringResource(R.string.douyin_author, video.author.ifBlank { "Douyin" }))
              Text(stringResource(R.string.douyin_duration, formatDuration(video.durationSeconds)))
            }
          }
        }
        item {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(stringResource(R.string.douyin_wifi_only))
            Switch(checked = state.wifiOnly, onCheckedChange = vm::setWifiOnly)
          }
        }
        item {
          Button(
            onClick = { vm.createTask { nav.navigate(RouteDouyinTasks) } },
            enabled = !state.creatingTask
          ) { Text(stringResource(R.string.douyin_download)) }
        }
      }
      if (state.resolvingPage && state.requestedAwemeId != null) {
        item(key = "resolver-${state.resolverToken}") {
          DouyinWebViewResolver(
            awemeId = state.requestedAwemeId!!,
            token = state.resolverToken,
            onResolved = vm::onPageResolved,
            onError = vm::onPageError
          )
        }
      }
    }
  }
}

@Composable
fun DouyinTasksScreen(vm: DouyinImportViewModel = douyinImportViewModel) {
  val tasks by vm.tasks.collectAsStateWithLifecycle(emptyList())
  val taskItems by vm.items.collectAsStateWithLifecycle(emptyList())
  val sources by vm.sources.collectAsStateWithLifecycle(emptyList())
  val sourceMap = sources.associateBy(ExternalImportSource::id)
  Scaffold(
    topBar = { CommonAppBar(title = stringResource(R.string.douyin_import_tasks)) },
    containerColor = LocalTheme.current.mainBackground
  ) { padding ->
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      if (tasks.any { it.state in TERMINAL_TASK_STATES }) {
        item {
          OutlinedButton(onClick = vm::clearTaskHistory) {
            Text(stringResource(R.string.douyin_clear_history))
          }
        }
      }
      if (tasks.isEmpty()) item { Text(stringResource(R.string.douyin_empty_tasks)) }
      items(tasks, key = ExternalImportTask::id) { task ->
        TaskCard(
          task,
          taskItems.filter { it.taskId == task.id },
          sourceMap,
          vm
        )
      }
      item { Spacer(Modifier.height(32.dp)) }
    }
  }
}

@Composable
private fun TaskCard(
  task: ExternalImportTask,
  items: List<ExternalImportItem>,
  sourceMap: Map<Long, ExternalImportSource>,
  vm: DouyinImportViewModel
) {
  val complete = items.count { it.state == ExternalItemState.COMPLETED || it.state == ExternalItemState.REUSED }
  val totalBytes = items.sumOf(ExternalImportItem::totalBytes)
  val downloadedBytes = items.sumOf(ExternalImportItem::downloadedBytes)
  val progress = if (totalBytes > 0L) downloadedBytes.toFloat() / totalBytes else
    if (items.isNotEmpty()) complete.toFloat() / items.size else 0f
  Card(modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(task.playlistName)
      Text("$complete / ${items.size} · ${task.state}")
      if (items.isNotEmpty()) {
        LinearProgressIndicator(
          progress = { progress.coerceIn(0f, 1f) },
          modifier = Modifier.fillMaxWidth()
        )
      }
      items.forEach { item ->
        val source = sourceMap[item.sourceId]
        val visibleError = item.error?.takeIf { item.state == ExternalItemState.FAILED }
        val visibleCode = item.failureCode?.takeIf { item.state == ExternalItemState.FAILED }
        Text(
          "${source?.title ?: item.sourceId}: ${item.state}" +
            visibleCode?.let { " · $it" }.orEmpty() +
            visibleError?.let { " · $it" }.orEmpty()
        )
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (items.any { it.state == ExternalItemState.FAILED }) {
          OutlinedButton(onClick = { vm.retryFailed(task.id) }) {
            Text(stringResource(R.string.douyin_retry_failed))
          }
        }
        if (task.state == ExternalTaskState.QUEUED || task.state == ExternalTaskState.RUNNING) {
          OutlinedButton(onClick = { vm.cancelTask(task.id) }) {
            Text(stringResource(R.string.douyin_cancel_task))
          }
        }
      }
    }
  }
}

private fun formatDuration(seconds: Long): String =
  "%d:%02d".format(seconds / 60, seconds % 60)

private val TERMINAL_TASK_STATES = setOf(
  ExternalTaskState.COMPLETED,
  ExternalTaskState.PARTIAL,
  ExternalTaskState.CANCELED
)
