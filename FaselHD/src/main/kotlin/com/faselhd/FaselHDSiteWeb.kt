package com.faselhd

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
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
import kotlin.coroutines.resume

internal object SiteWeb {
    private val mutex = Mutex()

    @Volatile private var view: WebView? = null
    @Volatile var userAgent: String = ""

    /** True once one faselhd.cc page is open, so later pages can be fetched in it. */
    @Volatile private var anchorReady = false

    private const val ANCHOR_URL = "https://www.faselhd.cc/"
    private const val BRIDGE_NAME = "CSFetch"

    /** Receives the text of an XHR started inside the open page. */
    private class Bridge {
        @Volatile var result: CompletableDeferred<String>? = null

        @android.webkit.JavascriptInterface
        fun deliver(value: String?) {
            result?.complete(value.orEmpty())
        }
    }

    private val bridge = Bridge()

    // Only the page structure matters, so heavy resources are not downloaded.
    private val BLOCKED_RESOURCES = listOf(
        ".jpg", ".jpeg", ".png", ".webp", ".gif", ".svg", ".ico",
        ".woff", ".woff2", ".ttf", ".css",
        ".mp4", ".webm", ".m3u8", ".ts"
    )

    private val CHALLENGE_TITLES = listOf(
        "just a moment", "attention required", "checking your browser",
        "please wait", "ddos protection"
    )

    // Class names that exist on real faselhd.cc pages and never on a challenge page.
    private val PAGE_MARKERS = listOf(
        "postDiv", "blockMovie", "singleInfo", "singleDesc",
        "singleList", "epAll", "tabs-ul"
    )

    /**
     * HTML of [url]. With [postBody] the URL is called as a POST and the
     * response text is returned (the site's AJAX search).
     */
    suspend fun load(
        context: Context,
        url: String,
        referer: String?,
        timeoutMs: Long,
        postBody: String? = null
    ): String? = mutex.withLock {
        try {
            withContext(Dispatchers.Main) { loadOnMain(context, url, referer, timeoutMs, postBody) }
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun loadOnMain(
        context: Context,
        url: String,
        referer: String?,
        timeoutMs: Long,
        postBody: String?
    ): String? {
        val webView = try {
            view ?: create(context).also { view = it }
        } catch (_: Throwable) {
            return null
        }

        // A POST has no page to show, so it needs one open page first.
        if (postBody != null) {
            if (!anchorReady && openAnchor(webView) == null) return null
            return xhr(webView, url, postBody, referer, minOf(timeoutMs, XHR_TIMEOUT_MS))
        }

        // Every later page comes out of the open page: no new page load, so a
        // slow TV box does not have to render ten pages for the home screen.
        if (anchorReady) {
            val html = xhr(webView, url, null, referer, minOf(timeoutMs, XHR_TIMEOUT_MS))
            if (looksLikePage(html)) return html
        }

        return navigateAndRead(webView, url, referer, timeoutMs)?.also { anchorReady = true }
    }

    private suspend fun openAnchor(webView: WebView): String? =
        navigateAndRead(webView, ANCHOR_URL, null, WEB_NAV_TIMEOUT_MS)?.also { anchorReady = true }

    /**
     * Runs an XHR on the open page and returns its text.
     * XHR is used instead of fetch because old TV WebViews have no fetch.
     */
    private suspend fun xhr(
        webView: WebView,
        url: String,
        postBody: String?,
        referer: String?,
        timeoutMs: Long
    ): String? {
        val result = CompletableDeferred<String>()
        bridge.result = result
        val method = if (postBody == null) "GET" else "POST"
        val script = buildString {
            append("(function(){try{var x=new XMLHttpRequest();x.open('")
            append(method)
            append("',")
            append(org.json.JSONObject.quote(url))
            append(",true);x.withCredentials=true;x.setRequestHeader('X-Requested-With','XMLHttpRequest');")
            if (postBody != null) {
                append("x.setRequestHeader('Content-Type','application/x-www-form-urlencoded; charset=UTF-8');")
            }
            if (!referer.isNullOrBlank()) {
                append("try{x.setRequestHeader('Referer',")
                append(org.json.JSONObject.quote(referer))
                append(")}catch(_){};")
            }
            append("x.onload=function(){var t=(x.status>=200&&x.status<400)?(x.responseText||''):'';")
            append(BRIDGE_NAME).append(".deliver(t)};")
            append("x.onerror=function(){").append(BRIDGE_NAME).append(".deliver('')};")
            append("x.send(")
            if (postBody == null) append("null") else append(org.json.JSONObject.quote(postBody))
            append(");}catch(e){").append(BRIDGE_NAME).append(".deliver('')}})();")
        }
        try {
            webView.evaluateJavascript(script, null)
        } catch (_: Throwable) {
            return null
        }
        val text = withTimeoutOrNull(timeoutMs) { result.await() }
        return text?.takeIf { it.isNotBlank() }
    }

    /** Loads [url] as a page and returns the finished HTML. */
    private suspend fun navigateAndRead(
        webView: WebView,
        url: String,
        referer: String?,
        timeoutMs: Long
    ): String? {

        val failed = CompletableDeferred<Unit>()
        val firstPageDone = java.util.concurrent.atomic.AtomicBoolean(false)
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, u: String) {
                firstPageDone.set(true)
            }

            override fun onReceivedError(
                v: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                // Only a main frame error means the page itself failed.
                if (request.isForMainFrame && !firstPageDone.get()) failed.complete(Unit)
            }

            override fun shouldInterceptRequest(
                v: WebView,
                request: WebResourceRequest
            ): android.webkit.WebResourceResponse? {
                val target = request.url?.toString()?.lowercase() ?: return null
                // Cloudflare's own scripts must always load.
                if (target.contains("/cdn-cgi/")) return null
                if (BLOCKED_RESOURCES.any { target.contains(it) }) {
                    return android.webkit.WebResourceResponse(
                        "text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0))
                    )
                }
                return null
            }
        }

        val extra = HashMap<String, String>()
        if (!referer.isNullOrBlank()) extra["Referer"] = referer
        try {
            webView.loadUrl(url, extra)
        } catch (_: Throwable) {
            return null
        }

        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val html = readHtml(webView)
            if (looksLikePage(html)) {
                userAgent = try {
                    webView.settings.userAgentString.orEmpty()
                } catch (_: Throwable) {
                    ""
                }
                try {
                    CookieManager.getInstance().flush()
                } catch (_: Throwable) {
                }
                return html
            }
            if (failed.isCompleted) return null
            delay(500)
        }
        return null
    }

    private const val XHR_TIMEOUT_MS = 20_000L
    private const val WEB_NAV_TIMEOUT_MS = 45_000L

    @SuppressLint("SetJavaScriptEnabled")
    private fun create(context: Context): WebView {
        val webView = WebView(context)
        try {
            webView.addJavascriptInterface(bridge, BRIDGE_NAME)
        } catch (_: Throwable) {
        }
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            // The desktop page keeps the same cards and is the one Cloudflare expects.
            useWideViewPort = true
            loadWithOverviewMode = true
            try {
                @Suppress("DEPRECATION", "UNUSED_EXPRESSION")
                this.blockNetworkImage = true
            } catch (_: Throwable) {
            }
        }
        try {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        } catch (_: Throwable) {
        }
        return webView
    }

    /**
     * The finished page HTML, or null while the challenge/loading page is up.
     * The JS callback is time-boxed because some TV WebViews never answer it.
     */
    private suspend fun readHtml(webView: WebView): String? =
        withTimeoutOrNull(3000) {
            suspendCancellableCoroutine { cont ->
                try {
                    webView.evaluateJavascript(
                        "(function(){try{return document.documentElement.outerHTML||''}catch(e){return ''}})()"
                    ) { value ->
                        cont.resume(unquote(value))
                    }
                } catch (_: Throwable) {
                    cont.resume(null)
                }
            }
        }

    private fun unquote(value: String?): String? {
        if (value.isNullOrBlank() || value == "null") return null
        return try {
            org.json.JSONTokener(value).nextValue() as? String
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * True only for a real faselhd.cc page.
     *
     * Cloudflare adds its challenge script to normal pages on some devices, so
     * a check on "challenge-platform" rejects good pages on Android TV. The
     * check is made on the page content instead: a real page has the site's
     * cards, a challenge page has none of them.
     */
    private fun looksLikePage(html: String?): Boolean {
        if (html == null || html.length < 800) return false
        if (!html.contains("<body", ignoreCase = true)) return false
        val lower = html.lowercase()
        if (CHALLENGE_TITLES.any { lower.contains(it) }) return false
        return PAGE_MARKERS.any { html.contains(it) }
    }
}
