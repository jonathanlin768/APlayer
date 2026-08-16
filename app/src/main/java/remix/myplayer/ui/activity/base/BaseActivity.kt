package remix.myplayer.ui.activity.base

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import com.hjq.permissions.Permission
import com.hjq.permissions.XXPermissions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import remix.myplayer.BuildConfig
import remix.myplayer.R
import remix.myplayer.helper.AudioTagWriter
import remix.myplayer.helper.AudioTagWriter.PendingWriteRequest
import remix.myplayer.helper.LanguageHelper.setLocal
import remix.myplayer.service.MusicService
import remix.myplayer.ui.nav.MessageNotifier
import remix.myplayer.util.PermissionUtil
import remix.myplayer.util.Util
import timber.log.Timber

/**
 * Created by Remix on 2016/3/16.
 */
@SuppressLint("Registered")
open class BaseActivity : ComponentActivity(), CoroutineScope by MainScope() {

  private var isDestroyed = false
  private var necessaryPermissionRequestStarted = false
  private var necessaryPermissionRequestInFlight = false
  var isForeground = false
    private set

  @JvmField
  protected var hasPermission = false

  val deleteSongLauncher =
    registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
      Timber.v("deleteSongLauncher resultCode: ${it.resultCode} data: ${it.data}")
      if (it.resultCode == RESULT_OK) {
        MessageNotifier.show(R.string.delete_success)
      } else {
        MessageNotifier.show(R.string.grant_delete_permission_tip)
      }
    }

  val writeSongLauncher =
    registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
      Timber.v("writeSongLauncher resultCode: ${it.resultCode} data: ${it.data}")
      lifecycleScope.launch {
        try {
          AudioTagWriter.saveAudioTag(this@BaseActivity, pendingWriteRequest ?: return@launch)
        } catch (e: Exception) {
          MessageNotifier.show(R.string.save_error_arg, e.toString())
        }
      }
    }

  var pendingWriteRequest: PendingWriteRequest? = null

  override fun onCreate(savedInstanceState: Bundle?) {
    hasPermission = PermissionUtil.hasNecessaryPermission()
    necessaryPermissionRequestStarted =
      savedInstanceState?.getBoolean(STATE_NECESSARY_PERMISSION_REQUEST_STARTED) ?: false
    necessaryPermissionRequestInFlight =
      savedInstanceState?.getBoolean(STATE_NECESSARY_PERMISSION_REQUEST_IN_FLIGHT) ?: false
    //严格模式
    if (BuildConfig.DEBUG) {
//      StrictMode.setThreadPolicy(new StrictMode.ThreadPolicy.Builder()
//          .detectDiskReads()
//          .detectDiskWrites()
//          .detectNetwork()
//          .detectCustomSlowCalls()
//          .penaltyLog()
//          .build());
//      StrictMode.setVmPolicy(new StrictMode.VmPolicy.Builder()
//          .detectAll()
//          .penaltyLog()
//          .penaltyDropBox()
//          .build());
    }
    super.onCreate(savedInstanceState)
    //    //除PlayerActivity外静止横屏
//    if (!this.getClass().getSimpleName().equals(PlayerActivity.class.getSimpleName())) {
//      setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
//    } else{
//      setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
//    }
  }

  override fun onSaveInstanceState(outState: Bundle) {
    outState.putBoolean(
      STATE_NECESSARY_PERMISSION_REQUEST_STARTED,
      necessaryPermissionRequestStarted
    )
    outState.putBoolean(
      STATE_NECESSARY_PERMISSION_REQUEST_IN_FLIGHT,
      necessaryPermissionRequestInFlight
    )
    super.onSaveInstanceState(outState)
  }

  override fun onDestroy() {
    super.onDestroy()
    isDestroyed = true
  }

  override fun isDestroyed(): Boolean {
    return super.isDestroyed()
  }

  @SuppressLint("CheckResult")
  override fun onResume() {
    super.onResume()
    isForeground = true
    hasPermission = PermissionUtil.hasNecessaryPermission()
    if (!hasPermission && !necessaryPermissionRequestStarted) {
      necessaryPermissionRequestStarted = true
      necessaryPermissionRequestInFlight = true
      XXPermissions.with(this)
        .permission(*NECESSARY_PERMISSIONS)
        .request { _, allGranted ->
          necessaryPermissionRequestInFlight = false
          Timber.v("request necessary permission: $allGranted")
          if (allGranted != hasPermission) {
            hasPermission = allGranted
            val intent = Intent(MusicService.PERMISSION_CHANGE)
            intent.putExtra(BaseMusicActivity.EXTRA_PERMISSION, allGranted)
            Util.sendLocalBroadcast(intent)
          }
          onNecessaryPermissionRequestFinished()
        }
    } else if (hasPermission || !necessaryPermissionRequestInFlight) {
      onNecessaryPermissionRequestFinished()
    }
  }

  /** Called only when no media permission dialog is active. */
  protected open fun onNecessaryPermissionRequestFinished() = Unit

  override fun onPause() {
    super.onPause()
    isForeground = false
  }

  override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
    super.onActivityResult(requestCode, resultCode, data)
//    when (requestCode) {
//      AudioTag.REQUEST_WRITE_PERMISSION ->
//        if (resultCode == Activity.RESULT_OK) {
//          audioTag?.saveTag()
//          audioTag = null
//        } else {
//          ToastUtil.show(this, R.string.grant_write_permission_tip)
//        }
//
//      MediaStoreUtil.REQUEST_DELETE_PERMISSION ->
//        if (resultCode == RESULT_OK) {
//          toDeleteSongs?.let {
//            MediaStoreUtil.deleteSource(this, it[0])
//            it.removeAt(0)
//            if (it.isNotEmpty()) {
//              MediaStoreUtil.deleteSource(this, it[0])
//            }
//          }
//        } else {
//          ToastUtil.show(this, R.string.grant_delete_permission_tip)
//        }
//    }
  }

  override fun attachBaseContext(newBase: Context) {
    super.attachBaseContext(setLocal(newBase))
  }

  companion object {

    const val EXTRA_COVER = "extra_cover"

    private const val STATE_NECESSARY_PERMISSION_REQUEST_STARTED =
      "necessary_permission_request_started"
    private const val STATE_NECESSARY_PERMISSION_REQUEST_IN_FLIGHT =
      "necessary_permission_request_in_flight"

    val NECESSARY_PERMISSIONS =
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(Permission.READ_MEDIA_AUDIO)
      } else if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
        arrayOf(
          Permission.READ_EXTERNAL_STORAGE,
          Permission.WRITE_EXTERNAL_STORAGE
        )
      } else {
        arrayOf(Permission.READ_EXTERNAL_STORAGE)
      }
  }
}
