package com.asian.sources

import android.content.Context
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class CimaLightPlugin : Plugin() {
    override fun load(context: Context) {
        registerMainAPI(CimaLightAsianProvider())
    }
}
