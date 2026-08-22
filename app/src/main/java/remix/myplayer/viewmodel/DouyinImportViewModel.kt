package remix.myplayer.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import remix.myplayer.data.model.douyin.DouyinResolvedVideo
import remix.myplayer.repo.DouyinImportRepository
import remix.myplayer.request.douyin.DouyinClient
import javax.inject.Inject

@HiltViewModel
class DouyinImportViewModel @Inject constructor(
  private val client: DouyinClient,
  private val repository: DouyinImportRepository
) : ViewModel() {
  private val _state = MutableStateFlow(DouyinImportUiState())
  val state = _state.asStateFlow()
  val tasks = repository.observeTasks()
  val items = repository.observeItems()
  val sources = repository.observeSources()

  private val _openSharedVideo = Channel<Unit>(Channel.BUFFERED)
  val openSharedVideo = _openSharedVideo.receiveAsFlow()

  init {
    viewModelScope.launch {
      repository.repairQueue()
      repository.cleanup()
    }
  }

  fun setInput(value: String) = _state.update {
    it.copy(
      input = value,
      parsing = false,
      resolvingPage = false,
      video = null,
      error = null,
      requestedAwemeId = null
    )
  }

  fun setWifiOnly(value: Boolean) = _state.update { it.copy(wifiOnly = value) }

  fun acceptSharedText(text: String) {
    _state.update { it.copy(input = text) }
    viewModelScope.launch { _openSharedVideo.send(Unit) }
    parse()
  }

  fun parse() {
    val input = state.value.input
    viewModelScope.launch {
      _state.update {
        it.copy(parsing = true, error = null, video = null, requestedAwemeId = null)
      }
      runCatching { client.parseTarget(input) }
        .onSuccess { id ->
          _state.update {
            it.copy(
              parsing = false,
              resolvingPage = true,
              requestedAwemeId = id,
              resolverToken = it.resolverToken + 1
            )
          }
        }
        .onFailure(::setError)
    }
  }

  fun onPageResolved(video: DouyinResolvedVideo) {
    val expected = state.value.requestedAwemeId ?: return
    if (video.awemeId != expected) {
      setError(IllegalStateException("The page resolved a different Douyin video"))
      return
    }
    runCatching { repository.validate(video) }
      .onSuccess {
        _state.update { it.copy(resolvingPage = false, video = video, error = null) }
      }
      .onFailure(::setError)
  }

  fun onPageError(error: Throwable) = setError(error)

  fun createTask(onCreated: (String) -> Unit) {
    val video = state.value.video ?: return
    viewModelScope.launch {
      _state.update { it.copy(creatingTask = true, error = null) }
      runCatching { repository.createTask(video, state.value.wifiOnly) }
        .onSuccess(onCreated)
        .onFailure(::setError)
      _state.update { it.copy(creatingTask = false) }
    }
  }

  fun cancelTask(id: String) = viewModelScope.launch { repository.cancelTask(id) }
  fun retryFailed(id: String) = viewModelScope.launch { repository.retryFailed(id) }
  fun clearTaskHistory() = viewModelScope.launch { repository.clearTaskHistory() }

  private fun setError(error: Throwable) = _state.update {
    it.copy(
      parsing = false,
      resolvingPage = false,
      creatingTask = false,
      requestedAwemeId = null,
      error = error.localizedMessage ?: error.javaClass.simpleName
    )
  }
}

data class DouyinImportUiState(
  val input: String = "",
  val parsing: Boolean = false,
  val resolvingPage: Boolean = false,
  val creatingTask: Boolean = false,
  val requestedAwemeId: String? = null,
  val resolverToken: Long = 0,
  val video: DouyinResolvedVideo? = null,
  val error: String? = null,
  val wifiOnly: Boolean = true
)
