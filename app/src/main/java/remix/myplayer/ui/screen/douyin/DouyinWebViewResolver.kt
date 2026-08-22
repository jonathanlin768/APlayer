package remix.myplayer.ui.screen.douyin

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.ServiceWorkerController
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewMediaIntegrityApiStatusConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import remix.myplayer.data.db.room.entity.ExternalImportFailure
import remix.myplayer.data.model.douyin.DouyinException
import remix.myplayer.data.model.douyin.DouyinMediaUrl
import remix.myplayer.data.model.douyin.DouyinResolvedVideo
import remix.myplayer.request.douyin.DouyinClient
import java.util.concurrent.atomic.AtomicBoolean

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun DouyinWebViewResolver(
  awemeId: String,
  token: Long,
  onResolved: (DouyinResolvedVideo) -> Unit,
  onError: (Throwable) -> Unit
) {
  var activeWebView by remember(token) { mutableStateOf<WebView?>(null) }
  val mainHandler = remember(token) { Handler(Looper.getMainLooper()) }

  AndroidView(
    modifier = Modifier.size(1.dp),
    factory = { context ->
      if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) ||
        !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
        mainHandler.post {
          onError(
            DouyinException(
              "The installed Android WebView is too old for safe Douyin parsing",
              ExternalImportFailure.WEBVIEW_UNSUPPORTED
            )
          )
        }
        return@AndroidView WebView(context).also { activeWebView = it }
      }

      val completed = AtomicBoolean(false)
      val collector = DouyinPageCollector(awemeId)
      lateinit var webView: WebView
      fun complete(video: DouyinResolvedVideo) {
        if (completed.compareAndSet(false, true)) onResolved(video)
      }
      fun fail(error: Throwable) {
        if (completed.compareAndSet(false, true)) onError(error)
      }
      fun tryComplete(allowVideoFallback: Boolean = false) {
        collector.build(allowVideoFallback)?.let(::complete)
      }

      webView = WebView(context).apply {
        activeWebView = this
        if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
          runCatching { WebViewCompat.setProfile(this, PROFILE_NAME) }
        }
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.setSupportMultipleWindows(false)
        settings.mediaPlaybackRequiresUserGesture = false
        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
        settings.userAgentString = DouyinClient.USER_AGENT
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
          WebSettingsCompat.setUserAgentMetadata(settings, mobileUserAgentMetadata())
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
          WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEBVIEW_MEDIA_INTEGRITY_API_STATUS)) {
          WebSettingsCompat.setWebViewMediaIntegrityApiStatus(
            settings,
            WebViewMediaIntegrityApiStatusConfig.Builder(
              WebViewMediaIntegrityApiStatusConfig.WEBVIEW_MEDIA_INTEGRITY_API_DISABLED
            ).build()
          )
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)

        webChromeClient = object : WebChromeClient() {
          override fun onPermissionRequest(request: PermissionRequest) = request.deny()
          override fun onCreateWindow(
            view: WebView?,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: android.os.Message?
          ): Boolean = false
        }
        webViewClient = object : WebViewClient() {
          override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            !isAllowedPage(request.url)

          @Deprecated("Deprecated in Android")
          override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
            !runCatching { isAllowedPage(Uri.parse(url)) }.getOrDefault(false)

          override fun shouldInterceptRequest(
            view: WebView,
            request: WebResourceRequest
          ): WebResourceResponse? {
            collector.acceptMedia(request.url.toString())
            mainHandler.post { tryComplete() }
            return null
          }

          override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            if (!runCatching { isAllowedPage(Uri.parse(url)) }.getOrDefault(false)) {
              view.stopLoading()
              fail(DouyinException("Blocked navigation outside Douyin"))
            }
          }

          override fun onPageFinished(view: WebView, url: String) {
            mainHandler.postDelayed({
              if (!completed.get()) {
                view.evaluateJavascript(VERIFICATION_SCRIPT) { result ->
                  if (result == "true") {
                    fail(
                      DouyinException(
                        "Douyin requires verification; login and CAPTCHA flows are not supported",
                        ExternalImportFailure.VERIFICATION_REQUIRED
                      )
                    )
                  } else {
                    tryComplete(allowVideoFallback = true)
                  }
                }
              }
            }, AUDIO_WAIT_MS)
          }

          @Deprecated("Deprecated in Android")
          override fun onReceivedError(
            view: WebView,
            errorCode: Int,
            description: String,
            failingUrl: String
          ) {
            if (failingUrl.startsWith("https://jingxuan.douyin.com/m/video/")) {
              fail(
                DouyinException(
                  "Unable to load the Douyin page: $description",
                  ExternalImportFailure.TEMPORARY_PARSE_FAILURE,
                  retryable = true
                )
              )
            }
          }
        }
      }

      val origins = setOf("https://jingxuan.douyin.com")
      WebViewCompat.addWebMessageListener(
        webView,
        BRIDGE_NAME,
        origins
      ) { _, message, sourceOrigin, isMainFrame, _ ->
        if (isMainFrame && sourceOrigin.toString() in origins &&
          message.type == WebMessageCompat.TYPE_STRING) {
          collector.acceptMessage(message.data.orEmpty())
          tryComplete(allowVideoFallback = true)
        }
      }
      WebViewCompat.addDocumentStartJavaScript(webView, bridgeScript(awemeId), origins)
      mainHandler.postDelayed({
        if (!completed.get()) {
          fail(
            DouyinException(
              "Timed out while resolving the public Douyin page",
              ExternalImportFailure.TEMPORARY_PARSE_FAILURE,
              retryable = true
            )
          )
        }
      }, RESOLVE_TIMEOUT_MS)
      clearBeforeLoad(webView, "https://jingxuan.douyin.com/m/video/$awemeId")
      webView
    }
  )

  DisposableEffect(token) {
    onDispose {
      mainHandler.removeCallbacksAndMessages(null)
      activeWebView?.let(::clearWebViewSession)
      activeWebView = null
    }
  }
}

internal class DouyinPageCollector(private val expectedId: String) {
  private val json = Json { ignoreUnknownKeys = true }
  private var metadata: Metadata? = null
  private val audio = linkedMapOf<String, DouyinMediaUrl>()
  private val video = linkedMapOf<String, DouyinMediaUrl>()

  fun acceptMessage(value: String) {
    val root = runCatching { json.parseToJsonElement(value).jsonObject }.getOrNull() ?: return
    when (root["type"]?.jsonPrimitive?.contentOrNull) {
      "media" -> root["url"]?.jsonPrimitive?.contentOrNull?.let { url ->
        acceptMedia(
          url,
          root["contentLength"]?.jsonPrimitive?.longOrNull ?: 0L,
          root["kind"]?.jsonPrimitive?.contentOrNull
        )
      }
      "meta" -> {
        val id = root["awemeId"]?.jsonPrimitive?.contentOrNull ?: return
        if (id != expectedId) return
        metadata = Metadata(
          description = root["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
          author = root["author"]?.jsonPrimitive?.contentOrNull.orEmpty(),
          durationSeconds = ((root["durationMs"]?.jsonPrimitive?.longOrNull ?: 0L) / 1000L),
          artworkUrl = root["artworkUrl"]?.jsonPrimitive?.contentOrNull,
          isPrivate = root["isPrivate"]?.jsonPrimitive?.booleanOrNull == true,
          isPaid = root["isPaid"]?.jsonPrimitive?.booleanOrNull == true,
          isImagePost = root["isImagePost"]?.jsonPrimitive?.booleanOrNull == true,
          isLive = root["isLive"]?.jsonPrimitive?.booleanOrNull == true
        )
      }
    }
  }

  fun acceptMedia(value: String, contentLength: Long = 0L, hintedKind: String? = null) {
    val url = value.toHttpUrlOrNull() ?: return
    val host = url.host.lowercase()
    if (url.scheme != "https" || !(host == "douyinvod.com" || host.endsWith(".douyinvod.com"))) return
    val path = url.encodedPath.lowercase()
    when {
      hintedKind == "audio" || (path.contains("media-audio") && path.contains("mp4a")) ->
        audio.putIfAbsent(url.toString(), DouyinMediaUrl(url.toString(), contentLength))
      hintedKind == "video" || path.contains("media-video") || path.contains("/video/") ->
        video.putIfAbsent(url.toString(), DouyinMediaUrl(url.toString(), contentLength))
    }
  }

  fun build(allowVideoFallback: Boolean): DouyinResolvedVideo? {
    val meta = metadata ?: return null
    if (!meta.isPrivate && !meta.isPaid && !meta.isImagePost && !meta.isLive &&
      audio.isEmpty() && (!allowVideoFallback || video.isEmpty())) return null
    return DouyinResolvedVideo(
      awemeId = expectedId,
      description = meta.description,
      author = meta.author,
      durationSeconds = meta.durationSeconds,
      artworkUrl = meta.artworkUrl,
      audioUrls = audio.values.toList(),
      videoUrls = video.values.toList(),
      isPrivate = meta.isPrivate,
      isPaid = meta.isPaid,
      isImagePost = meta.isImagePost,
      isLive = meta.isLive
    )
  }

  private data class Metadata(
    val description: String,
    val author: String,
    val durationSeconds: Long,
    val artworkUrl: String?,
    val isPrivate: Boolean,
    val isPaid: Boolean,
    val isImagePost: Boolean,
    val isLive: Boolean
  )
}

private fun bridgeScript(awemeId: String): String = """
  (() => {
    'use strict';
    const expected = '$awemeId';
    const sentMedia = new Set();
    const post = value => {
      try { window.$BRIDGE_NAME.postMessage(JSON.stringify(value)); } catch (_) {}
    };
    const media = (url, kind = '', contentLength = 0) => {
      if (typeof url !== 'string' || sentMedia.has(url)) return;
      if (/^https:\/\/[^/]*douyinvod\.com\//i.test(url) &&
        (/media-(audio|video)/i.test(url) || /\/video\//i.test(url))) {
        sentMedia.add(url); post({type: 'media', url, kind, contentLength});
      }
    };
    const urls = value => {
      if (!value) return [];
      if (Array.isArray(value)) return value.filter(v => typeof v === 'string');
      return (value.url_list || value.urlList || []).filter(v => typeof v === 'string');
    };
    const emit = item => {
      if (!item) return false;
      if (String(item.gid || '') === expected && typeof item.video_model === 'string') {
        let model = {};
        try { model = JSON.parse(item.video_model); } catch (_) {}
        const streams = Array.isArray(model.video_list) ? model.video_list : [];
        streams.forEach(stream => {
          const length = Number(stream?.video_meta?.size || 0);
          media(stream?.main_url, 'video', length);
          media(stream?.backup_url, 'video', length);
        });
        post({
          type: 'meta',
          awemeId: expected,
          description: String(item.title || item.abstract || ''),
          author: String(item.media_user?.screen_name || ''),
          durationMs: Math.round(Number(model.video_duration || 0) * 1000),
          artworkUrl: String(item.cover_image_url || ''),
          isPrivate: false,
          isPaid: Boolean(item.is_paid || item.is_charge),
          isImagePost: String(model.media_type || 'video') !== 'video',
          isLive: false
        });
        return true;
      }
      if (String(item.aweme_id || item.awemeId || '') !== expected) return false;
      const author = item.author || {};
      const status = item.status || {};
      const video = item.video || {};
      [...urls(video.play_addr), ...urls(video.playAddr), ...urls(video.download_addr)].forEach(media);
      post({
        type: 'meta',
        awemeId: expected,
        description: String(item.desc || item.description || ''),
        author: String(author.nickname || author.name || ''),
        durationMs: Number(item.duration || video.duration || 0),
        artworkUrl: urls(video.cover)[0] || urls(video.origin_cover)[0] || '',
        isPrivate: Boolean(item.is_private || status.is_private || status.private_status === 1),
        isPaid: Boolean(item.is_charge === true || item.is_paid === true || item.series_paid === true ||
          item.charge_info?.is_charge === true || Number(item.charge_info?.price || 0) > 0),
        isImagePost: Boolean(item.images || item.image_post_info || Number(item.aweme_type) === 68),
        isLive: Boolean(item.live_room || item.live_replay || Number(item.aweme_type) === 101)
      });
      return true;
    };
    const walk = (root, depth = 0, seen = new WeakSet()) => {
      if (!root || typeof root !== 'object' || depth > 9 || seen.has(root)) return false;
      seen.add(root);
      if (emit(root)) return true;
      let count = 0;
      for (const key of Object.keys(root)) {
        if (++count > 300) break;
        try { if (walk(root[key], depth + 1, seen)) return true; } catch (_) {}
      }
      return false;
    };
    const inspect = value => { try { walk(value); } catch (_) {} };
    const nativeFetch = window.fetch;
    if (nativeFetch) window.fetch = function(...args) {
      return nativeFetch.apply(this, args).then(response => {
        try { response.clone().json().then(inspect).catch(() => {}); } catch (_) {}
        return response;
      });
    };
    const nativeOpen = XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open = function(...args) {
      this.addEventListener('load', () => {
        try { if (typeof this.responseText === 'string') inspect(JSON.parse(this.responseText)); } catch (_) {}
      });
      return nativeOpen.apply(this, args);
    };
    const scan = () => {
      try {
        inspect(window._ROUTER_DATA);
        inspect(window._SSR_DATA);
        inspect(window.__UNIVERSAL_DATA_FOR_REHYDRATION__);
        performance.getEntriesByType('resource').forEach(entry => media(entry.name));
        document.querySelectorAll('script').forEach(script => {
          const text = script.textContent || '';
          if (text.length < 8000000 && (text.includes(expected) || script.id === 'RENDER_DATA')) {
            try { inspect(JSON.parse(text)); } catch (_) {
              try { inspect(JSON.parse(decodeURIComponent(text))); } catch (_) {}
            }
          }
        });
      } catch (_) {}
    };
    document.addEventListener('DOMContentLoaded', scan);
    let rounds = 0;
    const timer = setInterval(() => { scan(); if (++rounds > 25) clearInterval(timer); }, 750);
  })();
""".trimIndent()

private fun isAllowedPage(uri: Uri): Boolean {
  if (uri.scheme != "https") return false
  return uri.host?.lowercase() == "jingxuan.douyin.com"
}

private fun clearWebViewSession(webView: WebView) {
  val usedProfile = if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
    runCatching { WebViewCompat.getProfile(webView) }.getOrNull()
  } else null
  webView.stopLoading()
  webView.clearHistory()
  webView.clearFormData()
  webView.clearCache(true)
  webView.removeAllViews()
  webView.destroy()
  if (usedProfile != null && usedProfile.name != Profile.DEFAULT_PROFILE_NAME) {
    usedProfile.cookieManager.removeAllCookies(null)
    usedProfile.webStorage.deleteAllData()
    runCatching { ProfileStore.getInstance().deleteProfile(usedProfile.name) }
  } else {
    CookieManager.getInstance().removeAllCookies(null)
    CookieManager.getInstance().flush()
    WebStorage.getInstance().deleteAllData()
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
      runCatching {
        ServiceWorkerController.getInstance().serviceWorkerWebSettings.apply {
          allowContentAccess = false
          allowFileAccess = false
          blockNetworkLoads = false
          cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
        }
      }
    }
  }
}

private fun clearBeforeLoad(webView: WebView, url: String) {
  webView.clearCache(true)
  val profile = if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) {
    runCatching { WebViewCompat.getProfile(webView) }.getOrNull()
  } else null
  val cookies = profile?.cookieManager ?: CookieManager.getInstance()
  (profile?.webStorage ?: WebStorage.getInstance()).deleteAllData()
  if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
    runCatching {
      (profile?.serviceWorkerController ?: ServiceWorkerController.getInstance())
        .serviceWorkerWebSettings.apply {
          allowContentAccess = false
          allowFileAccess = false
          cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
        }
    }
  }
  cookies.removeAllCookies {
    webView.post {
      runCatching { webView.loadUrl(url) }
    }
  }
}

private const val BRIDGE_NAME = "aplayerDouyin"
private const val PROFILE_NAME = "aplayer_douyin_anonymous"
private const val AUDIO_WAIT_MS = 8_000L
private const val RESOLVE_TIMEOUT_MS = 30_000L
private const val VERIFICATION_SCRIPT =
  "(() => /验证码|安全验证|访问过于频繁|captcha|verify/i.test((document.title || '') + ' ' + (document.body?.innerText || '')))()"

private fun mobileUserAgentMetadata(): UserAgentMetadata {
  fun brand(name: String, version: String) = UserAgentMetadata.BrandVersion.Builder()
    .setBrand(name)
    .setMajorVersion(version.substringBefore('.'))
    .setFullVersion(version)
    .build()
  val chromeVersion = "133.0.6943.137"
  return UserAgentMetadata.Builder()
    .setBrandVersionList(
      listOf(
        brand("Not(A:Brand", "99.0.0.0"),
        brand("Google Chrome", chromeVersion),
        brand("Chromium", chromeVersion)
      )
    )
    .setFullVersion(chromeVersion)
    .setPlatform("Android")
    .setPlatformVersion("14.0.0")
    .setArchitecture("")
    .setModel("")
    .setMobile(true)
    .setBitness(UserAgentMetadata.BITNESS_DEFAULT)
    .setWow64(false)
    .build()
}
