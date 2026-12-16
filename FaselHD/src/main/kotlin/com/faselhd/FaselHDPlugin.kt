package com.faselhd

import android.content.Context
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin
import com.lagradost.cloudstream3.plugins.Plugin

@CloudstreamPlugin
class FaselHDPlugin : Plugin() {
    override fun load(context: Context) {
        appContext = context.applicationContext ?: context
        registerMainAPI(FaselHD())
    }

    companion object {
        @Volatile
        var appContext: Context? = null
            private set
    }
}
