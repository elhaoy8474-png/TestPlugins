package com.faselhd

import android.webkit.CookieManager
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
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
    override val hasDownloadSupport = true
    override val supportedTypes = setOf(TvType.Movie, TvType.TvSeries, TvType.Anime, TvType.AsianDrama)
    override val getMainPageTimeoutMs: Long? = 150_000L
    override val searchTimeoutMs: Long? = 90_000L
    override val loadTimeoutMs: Long? = 70_000L
    override val loadLinksTimeoutMs: Long? = 120_000L

    private companion object {
        const val HTTP_TIMEOUT_MS = 15_000L
        const val WEB_TIMEOUT_MS = 50_000L
        const val HTML_TTL_MS = 5 * 60 * 1000L
        val htmlCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, String>>()
    }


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
        headers["User-Agent"] = SiteWeb.userAgent.takeIf { it.isNotBlank() }
            ?: FaselHDWebViewVerification.verifiedUserAgent
            ?: headers["User-Agent"]
            ?: desktopUa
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
        val isGet = true
        if (isGet) {
            htmlCache[url]?.let { cached ->
                if (System.currentTimeMillis() - cached.first < HTML_TTL_MS) return cached.second
                htmlCache.remove(url, cached)
            }
        }

        val host = runCatching { URI(url).host.orEmpty() }.getOrDefault("unknown")
        val headers = requestHeaders(url, extraHeaders)
        val response = try {
            kotlinx.coroutines.withTimeoutOrNull(HTTP_TIMEOUT_MS) {
                app.get(url, headers = headers, allowRedirects = true)
            }
        } catch (_: Exception) {
            null
        }

        val html = response?.text.orEmpty()
        val challenge = response == null || response.code == 403 || response.code == 503 ||
            FaselHDParser.isChallengePage(html)
        if (challenge && allowUserVerification) {
            val context = FaselHDPlugin.appContext
            val browserHtml = context?.let {
                SiteWeb.load(it, url, extraHeaders["Referer"] ?: "$mainUrl/", WEB_TIMEOUT_MS)
            }
            if (!browserHtml.isNullOrBlank() && !FaselHDParser.isChallengePage(browserHtml)) {
                if (browserHtml.length > 500) htmlCache[url] = System.currentTimeMillis() to browserHtml
                println("FaselHD WebView fallback: host=$host, bytes=${browserHtml.length}")
                return browserHtml
            }
            val status = response?.code?.toString() ?: "network-error"
            throw IllegalStateException("FaselHD could not load $host (HTTP $status).")
        }
        if (response == null) throw IllegalStateException("FaselHD request timed out or failed for $host")
        if (response.code !in 200..299) {
            throw IllegalStateException("FaselHD returned HTTP ${response.code} from $host")
        }
        if (html.isBlank()) throw IllegalStateException("FaselHD returned an empty response from $host")
        htmlCache[url] = System.currentTimeMillis() to html
        return html
    }

    private suspend fun fetchCatalogPage(url: String): String = fetchText(url)

    // Use only real catalog pages that contain series/movie cards.
    // The "recent" feeds are episode pages, not series listings, so they
    // intentionally stay out of the home catalog.
    override val mainPage = mainPageOf(
        "$mainUrl/most_recent" to "أحدث المحتوى",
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
            card.isAsianDrama -> newTvSeriesSearchResponse(card.title, card.url, TvType.AsianDrama) {
                posterUrl = card.poster
            }
            else -> newTvSeriesSearchResponse(card.title, card.url, TvType.TvSeries) {
                posterUrl = card.poster
            }
        }
    }

    private fun parseCards(html: String, pageUrl: String = mainUrl): List<SearchResponse> =
        FaselHDParser.parseCards(html, pageUrl).map(::cardResponse)

    private fun parseSearchCards(html: String, pageUrl: String): List<SearchResponse> =
        FaselHDParser.parseSearchCards(html, pageUrl).map(::cardResponse)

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
        val ajaxUrl = "$base/wp-admin/admin-ajax.php"
        val ajaxHeaders = requestHeaders(
            ajaxUrl,
            mapOf(
                "Referer" to "$base/",
                "Origin" to base,
                "X-Requested-With" to "XMLHttpRequest",
                "Accept" to "text/html, */*; q=0.01",
                "Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8"
            )
        )

        // First use the site's actual live-search action, as the Cartoony reference does.
        val plainAjax = try {
            app.post(
                ajaxUrl,
                headers = ajaxHeaders,
                data = mapOf("action" to "dtc_live", "trsearch" to query),
                allowRedirects = true,
            )
        } catch (error: Exception) {
            println("FaselHD AJAX search request failed: ${error.javaClass.simpleName}")
            null
        }
        val plainHtml = plainAjax?.takeIf { it.code in 200..299 }?.text.orEmpty()
        if (plainHtml.isNotBlank() && !FaselHDParser.isChallengePage(plainHtml)) {
            val hits = parseSearchCards(plainHtml, ajaxUrl)
            if (hits.isNotEmpty()) return hits
        }

        // If HTTP is challenged, retry the same public AJAX action inside the browser
        // session that owns the Cloudflare clearance cookie and matching browser fingerprint.
        val body = "action=dtc_live&trsearch=" + URLEncoder.encode(query, "UTF-8")
        val browserHtml = try {
            FaselHDPlugin.appContext?.let { context ->
                SiteWeb.load(context, ajaxUrl, "$base/", 50_000L, body)
            }
        } catch (error: Exception) {
            println("FaselHD browser search failed: ${error.javaClass.simpleName}")
            null
        }
        if (!browserHtml.isNullOrBlank() && !FaselHDParser.isChallengePage(browserHtml)) {
            val hits = parseSearchCards(browserHtml, ajaxUrl)
            if (hits.isNotEmpty()) return hits
        }

        // Last resort: the normal WordPress search results page, also with browser fallback.
        val searchUrl = "$base/?s=" + URLEncoder.encode(query, "UTF-8")
        return try {
            val html = fetchText(searchUrl, mapOf("Referer" to "$base/"))
            parseSearchCards(html, searchUrl)
        } catch (error: Exception) {
            println("FaselHD standard search failed: ${error.javaClass.simpleName}")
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

    private fun isAsianDramaUrl(url: String): Boolean {
        val path = try { URI(url).path.orEmpty().lowercase() } catch (_: Exception) { url.lowercase() }
        return path.startsWith("/asian") || path.startsWith("/recent_asian")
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

        val type = when {
            isAnimeUrl(url) -> TvType.Anime
            isAsianDramaUrl(url) -> TvType.AsianDrama
            else -> TvType.TvSeries
        }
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
