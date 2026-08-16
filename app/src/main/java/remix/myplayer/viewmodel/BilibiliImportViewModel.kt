package remix.myplayer.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import remix.myplayer.data.db.room.entity.BilibiliCollectionLink
import remix.myplayer.data.db.room.entity.BilibiliImportItem
import remix.myplayer.data.db.room.entity.BilibiliImportTask
import remix.myplayer.data.db.room.entity.BilibiliSource
import remix.myplayer.data.model.bilibili.BilibiliFavoriteFolder
import remix.myplayer.data.model.bilibili.BilibiliFavoriteResource
import remix.myplayer.data.model.bilibili.BilibiliPart
import remix.myplayer.data.model.bilibili.BilibiliTarget
import remix.myplayer.data.model.bilibili.BilibiliVideo
import remix.myplayer.repo.BilibiliImportRepository
import remix.myplayer.request.bilibili.BilibiliClient
import javax.inject.Inject

@HiltViewModel
class BilibiliImportViewModel @Inject constructor(
  private val client: BilibiliClient,
  private val repository: BilibiliImportRepository
) : ViewModel() {
  private val _state = MutableStateFlow(BilibiliImportUiState())
  val state = _state.asStateFlow()

  val tasks = repository.observeTasks()
  val items = repository.observeAllItems()
  val sources = repository.observeSources()
  val collectionLinks = repository.observeCollectionLinks()

  private val _shareDestination = Channel<ShareDestination>(Channel.BUFFERED)
  val shareDestination = _shareDestination.receiveAsFlow()

  init {
    viewModelScope.launch {
      repository.repairQueue()
      repository.cleanupOldTasks()
    }
  }

  fun setSingleInput(value: String) = _state.update { it.copy(singleInput = value) }
  fun setUserInput(value: String) = _state.update {
    it.copy(userInput = value, folderSearchCompleted = false)
  }
  fun setWifiOnly(value: Boolean) = _state.update { it.copy(wifiOnly = value) }

  fun acceptSharedText(text: String) {
    viewModelScope.launch {
      setLoading(true)
      runCatching { client.parseTarget(text) }
        .onSuccess { target ->
          when (target) {
            is BilibiliTarget.Video -> {
              _state.update { it.copy(singleInput = text) }
              _shareDestination.send(ShareDestination.SINGLE)
              loadVideo(text)
            }
            is BilibiliTarget.User -> {
              _state.update { it.copy(userInput = target.mid.toString()) }
              _shareDestination.send(ShareDestination.COLLECTION)
              loadUserCollections(target.mid.toString())
            }
          }
        }
        .onFailure(::setError)
      setLoading(false)
    }
  }

  fun loadVideo(text: String = state.value.singleInput) {
    viewModelScope.launch {
      setLoading(true)
      runCatching {
        val parsed = client.parseTarget(text, expectUser = false) as? BilibiliTarget.Video
          ?: error("Not a Bilibili video")
        val video = client.getVideo(parsed.value)
        val selected = parsed.value.page?.let { page ->
          video.parts.firstOrNull { it.page == page }?.let(::partKey)?.let(::setOf)
        } ?: video.parts.map(::partKey).toSet()
        _state.update { it.copy(video = video, selectedPartKeys = selected, error = null) }
      }.onFailure(::setError)
      setLoading(false)
    }
  }

  fun loadUserCollections(text: String = state.value.userInput) {
    viewModelScope.launch {
      _state.update {
        it.copy(
          loading = true,
          error = null,
          folders = emptyList(),
          selectedFolder = null,
          collectionVideos = emptyList(),
          failedResources = emptyList(),
          selectedPartKeys = emptySet(),
          parsedVideos = 0,
          totalVideos = 0,
          folderSearchCompleted = false
        )
      }
      runCatching {
        val parsed = client.parseTarget(text, expectUser = true) as? BilibiliTarget.User
          ?: error("Not a Bilibili user")
        val folders = client.getPublicFavoriteFolders(parsed.mid)
        _state.update {
          it.copy(
            folders = folders,
            selectedFolder = null,
            collectionVideos = emptyList(),
            folderSearchCompleted = true,
            error = null
          )
        }
      }.onFailure(::setError)
      setLoading(false)
    }
  }

  fun loadFavorite(folder: BilibiliFavoriteFolder, refresh: Boolean = false) {
    viewModelScope.launch {
      _state.update {
        it.copy(
          loading = true,
          selectedFolder = folder,
          collectionVideos = emptyList(),
          parsedVideos = 0,
          totalVideos = 0,
          failedResources = emptyList(),
          error = null
        )
      }
      runCatching {
        val resources = client.getFavoriteResources(folder.id)
        _state.update { it.copy(totalVideos = resources.size) }
        val semaphore = Semaphore(3)
        val resolved = resources.mapIndexed { index, resource ->
          async {
            val video = runCatching {
              semaphore.withPermit { client.getVideo(remix.myplayer.data.model.bilibili.BilibiliVideoTarget(bvid = resource.bvid)) }
            }.getOrNull()
            _state.update { it.copy(parsedVideos = it.parsedVideos + 1) }
            Triple(index, video, resource)
          }
        }.awaitAll().sortedBy { it.first }
        val videos = resolved.mapNotNull { it.second }
        val failed = resolved.filter { it.second == null }.map { it.third }
        val parts = videos.flatMap { it.parts }
        val selected = if (refresh) {
          parts.filterNot { repository.isPartInLinkedPlaylist(folder.id, it) }.map(::partKey).toSet()
        } else parts.map(::partKey).toSet()
        if (refresh) repository.markCollectionChecked(folder)
        _state.update {
          it.copy(
            collectionVideos = videos,
            failedResources = failed,
            selectedPartKeys = selected,
            error = null
          )
        }
      }.onFailure(::setError)
      setLoading(false)
    }
  }

  fun refreshCollection(link: BilibiliCollectionLink) {
    loadFavorite(BilibiliFavoriteFolder(link.favoriteId, link.mid, link.remoteTitle, 0), refresh = true)
  }

  fun retryCollectionVideo(resource: BilibiliFavoriteResource) {
    viewModelScope.launch {
      runCatching {
        val video = client.getVideo(
          remix.myplayer.data.model.bilibili.BilibiliVideoTarget(bvid = resource.bvid)
        )
        _state.update { current ->
          current.copy(
            collectionVideos = current.collectionVideos + video,
            failedResources = current.failedResources - resource,
            selectedPartKeys = current.selectedPartKeys + video.parts.map(::partKey),
            error = null
          )
        }
      }.onFailure(::setError)
    }
  }

  fun togglePart(part: BilibiliPart) {
    val key = partKey(part)
    _state.update {
      val next = it.selectedPartKeys.toMutableSet()
      if (!next.add(key)) next.remove(key)
      it.copy(selectedPartKeys = next)
    }
  }

  fun toggleVideo(video: BilibiliVideo) {
    _state.update {
      val next = it.selectedPartKeys.toMutableSet()
      val keys = video.parts.map(::partKey)
      if (keys.all(next::contains)) next.removeAll(keys.toSet()) else next.addAll(keys)
      it.copy(selectedPartKeys = next)
    }
  }

  fun createSingleTask(onCreated: (String) -> Unit) {
    val current = state.value
    val parts = current.video?.parts.orEmpty().filter { partKey(it) in current.selectedPartKeys }
    createTask(parts, BilibiliImportRepository.DEFAULT_PLAYLIST, "video", null, onCreated)
  }

  fun createCollectionTask(onCreated: (String) -> Unit) {
    val current = state.value
    val folder = current.selectedFolder ?: return
    val parts = current.collectionVideos.flatMap { it.parts }.filter { partKey(it) in current.selectedPartKeys }
    createTask(parts, folder.title, "collection", folder, onCreated)
  }

  fun cancelTask(id: String) = viewModelScope.launch { repository.cancelTask(id) }
  fun retryFailed(id: String) = viewModelScope.launch { repository.retryFailed(id) }
  fun clearTaskHistory() = viewModelScope.launch { repository.clearTaskHistory() }

  private fun createTask(
    parts: List<BilibiliPart>,
    playlist: String,
    sourceType: String,
    folder: BilibiliFavoriteFolder?,
    onCreated: (String) -> Unit
  ) {
    if (parts.isEmpty()) {
      setError(IllegalArgumentException("Select at least one part"))
      return
    }
    viewModelScope.launch {
      setLoading(true)
      runCatching {
        repository.createTask(parts, playlist, state.value.wifiOnly, sourceType, folder)
      }.onSuccess(onCreated).onFailure(::setError)
      setLoading(false)
    }
  }

  private fun setLoading(value: Boolean) = _state.update { it.copy(loading = value) }
  private fun setError(error: Throwable) = _state.update {
    it.copy(loading = false, error = error.localizedMessage ?: error.javaClass.simpleName)
  }

  companion object {
    fun partKey(part: BilibiliPart) = "${part.bvid}:${part.cid}"
  }
}

enum class ShareDestination { SINGLE, COLLECTION }

data class BilibiliImportUiState(
  val singleInput: String = "",
  val userInput: String = "",
  val loading: Boolean = false,
  val error: String? = null,
  val video: BilibiliVideo? = null,
  val folders: List<BilibiliFavoriteFolder> = emptyList(),
  val folderSearchCompleted: Boolean = false,
  val selectedFolder: BilibiliFavoriteFolder? = null,
  val collectionVideos: List<BilibiliVideo> = emptyList(),
  val failedResources: List<BilibiliFavoriteResource> = emptyList(),
  val selectedPartKeys: Set<String> = emptySet(),
  val parsedVideos: Int = 0,
  val totalVideos: Int = 0,
  val wifiOnly: Boolean = true
)
