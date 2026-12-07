package com.asian.sources

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.lagradost.cloudstream3.utils.loadExtractor
import org.jsoup.nodes.Element
import java.net.URLEncoder
import java.net.URLDecoder

/**
 * Site-specific public HTML parsers and playback resolvers for the four Asian catalogues.
 * No login, VIP, CAPTCHA, DRM or other access-control bypass is attempted.
 */
abstract class AsianSiteProvider : MainAPI() {
    protected abstract val homeSections: List<Pair<String, String>>
    protected open val searchPath: (String) -> String = { "/?s=${URLEncoder.encode(it, "UTF-8")}" }
    protected open val cardSelector: String = "article, .post, .item, .movie, .film, .block, .entry"
    protected open fun pageUrl(path: String, page: Int): String = if (page <= 1) fixUrl(path) else {
        val separator = if (path.contains("?")) "&" else "?"
        "${fixUrl(path)}${separator}page=$page"
    }

    override var lang = "ar"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.TvSeries, TvType.Movie, TvType.Anime)
    override val mainPage get() = mainPageOf(
        *homeSections.map { (path, title) -> "$mainUrl$path" to title }.toTypedArray()
    )

    protected fun absolute(element: Element?, attribute: String = "href"): String? {
        if (element == null) return null
        val raw = element.attr(attribute).ifBlank {
            if (attribute == "src") element.attr("data-src").ifBlank { element.attr("data-lazy-src") } else ""
        }.ifBlank { return null }
        return fixUrlNull(raw)
    }

    protected fun titleOf(element: Element): String =
        (element.select("h1, h2, h3, .title, .entry-title, .post-title").firstOrNull()?.text()
            ?: element.attr("title").ifBlank { element.text() }).trim()

    protected fun posterOf(element: Element): String? {
        val img = element.selectFirst("img")
        return absolute(img, "src") ?: absolute(img, "data-src") ?: absolute(img, "data-lazy-src") ?: absolute(img, "data-original") ?: absolute(img, "data-echo")
    }

    protected open fun parseCards(document: org.jsoup.nodes.Document): List<SearchResponse> {
        val output = LinkedHashMap<String, SearchResponse>()
        document.select(cardSelector).forEach { card ->
            val anchor = if (card.tagName() == "a") card else card.select("a[href]").firstOrNull() ?: return@forEach
            val href = absolute(anchor) ?: return@forEach
            if (!href.startsWith("http") || href == mainUrl || href.contains("javascript:", true)) return@forEach
            if (href.contains("/episode/", true) || href.contains("/episodes/", true) || href.contains("watch.php", true)) return@forEach
            val title = titleOf(card).ifBlank { titleOf(anchor) }
            if (title.length < 2) return@forEach
            val poster = posterOf(card)
            val response = when {
                href.contains("/movie/", true) || href.contains("/movies/", true) || href.contains("movies.php", true) -> newMovieSearchResponse(title, href, TvType.Movie) { posterUrl = poster }
                href.contains("/serie/", true) || href.contains("/series/", true) || href.contains("all-series.php", true) -> newTvSeriesSearchResponse(title, href, TvType.TvSeries) { posterUrl = poster }
                href.contains("/anime/", true) -> newAnimeSearchResponse(title, href, TvType.Anime) { posterUrl = poster }
                else -> newTvSeriesSearchResponse(title, href, TvType.TvSeries) { posterUrl = poster }
            }
            output.putIfAbsent(href, response)
        }
        return output.values.toList()
    }

    protected open fun parseCards(document: org.jsoup.nodes.Document, sectionPath: String): List<SearchResponse> =
        parseCards(document)

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val path = request.data.ifBlank { homeSections.firstOrNull()?.first ?: "/" }
        val target = pageUrl(path, page)
        val response = app.get(target)
        if (response.code !in 200..299) return newHomePageResponse(emptyList())
        return newHomePageResponse(listOf(HomePageList(request.name, parseCards(response.document, path))))
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val response = app.get(fixUrl(searchPath(query)))
        if (response.code !in 200..299) return emptyList()
        return parseCards(response.document)
    }

    protected fun episodeNumber(text: String): Int? = FiveTVParsing.episodeNumber(text)

    protected fun parseEpisodes(doc: org.jsoup.nodes.Document, selectors: String, poster: String?): List<Episode> {
        val seen = LinkedHashMap<String, Episode>()
        doc.select(selectors).forEach { element ->
            val link = if (element.hasClass("ftv-series-episode-card__play")) {
                element.parent()?.selectFirst("a.ftv-series-episode-card[href]")
                    ?: element.parents().firstOrNull { it.hasClass("ftv-episode-completion-item") }
                        ?.selectFirst("a.ftv-series-episode-card[href]")
                    ?: element
            } else if (element.tagName() == "a") {
                element
            } else {
                element.selectFirst("a[href]") ?: return@forEach
            }
            val href = absolute(link) ?: return@forEach
            if (href == mainUrl || href.contains("/login", true)) return@forEach
            val visible = link.text().trim()
            val title = link.attr("title").trim()
            val visibleNumber = episodeNumber(visible)
            val titleNumber = episodeNumber(title)
            val number = titleNumber ?: visibleNumber
            val label = when {
                titleNumber != null && visibleNumber != null && titleNumber != visibleNumber -> "الحلقة $titleNumber"
                visible.isNotBlank() -> visible
                number != null -> "الحلقة $number"
                else -> title.ifBlank { return@forEach }
            }
            val seasonNode = link.parents().firstOrNull {
                it.hasAttr("data-season-panel") || it.hasAttr("data-season") ||
                    it.id().startsWith("Season", true) || it.hasClass("season-panel") ||
                    it.hasClass("season") || it.hasClass("SeasonsBox") || it.hasClass("ftv-season-panel")
            }
            val seasonRaw = seasonNode?.attr("data-season-panel")?.ifBlank {
                seasonNode.attr("data-season")
            }?.ifBlank { seasonNode.id() }?.ifBlank { seasonNode.text() }
            val seasonNumber = seasonRaw?.let {
                Regex("(\\d+)").find(it)?.groupValues?.getOrNull(1)?.toIntOrNull()
            }
            val ep = newEpisode(href) {
                name = label
                episode = number ?: episodeNumber(label)
                season = seasonNumber
                posterUrl = poster
            }
            seen.putIfAbsent(href, ep)
        }
        return seen.values.toList()
    }

        protected fun pageTitle(doc: org.jsoup.nodes.Document): String =
        (doc.select("h1, .ftv-content-hero__title, .entry-title").firstOrNull()?.text()
            ?: doc.selectFirst("meta[property=og:title]")?.attr("content")
            ?: doc.title()).trim().substringBefore(" | ").ifBlank { name }

    protected fun pagePoster(doc: org.jsoup.nodes.Document): String? =
        doc.selectFirst("meta[property=og:image]")?.attr("content")
            ?.takeIf { it.startsWith("http") }
            ?: doc.select("img").firstOrNull { it.hasAttr("src") }?.let { absolute(it, "src") }

    protected fun pagePlot(doc: org.jsoup.nodes.Document): String? =
        doc.selectFirst("meta[name=description]")?.attr("content")
            ?: doc.select(".description, .story, .entry-content p").firstOrNull()?.text()

    override suspend fun load(url: String): LoadResponse? {
        val response = app.get(url)
        if (response.code !in 200..299) return null
        val doc = response.document
        val title = pageTitle(doc)
        val poster = pagePoster(doc)
        val plot = pagePlot(doc)
        val episodes = parseEpisodes(
            doc,
            "a[href*=/episode], a[href*=/episodes/], a[href*=watch.php], " +
                ".episodes a, .episode-list a, .ftv-series-episode-card, .ftv-episode-card, .etk-series-episodes a, .SeasonsBox a, .serie_eps a",
            poster
        )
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

    protected fun decodeCandidate(raw: String): String? {
        val value = raw.trim().replace("\\/", "/").replace("\\u0026", "&")
        val decoded = runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
        val choices = LinkedHashSet<String>()
        choices.add(value)
        choices.add(decoded)
        val base64 = runCatching {
            val normalized = value.replace('-', '+').replace('_', '/')
            val padded = normalized + "=".repeat((4 - normalized.length % 4) % 4)
            String(android.util.Base64.decode(padded, android.util.Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull()
        if (!base64.isNullOrBlank()) {
            choices.add(base64)
            Regex("""https?://[^"'\\s<>]+""", RegexOption.IGNORE_CASE)
                .find(base64)?.value?.let { choices.add(it) }
        }
        return choices.firstOrNull { candidate ->
            candidate.startsWith("https://", true) || candidate.startsWith("http://", true)
        }?.let { fixUrlNull(it.trimEnd(')', ';', ',')) }
    }

    protected suspend fun extractPublicLinks(
        pageUrl: String,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val response = app.get(pageUrl, referer = mainUrl)
        if (response.code !in 200..299) return false
        val doc = response.document
        val targets = LinkedHashSet<String>()
        // Keep the episode page first: many supported extractors resolve from its URL.
        targets.add(pageUrl)
        doc.select("iframe[src], iframe[data-src], video[src], video source[src], " +
            "a[href*=/embed/], a[href*=player], a[href*=watch], " +
            "button[data-server-url], a[data-server-url], .ftv-download-server__button[href], link[itemprop=embedUrl][href], " +
            "[data-etk-hosted-src], [data-etk-hosted-entry], [data-etk-src], " +
            "[data-link], [data-url], [data-src], [data-embed]").forEach { el ->
            val attrs = listOf("data-server-url", "data-etk-hosted-src", "data-etk-hosted-entry",
                "data-etk-src", "data-link", "data-url", "data-embed", "href", "src",
                "data-src", "data-lazy-src")
            attrs.forEach { attr ->
                val raw = el.attr(attr).trim()
                if (raw.startsWith("http", true)) fixUrlNull(raw)?.let { targets.add(it) }
                else if (raw.isNotBlank()) decodeCandidate(raw)?.let { targets.add(it) }
            }
        }
        // Player configurations are frequently embedded in script blocks rather than DOM attributes.
        val mediaValue = Regex("""(?i)(?:file|source|src|url|hls|video_url|embed_url)\s*["']?\s*[:=]\s*["']([^"'<> ]+)["']""")
        doc.select("script").forEach { script ->
            mediaValue.findAll(script.data() + script.html()).forEach { match ->
                decodeCandidate(match.groupValues[1])?.let { targets.add(it) }
            }
            Regex("""(?i)atob\(["']([^"']+)["']\)""").findAll(script.data() + script.html()).forEach { match ->
                decodeCandidate(match.groupValues[1])?.let { targets.add(it) }
            }
        }
        var found = false
        val attempted = LinkedHashSet<String>()
        // Resolve every distinct public server; a failed host must not prevent the remaining servers.
        for (target in targets) {
            if (!attempted.add(target)) continue
            runCatching {
                loadExtractor(target, pageUrl, subtitleCallback) {
                    found = true
                    callback(it)
                }
            }
        }
        return found
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean = extractPublicLinks(data, subtitleCallback, callback)
}

class FiveTVProvider : AsianSiteProvider() {
    // Verified current FiveTV host; 5tv.rest is obsolete.
    override var mainUrl = "https://new61.5tv.lol"
    override val searchPath: (String) -> String = { "/search/?q=" + URLEncoder.encode(it, "UTF-8") }
    override var name = "FiveTV"
    override val homeSections = listOf(
        "/" to "الرئيسية",
        "/latest-episodes/" to "آخر الحلقات",
        "/new-rows/" to "آخر الإضافات",
        "/latest-series/" to "آخر الدراما",
        "/latest-movies/" to "آخر الأفلام",
        "/discover/" to "اكتشف",
        "/schedule/" to "جدول العرض"
    )
    override val cardSelector = ".ftv-content-card, .ftv-series-card, .ftv-movie-card, .ftv-episode-card, article, .post"
    override fun pageUrl(path: String, page: Int): String =
        FiveTVParsing.pageUrl(mainUrl, path, page)

    override fun parseCards(document: org.jsoup.nodes.Document): List<SearchResponse> {
        val results = LinkedHashMap<String, SearchResponse>()
        super.parseCards(document).forEach { results.putIfAbsent(it.url, it) }
        document.select("a.ftv-episode-card[href], .ftv-episode-completion-item a[href], a[href*='/episode/']").forEach { anchor ->
            val href = absolute(anchor) ?: return@forEach
            val seriesTitle = FiveTVParsing.seriesTitleFromEpisodeUrl(href)
                .ifBlank { anchor.text().trim() }
            if (seriesTitle.length < 2) return@forEach
            val poster = anchor.parents().firstOrNull { it.hasClass("ftv-episode-completion-item") }
                ?.let { posterOf(it) }
            results.putIfAbsent(href, newTvSeriesSearchResponse(seriesTitle, href, TvType.TvSeries) {
                posterUrl = poster
            })
        }
        return results.values.toList()
    }

    override suspend fun load(url: String): LoadResponse? {
        val response = app.get(url)
        if (response.code !in 200..299) return null
        var doc = response.document
        var seriesUrl = url
        if (url.contains("/episode/", true)) {
            val seriesAnchor = doc.select("a[href*='/series/']").firstOrNull()
            if (seriesAnchor != null) {
                val resolvedSeriesUrl: String? = absolute(seriesAnchor)
                if (resolvedSeriesUrl != null) seriesUrl = resolvedSeriesUrl
            }
            if (seriesUrl != url) {
                val seriesResponse = app.get(seriesUrl)
                if (seriesResponse.code !in 200..299) return null
                doc = seriesResponse.document
            }
        }
        val title = pageTitle(doc)
        val poster = pagePoster(doc)
        val plot = pagePlot(doc)
        val episodes = parseEpisodes(
            doc,
            ".ftv-series-episodes-grid a[href], .ftv-season-panel a[href*='/episode/'], .ftv-series-episode-card[href], .ftv-episode-card[href], .ftv-episode-completion-item a[href], a[href*='/episode/']",
            poster
        )
        if (seriesUrl.contains("/series/", true) || episodes.isNotEmpty()) return newTvSeriesLoadResponse(title, seriesUrl, TvType.TvSeries, episodes) {
            posterUrl = poster
            this.plot = plot
        }
        if (url.contains("/episode/", true)) return null
        return newMovieLoadResponse(title, url, TvType.Movie, url) {
            posterUrl = poster
            this.plot = plot
        }
    }

    private fun isDirectMedia(url: String): Boolean =
        Regex("""(?i)\.(m3u8|mp4|mpd)(?:[?#]|$)""").containsMatchIn(url)

    private fun isSubtitle(url: String): Boolean =
        Regex("""(?i)\.(srt|vtt)(?:[?#]|$)""").containsMatchIn(url)

    private fun directLink(url: String, referer: String, callback: (ExtractorLink) -> Unit) {
        val type = when {
            url.contains(".m3u8", true) -> ExtractorLinkType.M3U8
            url.contains(".mpd", true) -> ExtractorLinkType.DASH
            else -> ExtractorLinkType.VIDEO
        }
        callback(newExtractorLink(source = name, name = name, url = url, type = type) {
            this.referer = referer
        })
    }

    private suspend fun collectFiveTVPage(
        pageUrl: String,
        depth: Int,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
        visited: MutableSet<String>
    ): Boolean {
        if (depth > 1 || !visited.add(pageUrl)) return false
        val response = runCatching { app.get(pageUrl, referer = mainUrl) }.getOrNull() ?: return false
        if (response.code !in 200..299) return false
        val document = org.jsoup.Jsoup.parse(response.text, pageUrl)
        val candidates = LinkedHashSet<String>()
        val attributes = listOf(
            "data-server-url", "data-url", "data-link", "data-embed",
            "data-src", "data-lazy-src", "src", "href"
        )
        document.select(
            "iframe[src], iframe[data-src], video[src], video source[src], source[src], " +
                "a[href], [data-server-url], [data-url], [data-link], [data-embed], " +
                "[data-src], [data-lazy-src]"
        ).forEach { element ->
            attributes.forEach attributeLoop@ { attribute ->
                val raw = element.attr(attribute).trim()
                if (raw.isBlank() || raw.startsWith("javascript:", true) ||
                    raw.startsWith("data:", true) || raw.startsWith("mailto:", true)) return@attributeLoop
                val absolute = runCatching { java.net.URI(pageUrl).resolve(raw).toString() }
                    .getOrDefault(raw)
                if (absolute.startsWith("http://", true) || absolute.startsWith("https://", true)) {
                    candidates.add(absolute.trimEnd('"', '\'', ')', ';', ','))
                }
            }
        }

        // Public player pages may expose a direct stream in script configuration.
        val html = response.text.replace("\\/", "/").replace("\\u0026", "&")
        Regex("""(?i)https?://[^\s"'<>]+\.(?:m3u8|mp4|mpd)(?:\?[^\s"'<>]*)?""")
            .findAll(html).forEach { candidates.add(it.value.trimEnd('"', '\'', ')', ';', ',')) }

        var found = false
        for (candidate in candidates) {
            if (isSubtitle(candidate)) {
                runCatching { subtitleCallback(newSubtitleFile(lang = "ar", url = candidate)) }
                continue
            }
            if (candidate.contains("youtube.com", true) || candidate.contains("youtu.be", true) ||
                candidate.contains("facebook.com", true) || candidate.contains("telegram", true)) continue

            when {
                isDirectMedia(candidate) -> {
                    runCatching { directLink(candidate, pageUrl, callback); found = true }
                }
                depth < 1 && runCatching {
                    java.net.URI(candidate).host.equals(java.net.URI(mainUrl).host, true)
                }.getOrDefault(false) -> {
                    if (collectFiveTVPage(candidate, depth + 1, subtitleCallback, callback, visited)) found = true
                }
                else -> {
                    val extracted = runCatching {
                        loadExtractor(candidate, pageUrl, subtitleCallback, callback)
                    }.getOrDefault(false)
                    if (extracted) found = true
                }
            }
        }
        return found
    }

    override suspend fun loadLinks(
        data: String, isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        if (data.isBlank()) return false
        if (isDirectMedia(data)) {
            runCatching { directLink(data, mainUrl, callback) }
            return true
        }
        return collectFiveTVPage(data, 0, subtitleCallback, callback, LinkedHashSet())
    }
}

