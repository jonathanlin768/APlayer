package remix.myplayer.ui.screen.bilibili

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
import androidx.compose.material3.Checkbox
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
import remix.myplayer.data.db.room.entity.BilibiliImportItem
import remix.myplayer.data.db.room.entity.BilibiliImportTask
import remix.myplayer.data.db.room.entity.BilibiliItemState
import remix.myplayer.data.db.room.entity.BilibiliSource
import remix.myplayer.data.db.room.entity.BilibiliTaskState
import remix.myplayer.data.model.bilibili.BilibiliPart
import remix.myplayer.ui.nav.LocalNavController
import remix.myplayer.ui.nav.RouteBilibiliCollection
import remix.myplayer.ui.nav.RouteBilibiliSingle
import remix.myplayer.ui.nav.RouteBilibiliTasks
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.widget.common.CommonAppBar
import remix.myplayer.viewmodel.BilibiliImportViewModel
import remix.myplayer.viewmodel.bilibiliImportViewModel

@Composable
fun BilibiliImportHomeScreen(vm: BilibiliImportViewModel = bilibiliImportViewModel) {
  val nav = LocalNavController.current
  val links by vm.collectionLinks.collectAsStateWithLifecycle(emptyList())
  Scaffold(
    topBar = { CommonAppBar(title = stringResource(R.string.bilibili_import)) },
    containerColor = LocalTheme.current.mainBackground
  ) { padding ->
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      item { Text(stringResource(R.string.bilibili_public_notice)) }
      item {
        ImportChoice(stringResource(R.string.bilibili_import_single)) { nav.navigate(RouteBilibiliSingle) }
      }
      item {
        ImportChoice(stringResource(R.string.bilibili_import_collection)) { nav.navigate(RouteBilibiliCollection) }
      }
      item {
        ImportChoice(stringResource(R.string.bilibili_import_tasks)) { nav.navigate(RouteBilibiliTasks) }
      }
      if (links.isNotEmpty()) {
        item { Text(stringResource(R.string.bilibili_imported_collections)) }
        items(links, key = { it.favoriteId }) { link ->
          Card(modifier = Modifier.fillMaxWidth()) {
            Row(
              modifier = Modifier.fillMaxWidth().padding(12.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Text(link.remoteTitle, modifier = Modifier.weight(1f))
              OutlinedButton(onClick = {
                vm.refreshCollection(link)
                nav.navigate(RouteBilibiliCollection)
              }) { Text(stringResource(R.string.bilibili_check_new)) }
            }
          }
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
fun BilibiliSingleScreen(vm: BilibiliImportViewModel = bilibiliImportViewModel) {
  val state by vm.state.collectAsStateWithLifecycle()
  val nav = LocalNavController.current
  Scaffold(
    topBar = { CommonAppBar(title = stringResource(R.string.bilibili_import_single)) },
    containerColor = LocalTheme.current.mainBackground
  ) { padding ->
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      item {
        OutlinedTextField(
          value = state.singleInput,
          onValueChange = vm::setSingleInput,
          label = { Text(stringResource(R.string.bilibili_input_video_hint)) },
          modifier = Modifier.fillMaxWidth(),
          minLines = 2
        )
      }
      item {
        Button(onClick = { vm.loadVideo() }, enabled = !state.loading) {
          Text(stringResource(R.string.bilibili_parse))
        }
      }
      state.error?.let { error -> item { Text(error) } }
      if (state.loading) item { CircularProgressIndicator() }
      state.video?.let { video ->
        item { Text(video.title) }
        items(video.parts, key = { it.cid }) { part ->
          PartRow(part, BilibiliImportViewModel.partKey(part) in state.selectedPartKeys) {
            vm.togglePart(part)
          }
        }
        item { WifiRow(state.wifiOnly, vm::setWifiOnly) }
        item {
          Button(onClick = { vm.createSingleTask { nav.navigate(RouteBilibiliTasks) } }) {
            Text(stringResource(R.string.bilibili_download))
          }
        }
      }
    }
  }
}

@Composable
fun BilibiliCollectionScreen(vm: BilibiliImportViewModel = bilibiliImportViewModel) {
  val state by vm.state.collectAsStateWithLifecycle()
  val nav = LocalNavController.current
  Scaffold(
    topBar = { CommonAppBar(title = stringResource(R.string.bilibili_import_collection)) },
    containerColor = LocalTheme.current.mainBackground
  ) { padding ->
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
      item {
        OutlinedTextField(
          value = state.userInput,
          onValueChange = vm::setUserInput,
          label = { Text(stringResource(R.string.bilibili_input_user_hint)) },
          modifier = Modifier.fillMaxWidth()
        )
      }
      item {
        Button(onClick = { vm.loadUserCollections() }, enabled = !state.loading) {
          Text(stringResource(R.string.bilibili_parse))
        }
      }
      state.error?.let { error -> item { Text(error) } }
      if (state.totalVideos > 0 && state.parsedVideos < state.totalVideos) {
        item {
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${state.parsedVideos} / ${state.totalVideos}")
            LinearProgressIndicator(
              progress = { state.parsedVideos.toFloat() / state.totalVideos },
              modifier = Modifier.fillMaxWidth()
            )
          }
        }
      } else if (state.loading) item { CircularProgressIndicator() }

      if (
        state.folderSearchCompleted &&
        state.folders.isEmpty() &&
        state.selectedFolder == null
      ) {
        item { Text(stringResource(R.string.bilibili_no_public_collections)) }
      }

      if (state.selectedFolder == null) {
        items(state.folders, key = { it.id }) { folder ->
          Card(modifier = Modifier.fillMaxWidth().clickable { vm.loadFavorite(folder) }) {
            Text("${folder.title} (${folder.mediaCount})", modifier = Modifier.padding(16.dp))
          }
        }
      } else {
        item { Text(state.selectedFolder?.title.orEmpty()) }
        state.collectionVideos.forEach { video ->
          item(key = "video-${video.bvid}") {
            val selected = video.parts.all {
              BilibiliImportViewModel.partKey(it) in state.selectedPartKeys
            }
            Row(
              modifier = Modifier.fillMaxWidth().clickable { vm.toggleVideo(video) },
              verticalAlignment = Alignment.CenterVertically
            ) {
              Checkbox(checked = selected, onCheckedChange = { vm.toggleVideo(video) })
              Text(video.title, modifier = Modifier.weight(1f))
            }
          }
          items(video.parts, key = { "${video.bvid}-${it.cid}" }) { part ->
            PartRow(part, BilibiliImportViewModel.partKey(part) in state.selectedPartKeys) {
              vm.togglePart(part)
            }
          }
        }
        items(state.failedResources, key = { "failed-${it.bvid}" }) { resource ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Text(resource.title.ifBlank { resource.bvid }, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { vm.retryCollectionVideo(resource) }) {
              Text(stringResource(R.string.bilibili_retry_failed))
            }
          }
        }
        if (state.collectionVideos.isNotEmpty()) {
          item { WifiRow(state.wifiOnly, vm::setWifiOnly) }
          item {
            Button(onClick = { vm.createCollectionTask { nav.navigate(RouteBilibiliTasks) } }) {
              Text(stringResource(R.string.bilibili_download))
            }
          }
        }
      }
    }
  }
}

@Composable
private fun PartRow(part: BilibiliPart, selected: Boolean, onToggle: () -> Unit) {
  Row(
    modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(start = 16.dp),
    verticalAlignment = Alignment.CenterVertically
  ) {
    Checkbox(checked = selected, onCheckedChange = { onToggle() })
    Text("P${part.page}  ${part.partTitle}", modifier = Modifier.weight(1f))
  }
}

@Composable
private fun WifiRow(enabled: Boolean, onChange: (Boolean) -> Unit) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically
  ) {
    Text(stringResource(R.string.bilibili_wifi_only))
    Switch(checked = enabled, onCheckedChange = onChange)
  }
}

@Composable
fun BilibiliTasksScreen(vm: BilibiliImportViewModel = bilibiliImportViewModel) {
  val tasks by vm.tasks.collectAsStateWithLifecycle(emptyList())
  val items by vm.items.collectAsStateWithLifecycle(emptyList())
  val sources by vm.sources.collectAsStateWithLifecycle(emptyList())
  val sourceMap = sources.associateBy(BilibiliSource::id)
  Scaffold(
    topBar = { CommonAppBar(title = stringResource(R.string.bilibili_import_tasks)) },
    containerColor = LocalTheme.current.mainBackground
  ) { padding ->
    LazyColumn(
      modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
      if (tasks.any { it.state in setOf(BilibiliTaskState.COMPLETED, BilibiliTaskState.PARTIAL, BilibiliTaskState.CANCELED) }) {
        item {
          OutlinedButton(onClick = vm::clearTaskHistory) {
            Text(stringResource(R.string.bilibili_clear_history))
          }
        }
      }
      if (tasks.isEmpty()) item { Text(stringResource(R.string.bilibili_empty_tasks)) }
      items(tasks, key = BilibiliImportTask::id) { task ->
        val taskItems = items.filter { it.taskId == task.id }
        TaskCard(task, taskItems, sourceMap, vm)
      }
      item { Spacer(Modifier.height(32.dp)) }
    }
  }
}

@Composable
private fun TaskCard(
  task: BilibiliImportTask,
  items: List<BilibiliImportItem>,
  sourceMap: Map<Long, BilibiliSource>,
  vm: BilibiliImportViewModel
) {
  val complete = items.count { it.state == BilibiliItemState.COMPLETED || it.state == BilibiliItemState.REUSED }
  val totalBytes = items.sumOf(BilibiliImportItem::totalBytes)
  val downloadedBytes = items.sumOf(BilibiliImportItem::downloadedBytes)
  val progress = if (totalBytes > 0L) downloadedBytes.toFloat() / totalBytes else
    if (items.isNotEmpty()) complete.toFloat() / items.size else 0f
  val taskStateText = if (task.state == BilibiliTaskState.QUEUED) {
    stringResource(
      if (task.wifiOnly) R.string.bilibili_waiting_wifi else R.string.bilibili_waiting_network
    )
  } else task.state
  Card(modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(task.playlistName)
      Text("$complete / ${items.size} · $taskStateText")
      if (items.isNotEmpty()) {
        LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
      }
      items.forEach { item ->
        val source = sourceMap[item.sourceId]
        val visibleError = item.error?.takeIf { item.state == BilibiliItemState.FAILED }
        Text("${source?.partTitle ?: item.sourceId}: ${item.state}${visibleError?.let { " · $it" }.orEmpty()}")
      }
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (items.any { it.state == BilibiliItemState.FAILED }) {
          OutlinedButton(onClick = { vm.retryFailed(task.id) }) {
            Text(stringResource(R.string.bilibili_retry_failed))
          }
        }
        if (task.state == BilibiliTaskState.QUEUED || task.state == BilibiliTaskState.RUNNING) {
          OutlinedButton(onClick = { vm.cancelTask(task.id) }) {
            Text(stringResource(R.string.bilibili_cancel_task))
          }
        }
      }
    }
  }
}
