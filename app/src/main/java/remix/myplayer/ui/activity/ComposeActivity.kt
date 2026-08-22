package remix.myplayer.ui.activity

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.gestures.snapTo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.rememberNavController
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import remix.myplayer.BuildConfig
import remix.myplayer.ui.activity.base.BaseMusicActivity
import remix.myplayer.ui.nav.AppNav
import remix.myplayer.ui.nav.LocalNavController
import remix.myplayer.ui.nav.playingScreenDeepLink
import remix.myplayer.ui.theme.APlayerTheme
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.theme.LocalThemeController
import remix.myplayer.ui.theme.ProvideAppFontScale
import remix.myplayer.ui.theme.ThemeController
import remix.myplayer.util.ThemeUtil
import remix.myplayer.viewmodel.LibraryViewModel
import remix.myplayer.viewmodel.BilibiliImportViewModel
import remix.myplayer.viewmodel.DouyinImportViewModel
import remix.myplayer.viewmodel.MainViewModel
import remix.myplayer.viewmodel.PlaybackViewModel
import remix.myplayer.viewmodel.PlayingScreenValue
import remix.myplayer.viewmodel.ProvideViewModels
import remix.myplayer.viewmodel.settingViewModel
import timber.log.Timber
import javax.inject.Inject

@AndroidEntryPoint
class ComposeActivity : BaseMusicActivity() {

  private var notificationPermissionRequestStarted = false
  private var notificationPermissionRequestInFlight = false

  private val notificationPermissionLauncher =
    registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
      notificationPermissionRequestInFlight = false
      Timber.v("request notification permission granted: $granted")
    }

  private val libraryViewModel: LibraryViewModel by viewModels()
  private val playbackViewModel: PlaybackViewModel by viewModels()
  private val mainViewModel: MainViewModel by viewModels()
  private val bilibiliImportViewModel: BilibiliImportViewModel by viewModels()
  private val douyinImportViewModel: DouyinImportViewModel by viewModels()

  @Inject
  lateinit var themeController: ThemeController

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    notificationPermissionRequestStarted =
      savedInstanceState?.getBoolean(STATE_NOTIFICATION_PERMISSION_REQUEST_STARTED) ?: false
    notificationPermissionRequestInFlight =
      savedInstanceState?.getBoolean(STATE_NOTIFICATION_PERMISSION_REQUEST_IN_FLIGHT) ?: false

    addMusicServiceEventListener(libraryViewModel)
    addMusicServiceEventListener(playbackViewModel)

    enableEdgeToEdge(
      navigationBarStyle = SystemBarStyle.auto(
        android.graphics.Color.WHITE,
        android.graphics.Color.WHITE
      )
    )
    setContent {
      AppCompositionLocalProvider(themeController) {
        val theme = LocalTheme.current
        val color = if (theme.coloredNaviBar) {
          theme.primary
        } else {
          Color.White
        }
        // TODO
        window.navigationBarColor = color.toArgb()
        ThemeUtil.setLightNavigationBarAuto(this, theme.isPrimaryLight)

        APlayerTheme {
          AppNav()
        }
      }
    }

    if (BuildConfig.FLAVOR == "normal") {
      lifecycleScope.launch {
        mainViewModel.checkInAppUpdate()
      }
    }
  }

  override fun onDestroy() {
    super.onDestroy()
  }

  override fun onSaveInstanceState(outState: Bundle) {
    outState.putBoolean(
      STATE_NOTIFICATION_PERMISSION_REQUEST_STARTED,
      notificationPermissionRequestStarted
    )
    outState.putBoolean(
      STATE_NOTIFICATION_PERMISSION_REQUEST_IN_FLIGHT,
      notificationPermissionRequestInFlight
    )
    super.onSaveInstanceState(outState)
  }

  override fun onNecessaryPermissionRequestFinished() {
    if (
      Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
      ContextCompat.checkSelfPermission(
        this,
        Manifest.permission.POST_NOTIFICATIONS
      ) != PackageManager.PERMISSION_GRANTED &&
      !notificationPermissionRequestStarted &&
      !notificationPermissionRequestInFlight
    ) {
      notificationPermissionRequestStarted = true
      notificationPermissionRequestInFlight = true
      notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
  }

  override fun onResume() {
    super.onResume()
    handleIntent()
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    // singleTop may deliver a share while this activity is already resumed, in which case
    // onResume is not called again.
    setIntent(intent)
    handleIntent()
  }

  override fun onConfigurationChanged(newConfig: Configuration) {
    super.onConfigurationChanged(newConfig)
    themeController.onSystemThemeChanged(newConfig.uiMode)
  }

  private fun handleIntent() {
    if (intent?.action == Intent.ACTION_SEND && intent?.type == "text/plain") {
      intent?.getStringExtra(Intent.EXTRA_TEXT)?.takeIf(String::isNotBlank)?.let {
        if (DOUYIN_SHARE_HOST.containsMatchIn(it)) {
          douyinImportViewModel.acceptSharedText(it)
        } else {
          bilibiliImportViewModel.acceptSharedText(it)
        }
      }
      // ACTION_SEND is a one-shot event. Clear it before parsing finishes so recreation cannot repeat it.
      intent = Intent()
      return
    }
    intent?.data?.let {
      when (it.scheme) {
        playingScreenDeepLink.scheme -> {
          Timber.v("deepLink")
          lifecycleScope.launch {
            val state = mainViewModel.playingScreenState
            snapshotFlow {
              state.anchors.hasPositionFor(PlayingScreenValue.Expanded)
            }.filter { it }.first()
            state.snapTo(PlayingScreenValue.Expanded)
          }
        }

        else -> {
          lifecycleScope.launch {
            delay(500)
            libraryViewModel.playFromUri(it)
          }
          intent = Intent()
        }
      }
    }
  }

  companion object {
    private const val STATE_NOTIFICATION_PERMISSION_REQUEST_STARTED =
      "notification_permission_request_started"
    private const val STATE_NOTIFICATION_PERMISSION_REQUEST_IN_FLIGHT =
      "notification_permission_request_in_flight"
    private val DOUYIN_SHARE_HOST =
      Regex("(?:v\\.douyin\\.com|(?:www\\.)?douyin\\.com|(?:www|m)\\.iesdouyin\\.com)", RegexOption.IGNORE_CASE)
  }
}

@Composable
fun AppCompositionLocalProvider(
  themeController: ThemeController,
  content: @Composable (() -> Unit)
) {
  CompositionLocalProvider(
    LocalThemeController provides themeController,
    LocalTheme provides themeController.appTheme,
    LocalNavController provides rememberNavController()
  ) {
    ProvideViewModels {
      val settingState by settingViewModel.settingsState.collectAsStateWithLifecycle()
      ProvideAppFontScale(settingState.common.uiFontScale) {
        content()
      }
    }
  }
}
