package remix.myplayer.request.external

import remix.myplayer.data.model.external.ExternalImportProvider
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ExternalImportProviderRegistry @Inject constructor(
  bilibiliProvider: BilibiliProvider,
  douyinProvider: DouyinProvider
) {
  private val providers: Map<String, ExternalImportProvider> =
    listOf(bilibiliProvider, douyinProvider).associateBy { it.platform }

  fun require(platform: String): ExternalImportProvider =
    providers[platform] ?: error("No external import provider for $platform")
}
