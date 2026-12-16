package com.faselhd

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * A single browser session for FaselHD's public pages.
 *
 * HTTP remains the fast path in the provider. This session is only used when
 * the server requires a JavaScript-capable browser or when the public AJAX
 * search endpoint rejects a plain HTTP request. It does not click, solve, or
 * evade CAPTCHA or account/subscription checks.
 */
internal object SiteWeb {
    private val gate = Mutex()
    @Volatile private var browser: WebView? = null
    @Volatile private var homeLoaded = false

    private class JavascriptReply {
        val pending = ConcurrentHashMap<String, CompletableDeferred<String>>()

        @JavascriptInterface
        fun finish(requestId: String, value: String?) {
            pending.remove(requestId)?.complete(value.orEmpty())
        }
    }

    private val reply = JavascriptReply()
    private val requestIds = AtomicLong()
    @Volatile var userAgent: String = ""

    suspend fun load(
        context: Context,
        url: String,
        referer: String?,
        timeoutMs: Long,
        postBody: String? = null
    ): String? = gate.withLock {
        withContext(Dispatchers.Main) {
            val view = browser ?: createBrowser(context.applicationContext ?: context).also {
                browser = it
            }

            if (!homeLoaded) {
                val home = openPage(view, "https://www.faselhd.cc/", null, timeoutMs)
                if (home.isNullOrBlank()) return@withContext null
                homeLoaded = true
            }

            if (postBody != null) {
                return@withContext exchange(
                    view, "POST", url, postBody, minOf(timeoutMs, 25_000L)
                )
            }

            val response = exchange(view, "GET", url, null, minOf(timeoutMs, 20_000L))
            if (isRealSitePage(response)) return@withContext response

            openPage(view, url, referer, timeoutMs).also { html ->
                if (!html.isNullOrBlank()) homeLoaded = true
            }
        }
    }

    private suspend fun exchange(
        view: WebView,
        method: String,
        url: String,
        body: String?,
        timeoutMs: Long
    ): String? {
        val result = CompletableDeferred<String>()
        val requestId = requestIds.incrementAndGet().toString()
        reply.pending[requestId] = result
        val js = buildString {
            append("(function(){try{")
            append("var r=new XMLHttpRequest();")
            append("r.open(").append(JSONObject.quote(method)).append(",")
                .append(JSONObject.quote(url)).append(",true);")
            append("r.withCredentials=true;")
            append("r.setRequestHeader('X-Requested-With','XMLHttpRequest');")
            if (method == "POST") {
                append("r.setRequestHeader('Content-Type','application/x-www-form-urlencoded; charset=UTF-8');")
            }
            append("r.onload=function(){")
            append("window.FaselReply.finish(").append(JSONObject.quote(requestId))
                .append(",(r.status>=200&&r.status<400)?r.responseText:'');")
            append("};")
            append("r.onerror=function(){window.FaselReply.finish(")
                .append(JSONObject.quote(requestId)).append(",'');};")
            append("r.send(").append(body?.let(JSONObject::quote) ?: "null").append(");")
            append("}catch(e){window.FaselReply.finish(")
                .append(JSONObject.quote(requestId)).append(",'');}})();")
        }
        try {
            view.evaluateJavascript(js, null)
        } catch (_: Exception) {
            reply.pending.remove(requestId)
            return null
        }
        return try {
            withTimeoutOrNull(timeoutMs) { result.await() }?.takeIf { it.isNotBlank() }
        } finally {
            reply.pending.remove(requestId)
        }
    }

    private suspend fun openPage(
        view: WebView,
        url: String,
        referer: String?,
        timeoutMs: Long
    ): String? {
        val loaded = CompletableDeferred<Unit>()
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, pageUrl: String) {
                if (!loaded.isCompleted) loaded.complete(Unit)
            }
        }
        val headers = buildMap {
            if (!referer.isNullOrBlank()) put("Referer", referer)
        }
        try {
            view.loadUrl(url, headers)
        } catch (_: Exception) {
            return null
        }

        if (withTimeoutOrNull(timeoutMs) { loaded.await() } == null) return null
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val html = readDocument(view)
            if (isRealSitePage(html)) {
                userAgent = runCatching { view.settings.userAgentString }.getOrDefault("")
                runCatching { CookieManager.getInstance().flush() }
                return html
            }
            delay(500)
        }
        return null
    }

    private suspend fun readDocument(view: WebView): String? =
        withTimeoutOrNull(4_000L) {
            suspendCancellableCoroutine { continuation ->
                try {
                    view.evaluateJavascript(
                        "(function(){return document.documentElement ? document.documentElement.outerHTML : '';})()"
                    ) { encoded ->
                        if (continuation.isActive) {
                            continuation.resume(decodeJavascriptString(encoded))
                        }
                    }
                } catch (_: Exception) {
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }

    private fun decodeJavascriptString(value: String?): String? {
        if (value.isNullOrBlank() || value == "null") return null
        return runCatching { JSONTokener(value).nextValue() as? String }.getOrNull()
    }

    private fun isRealSitePage(html: String?): Boolean {
        if (html.isNullOrBlank() || html.length < 500) return false
        val lower = html.lowercase()
        if (listOf("just a moment", "attention required", "checking your browser").any(lower::contains)) {
            return false
        }
        return listOf(
            "postdiv", "blockmovie", "singleinfo", "singledesc",
            "singlelist", "epall", "tabs-ul"
        ).any(lower::contains)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createBrowser(context: Context): WebView {
        val view = WebView(context)
        view.addJavascriptInterface(reply, "FaselReply")
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
        return view
    }
}
