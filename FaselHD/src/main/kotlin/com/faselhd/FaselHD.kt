package com.faselhd

import android.webkit.CookieManager
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import com.lagradost.cloudstream3.network.CloudflareKiller
import com.lagradost.cloudstream3.network.WebViewResolver
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jsoup.Jsoup
import java.net.URI
import java.net.URLEncoder

class FaselHD : MainAPI() {
    override var mainUrl = "https://www.faselhd.cc"
    override var name = "FaselHD"
    override var lang = "ar"
    override val hasMainPage = true
    override val usesWebView = true
    override val hasQuickSearch = true
    override val hasDownloadSupport = false
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.Anime)

    private val cloudflareKiller by lazy { CloudflareKiller() }
    private val cloudflareSessionLock = Mutex()
    @Volatile private var cloudflareUserAgent: String = ""

    private val desktopUa =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Safari/537.36"

    private val webHeaders = mapOf(
        "User-Agent" to desktopUa,
        "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8",
        "Accept-Language" to "ar-EG,ar;q=0.9,en-US;q=0.8,en;q=0.7",
        "Referer" to "$mainUrl/",
        "Cache-Control" to "no-cache",
        "Pragma" to "no-cache",
        "Upgrade-Insecure-Requests" to "1",
        "Sec-Fetch-Dest" to "document",
        "Sec-Fetch-Mode" to "navigate",
        "Sec-Fetch-Site" to "same-origin"
    )

    private fun requestHeaders(url: String, extraHeaders: Map<String, String> = emptyMap()): Map<String, String> {
        val headers = webHeaders.toMutableMap(); headers.putAll(extraHeaders)
        headers["User-Agent"] = FaselHDWebViewVerification.verifiedUserAgent ?: cloudflareUserAgent.ifBlank { headers["User-Agent"] ?: desktopUa }
        val cookies = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
        if (!cookies.isNullOrBlank()) headers["Cookie"] = cookies
        return headers
    }
    private fun isMediaRequest(url: String): Boolean {
        val path = runCatching { URI(url).path.orEmpty().lowercase() }.getOrDefault(url.lowercase())
        return listOf(".m3u8", ".mp4", ".vtt", ".srt", ".mpd").any { path.endsWith(it) }
    }
    private suspend fun fetchText(
        url: String,
        extraHeaders: Map<String, String> = emptyMap(),
        allowUserVerification: Boolean = true
    ): String {
        val host = runCatching { URI(url).host.orEmpty() }.getOrDefault("unknown")
        val headers = requestHeaders(url, extraHeaders)
        // Reuse CloudStream's host-scoped Cloudflare session rather than opening
        // a separate verification dialog for every catalog/detail/player request.
        var response = try {
            app.get(url, headers = headers, allowRedirects = true, interceptor = cloudflareKiller)
        } catch (error: Exception) {
            if (!allowUserVerification) throw error
            throw IllegalStateException("FaselHD request failed for $host: ${error.message}", error)
        }

        var html = response.text
        var challenge = FaselHDParser.isChallengePage(html) || response.code == 403 || response.code == 503
        if (challenge && allowUserVerification && host.contains("faselhd", true)) {
            cloudflareSessionLock.withLock {
                val cookie = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
                if (cookie.isNullOrBlank() || !cookie.contains("cf_clearance")) {
                    runCatching {
                        val resolver = WebViewResolver(
                            interceptUrl = Regex(".^"),
                            additionalUrls = listOf(Regex(".")),
                            userAgent = null,
                            useOkhttp = false,
                            timeout = 45_000L
                        )
                        resolver.resolveUsingWebView(url) {
                            runCatching { CookieManager.getInstance().getCookie(url)?.contains("cf_clearance") == true }.getOrDefault(false)
                        }
                        cloudflareUserAgent = WebViewResolver.webViewUserAgent?.takeIf { it.isNotBlank() } ?: desktopUa
                        CookieManager.getInstance().flush()
                    }
                }
            }
            response = app.get(url, headers = requestHeaders(url, extraHeaders), allowRedirects = true, interceptor = cloudflareKiller)
            html = response.text
            challenge = FaselHDParser.isChallengePage(html) || response.code == 403 || response.code == 503
        }
        println(
            "FaselHD request: status=" + response.code +
                ", host=" + host +
                ", bytes=" + html.length +
                ", cloudflareChallenge=" + challenge
        )

        if (challenge) {
            if (!allowUserVerification) throw IllegalStateException("FaselHD returned a protected response for a media request.")
            throw IllegalStateException("FaselHD security challenge remains after Cloudflare session handling.")
        }
        if (response.code !in 200..299) {
            throw IllegalStateException("FaselHD returned HTTP " + response.code + " from " + host)
        }
        if (html.isBlank()) throw IllegalStateException("FaselHD returned an empty response from " + host)
        return html
    }

    private suspend fun fetchCatalogPage(url: String): String = fetchText(url)

    // Use only real catalog pages that contain series/movie cards.
    // The "recent" feeds are episode pages, not series listings, so they
    // intentionally stay out of the home catalog.
    override val mainPage = mainPageOf(
        "$mainUrl/main" to "أحدث المحتوى",
        "$mainUrl/movies" to "أفلام أجنبية",
        "$mainUrl/dubbed-movies" to "أفلام مدبلجة",
        "$mainUrl/hindi" to "أفلام هندية",
        "$mainUrl/asian-movies" to "أفلام آسيوية",
        "$mainUrl/anime-movies" to "أفلام أنمي",
        "$mainUrl/series" to "مسلسلات أجنبية",
        "$mainUrl/asian-series" to "مسلسلات آسيوية",
        "$mainUrl/anime" to "أنمي",
        "$mainUrl/tvshows" to "برامج",
        "$mainUrl/recent_tvshows" to "أحدث البرامج"
    )

    private fun absoluteUrl(raw: String): String =
        FaselHDParser.absoluteUrl(mainUrl, raw)

    private fun cardResponse(card: FaselHDParser.Card): SearchResponse {
        return when {
            card.isMovie -> newMovieSearchResponse(card.title, card.url, TvType.Movie) {
                posterUrl = card.poster
            }
            card.isAnime -> newAnimeSearchResponse(card.title, card.url, TvType.Anime) {
                posterUrl = card.poster
            }
            else -> newTvSeriesSearchResponse(card.title, card.url, TvType.TvSeries) {
                posterUrl = card.poster
            }
        }
    }

    private fun parseCards(html: String, pageUrl: String = mainUrl): List<SearchResponse> =
        FaselHDParser.parseCards(html, pageUrl).map(::cardResponse)

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val base = request.data.trimEnd('/')
        val url = if (page <= 1) request.data else "$base/page/$page"
        val html = try {
            fetchCatalogPage(url)
        } catch (error: Exception) {
            // Do not disguise transport/challenge failures as a valid empty page.
            error.printStackTrace()
            return newHomePageResponse(request.name, emptyList(), false)
        }
        val document = Jsoup.parse(html, url)
        val cards = parseCards(html, url)
        val nextPage = document.select("a[href*='/page/" + (page + 1) + "']").isNotEmpty()
        return newHomePageResponse(request.name, cards, nextPage)
    }

    private suspend fun resolveSearchBaseUrl(): String {
        val current = mainUrl.trimEnd('/')
        return try {
            val response = app.get(
                "$current/",
                headers = requestHeaders("$current/"),
                allowRedirects = true,
                interceptor = cloudflareKiller
            )
            val finalUri = URI(response.url)
            val host = finalUri.host ?: return current
            val resolved = (finalUri.scheme ?: "https") + "://" + host +
                if (finalUri.port > 0) ":${finalUri.port}" else ""
            if (resolved.startsWith("http") && resolved != current) mainUrl = resolved
            mainUrl.trimEnd('/')
        } catch (_: Exception) {
            current
        }
    }

    override suspend fun search(query: String): List<SearchResponse> {
        if (query.isBlank()) return emptyList()
        val base = resolveSearchBaseUrl()
        val encoded = URLEncoder.encode(query, "UTF-8")
        val url = "$base/?s=$encoded"
        val searchResponse = try {
            app.get(
                url,
                headers = requestHeaders(url, mapOf("Referer" to "$base/")),
                allowRedirects = true,
                interceptor = cloudflareKiller
            )
        } catch (error: Exception) {
            error.printStackTrace()
            null
        }
        val finalSearchUrl = searchResponse?.url?.takeIf { it.startsWith("http") } ?: url
        val pageResults = searchResponse?.takeIf { it.code in 200..299 }
            ?.text
            ?.takeIf { !FaselHDParser.isChallengePage(it) }
            ?.let { parseCards(it, finalSearchUrl) }
            .orEmpty()
        if (pageResults.isNotEmpty()) return pageResults

        // The reference FaselHDX implementation first warms one challenged
        // listing page in WebView, then reuses its cf_clearance cookie for the
        // WordPress live-search AJAX request. A 403/503 response here must not
        // be treated as an ordinary empty search result.
        if (searchResponse == null || searchResponse.code == 403 || searchResponse.code == 503 ||
            FaselHDParser.isChallengePage(searchResponse.text)) {
            runCatching { fetchText("$base/most_recent") }
        }

        return try {
            val ajaxUrl = "$base/wp-admin/admin-ajax.php"
            fun ajaxHeaders() = requestHeaders(
                ajaxUrl,
                mapOf(
                    "Referer" to finalSearchUrl,
                    "Origin" to base,
                    "X-Requested-With" to "XMLHttpRequest",
                    "Accept" to "text/html, */*; q=0.01"
                )
            )
            var ajaxResponse = app.post(
                ajaxUrl,
                headers = ajaxHeaders(),
                data = mapOf("action" to "dtc_live", "trsearch" to query)
            )
            if (ajaxResponse.code == 403 || ajaxResponse.code == 503 ||
                FaselHDParser.isChallengePage(ajaxResponse.text)) {
                runCatching { fetchText("$base/most_recent") }
                ajaxResponse = app.post(
                    ajaxUrl,
                    headers = ajaxHeaders(),
                    data = mapOf("action" to "dtc_live", "trsearch" to query)
                )
            }
            val ajaxHtml = ajaxResponse.text
            if (ajaxResponse.code !in 200..299 || FaselHDParser.isChallengePage(ajaxHtml)) {
                throw IllegalStateException(
                    "FaselHD live search did not return public search results (HTTP " +
                        ajaxResponse.code + ")."
                )
            }
            parseCards(ajaxHtml, finalSearchUrl)
        } catch (error: Exception) {
            error.printStackTrace()
            emptyList()
        }
    }

    override suspend fun quickSearch(query: String): List<SearchResponse>? =
        search(query)

    private fun isMovieUrl(url: String): Boolean {
        val path = try { URI(url).path.orEmpty().lowercase() } catch (_: Exception) { url.lowercase() }
        return path.startsWith("/movies/") ||
            path.startsWith("/anime-movies/") ||
            path.startsWith("/asian-movies/") ||
            path.startsWith("/anime-movies/") ||
            path.startsWith("/dubbed-movies/") ||
            path.startsWith("/hindi/")
    }

    private fun isAnimeUrl(url: String): Boolean {
        val path = try { URI(url).path.orEmpty().lowercase() } catch (_: Exception) { url.lowercase() }
        return path.startsWith("/anime/")
    }

    override suspend fun load(url: String): LoadResponse? {
        val html = try {
            fetchText(url)
        } catch (error: Exception) {
            error.printStackTrace()
            return null
        }
        val document = Jsoup.parse(html, url)
        val title = document.selectFirst(".singleInfo .title, h1.h1.title")
            ?.text()?.trim()?.takeIf { it.isNotBlank() }
            ?: document.selectFirst("meta[property=og:title]")?.attr("content")?.trim()?.takeIf { it.isNotBlank() }
            ?: document.title().substringBefore(" - ").trim()
        if (title.isBlank()) return null

        val poster = document.selectFirst(".posterImg img, img.poster, meta[property=og:image]")
            ?.let { element ->
                if (element.tagName() == "meta") element.attr("content")
                else element.attr("data-src").ifBlank { element.attr("src") }
            }
            ?.takeIf { it.isNotBlank() }
            ?.let(::absoluteUrl)

        val plot = document.selectFirst(".singleDesc, meta[name=description], meta[property=og:description]")
            ?.let { element ->
                if (element.tagName() == "meta") element.attr("content") else element.text()
            }
            ?.trim()
            ?.takeIf { it.isNotBlank() }

        val background = document.selectFirst(".singlePage")?.attr("style")
            ?.let { Regex("""url\(['"]?(.*?)['"]?\)""").find(it)?.groupValues?.get(1) }
            ?.takeIf { it.isNotBlank() }
            ?.let(::absoluteUrl)

        if (isMovieUrl(url)) {
            return newMovieLoadResponse(title, url, TvType.Movie, url) {
                posterUrl = poster
                backgroundPosterUrl = background
                this.plot = plot
            }
        }

        val seasonPages = linkedMapOf<String, Int>()
        seasonPages[url] = FaselHDParser.seasonNumber(title)
        FaselHDParser.parseSeasons(html, url).forEach { season ->
            seasonPages[season.url] = season.number
        }

        val parsedEpisodes = linkedMapOf<String, Episode>()
        for ((seasonUrl, seasonNumber) in seasonPages) {
            val seasonHtml = if (seasonUrl == url) html else try {
                fetchText(seasonUrl)
            } catch (error: Exception) {
                error.printStackTrace()
                continue
            }
            FaselHDParser.parseEpisodes(seasonHtml, seasonUrl).forEach { item ->
                parsedEpisodes.putIfAbsent(item.url, newEpisode(item.url) {
                    name = item.title
                    episode = item.number
                    this.season = seasonNumber
                })
            }
        }
        val episodes = parsedEpisodes.values.sortedWith(
            compareBy<Episode> { it.season ?: 1 }.thenBy { it.episode ?: Int.MAX_VALUE }
        )

        val type = if (isAnimeUrl(url)) TvType.Anime else TvType.TvSeries
        return newTvSeriesLoadResponse(title, url, type, episodes) {
            posterUrl = poster
            backgroundPosterUrl = background
            this.plot = plot
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val playback = FaselHDPlayback(
            mainUrl, name, desktopUa, webHeaders,
            fetch = { url, headers -> fetchText(url, headers, allowUserVerification = !isMediaRequest(url)) },
            externalLoad = { url, referer, subtitles, links ->
                loadExtractor(url, referer, subtitles, links)
            }
        )
        return playback.loadLinks(data, subtitleCallback, callback)
    }

}
