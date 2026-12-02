package com.asian.sources

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.loadExtractor
import org.jsoup.nodes.Element
import java.net.URLEncoder

/**
 * Shared, conservative HTML adapter for the four user-requested catalogues.
 * It only parses pages and media links publicly returned by each site; it does
 * not bypass logins, VIP subscriptions, CAPTCHA, or other access controls.
 */
abstract class AsianSiteProvider : MainAPI() {
    protected abstract val homeSections: List<Pair<String, String>>
    protected open val searchPath: (String) -> String = { "/?s=${URLEncoder.encode(it, "UTF-8")}" }
    protected open val cardSelector: String =
        "article, .post, .item, .movie, .film, .block, .box-item, .block-series, li"

    override var lang = "ar"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.TvSeries, TvType.Movie, TvType.Anime, TvType.AsianDrama)
    override val mainPage get() = mainPageOf(
        *homeSections.map { (path, title) -> "$mainUrl$path" to title }.toTypedArray()
    )

    private fun absolute(element: Element?, attribute: String = "href"): String? {
        if (element == null) return null
        val raw = element.attr(attribute).ifBlank {
            if (attribute == "src") element.attr("data-src") else ""
        }.ifBlank { return null }
        return fixUrlNull(raw)
    }

    private fun Element.toResult(forceType: TvType? = null): SearchResponse? {
        val anchor = when {
            tagName() == "a" -> this
            else -> select("a[href]:not([href='#'])").firstOrNull()
        } ?: return null
        val href = absolute(anchor) ?: return null
        if (!href.startsWith("http") || href.contains("javascript:", true)) return null
        val title = (select("h2, h3, .title, .entry-title, .post-title").firstOrNull()?.text()
            ?: anchor.attr("title").ifBlank { anchor.text() }).trim()
        if (title.isBlank() || title.length < 2) return null
        val image = select("img").firstOrNull()
        val poster = absolute(image, "src")
        val isEpisode = href.contains("/episode", true) || href.contains("/watch", true) ||
            title.contains("الحلقة") || title.contains("episode", true)
        val type = forceType ?: if (isEpisode) TvType.TvSeries else TvType.Movie
        return if (type == TvType.TvSeries || type == TvType.AsianDrama || type == TvType.Anime) {
            newTvSeriesSearchResponse(title, href, type) { posterUrl = poster }
        } else {
            newMovieSearchResponse(title, href, type) { posterUrl = poster }
        }
    }

    private fun parseCards(document: org.jsoup.nodes.Document): List<SearchResponse> {
        val output = LinkedHashMap<String, SearchResponse>()
        document.select(cardSelector).forEach { element ->
            val result = element.toResult() ?: return@forEach
            output.putIfAbsent(result.url, result)
        }
        if (output.isEmpty()) {
            document.select("a[href]").forEach { element ->
                val result = element.toResult() ?: return@forEach
                output.putIfAbsent(result.url, result)
            }
        }
        return output.values.toList()
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val path = request.data.ifBlank { homeSections.firstOrNull()?.first ?: "/" }
        val target = if (page <= 1) fixUrl(path) else {
            val separator = if (path.contains("?")) "&" else "?"
            "${fixUrl(path)}${separator}page=$page"
        }
        val response = app.get(target)
        if (response.code !in 200..299) return newHomePageResponse(emptyList())
        val items = parseCards(response.document)
        return newHomePageResponse(listOf(HomePageList(request.name, items)))
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val response = app.get(fixUrl(searchPath(query)))
        if (response.code !in 200..299) return emptyList()
        return parseCards(response.document)
    }

    override suspend fun load(url: String): LoadResponse? {
        val response = app.get(url)
        if (response.code !in 200..299) return null
        val doc = response.document
        val title = (doc.select("h1, .entry-title, .post-title").firstOrNull()?.text()
            ?: doc.select("meta[property=og:title]").firstOrNull()?.attr("content")
            ?: doc.title()).trim().substringBefore(" | ").ifBlank { return null }
        val poster: String? = doc.select("meta[property=og:image]").firstOrNull()?.attr("content")
            ?: doc.select("article img, .poster img, .thumb img").firstOrNull()?.let {
                it.attr("src").ifBlank { it.attr("data-src") }
            }
        val plot: String? = doc.select("meta[name=description]").firstOrNull()?.attr("content")
            ?: doc.select(".description, .story, .entry-content p").firstOrNull()?.text()
        val episodeAnchors = doc.select(
            "a[href*=/episode], a[href*=/episodes/], a[href*=/watch/], .episodes a, .episode-list a, .SeasonsEpisodesMain a"
        )
        val episodes = episodeAnchors.mapNotNull { a ->
            val href = absolute(a) ?: return@mapNotNull null
            val epTitle = a.text().trim().ifBlank { a.attr("title") }.ifBlank { return@mapNotNull null }
            if (href == url) return@mapNotNull null
            val number = Regex("(?:episode|الحلقة|ep)[^0-9]*(\\d+)|(\\d+)", RegexOption.IGNORE_CASE)
                .find(epTitle)?.groupValues?.drop(1)?.firstOrNull { it.isNotBlank() }?.toIntOrNull()
            newEpisode(href) {
                name = epTitle
                episode = number
                posterUrl = poster
            }
        }.distinctBy { it.data }
        if (episodes.isNotEmpty()) {
            return newTvSeriesLoadResponse(title, url, TvType.TvSeries, episodes) {
                posterUrl = poster
                this.plot = plot
            }
        }
        return newMovieLoadResponse(title, url, TvType.Movie, url) {
            posterUrl = poster
            this.plot = plot
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        var found = false
        val response = app.get(data)
        if (response.code !in 200..299) return false
        val doc = response.document
        val targets = LinkedHashSet<String>()
        targets.add(data)
        doc.select("iframe[src], video[src], video source[src], a[href*=/embed/]").forEach { el ->
            absolute(el, if (el.tagName() == "a") "href" else "src")?.let { targets.add(it) }
        }
        for (target in targets) {
            runCatching {
                loadExtractor(target, data, subtitleCallback) { link ->
                    found = true
                    callback(link)
                }
            }
        }
        return found
    }
}

class Asia2TVProvider : AsianSiteProvider() {
    override var mainUrl = "https://asia2tv.com"
    override var name = "Asia2TV"
    override val homeSections = listOf(
        "/" to "الرئيسية",
        "/category/asian-drama/" to "المسلسلات الآسيوية",
        "/category/asian-movies/" to "الأفلام الآسيوية"
    )
    override val cardSelector = "article, .post, .box-item, .movie-card, .episode-card, .item"
}

class FiveTVProvider : AsianSiteProvider() {
    override var mainUrl = "https://ga39251tt.5ivtv.in"
    override var name = "FiveTV"
    override val homeSections = listOf(
        "/" to "الرئيسية",
        "/series/" to "المسلسلات",
        "/movies/" to "الأفلام",
        "/episodes/" to "آخر الحلقات"
    )
    override val cardSelector = "article, .post, .item, .movie, .film, .block, .episode-card"
}

class CimaLightAsianProvider : AsianSiteProvider() {
    override var mainUrl = "https://e.cimalight.co"
    override var name = "CimaLight آسيوي"
    override val homeSections = listOf(
        "/category.php?cat=asian-series" to "مسلسلات آسيوية",
        "/all-series.php?d=today" to "أحدث المسلسلات",
        "/episodes.php" to "أحدث الحلقات"
    )
    override val cardSelector = "div.block-series, div.pm-section ul li, .post, .item, article, a[href*='watch']"
    override val searchPath: (String) -> String = { "/search.php?keywords=${URLEncoder.encode(it, "UTF-8")}" }
}

class AsiaShowProvider : AsianSiteProvider() {
    override var mainUrl = "https://asiashow.net"
    override var name = "AsiaShow"
    override val homeSections = listOf(
        "/" to "الرئيسية",
        "/category/korean/" to "مسلسلات كورية",
        "/category/chinese/" to "مسلسلات صينية",
        "/category/japanese/" to "مسلسلات يابانية",
        "/category/thai/" to "مسلسلات تايلاندية"
    )
    override val cardSelector = "article, .post, .item, .movie, .film, .entry"
}

