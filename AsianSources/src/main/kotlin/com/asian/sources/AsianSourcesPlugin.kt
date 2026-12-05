package com.asian.sources

import android.content.Context
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class AsianSourcesPlugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI(Asia2TVProviderV2())
        registerMainAPI(FiveTVProvider())
        registerMainAPI(CimaLightAsianProvider())
        registerMainAPI(AsiaShowProvider())
    }
}
