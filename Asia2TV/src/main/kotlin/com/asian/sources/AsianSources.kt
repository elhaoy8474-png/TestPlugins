package com.asian.sources

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.loadExtractor
import org.jsoup.nodes.Element
import java.net.URLEncoder
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Site-specific public HTML parsers for the four Asian catalogues.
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

    protected fun episodeNumber(text: String): Int? {
        val normalized = text.map { ch ->
            when (ch) {
                '٠' -> '0'; '١' -> '1'; '٢' -> '2'; '٣' -> '3'; '٤' -> '4'
                '٥' -> '5'; '٦' -> '6'; '٧' -> '7'; '٨' -> '8'; '٩' -> '9'
                else -> ch
            }
        }.joinToString("")
        val explicit = Regex("(?:episode|ep|الحلقة)\\s*0*(\\d+)", RegexOption.IGNORE_CASE)
            .find(normalized)?.groupValues?.getOrNull(1)?.toIntOrNull()
        return explicit ?: Regex("(?:^|\\D)(\\d+)\\s*$").find(normalized)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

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

    protected suspend fun extractPublicLinks(
        pageUrl: String,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val pageReferer = runCatching {
            java.net.URI(pageUrl).let { "${it.scheme}://${it.host}/" }
        }.getOrDefault(mainUrl)
        val response = app.get(pageUrl, referer = pageReferer)
        if (response.code !in 200..299) return false
        val doc = response.document
        val targets = LinkedHashSet<String>()
        // Keep the episode page first: many supported extractors resolve from its URL.
        targets.add(pageUrl)
        doc.select(
            "li.serverslist[data-server], [data-server], " +
                "iframe[src], iframe[data-src], iframe[data-original], " +
                "video[src], video source[src], " +
                "a[href*=/embed/], a[href*=player], a[href*=watch], " +
                "button[data-server-url], a[data-server-url], link[itemprop=embedUrl][href], " +
                "[data-etk-hosted-src], [data-etk-hosted-entry]"
        ).forEach { el ->
            val attrs = listOf(
                "data-server", "data-server-url", "data-etk-hosted-src",
                "data-etk-hosted-entry", "data-src", "data-original", "src", "href"
            )
            attrs.firstNotNullOfOrNull { attr ->
                if (el.hasAttr(attr)) absolute(el, attr) else null
            }?.let { candidate ->
                if (candidate.startsWith("http") && candidate != pageUrl) targets.add(candidate)
            }
        }
        // Prefer the explicit player URLs over asking extractors to parse the site page
        // again. A single slow/dead server must not block the remaining alternatives.
        if (targets.size > 1) targets.remove(pageUrl)
        val emitted = LinkedHashSet<String>()
        val callbackLock = Any()
        val safeSubtitle: (SubtitleFile) -> Unit = { subtitle ->
            synchronized(callbackLock) { subtitleCallback(subtitle) }
        }
        val safeLink: (ExtractorLink) -> Unit = { link ->
            synchronized(callbackLock) {
                if (emitted.add(link.url)) callback(link)
            }
        }
        val semaphore = Semaphore(4)
        supervisorScope {
            targets.toList().map { target ->
                async {
                    try {
                        withTimeoutOrNull(14_000L) {
                            semaphore.withPermit {
                                loadExtractor(target, pageUrl, safeSubtitle, safeLink)
                            }
                        }
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                }
            }.awaitAll()
        }
        return synchronized(callbackLock) { emitted.isNotEmpty() }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean = extractPublicLinks(data, subtitleCallback, callback)
}

class Asia2TVProvider : AsianSiteProvider() {
    companion object {
        private const val MIRROR_URL = "https://ww1.asia2tv.pw"
    }

    override var mainUrl = "https://asia2tv.com"
    override var name = "Asia2TV"
    override val homeSections = listOf(
        "/newepisode" to "الحلقات الجديدة",
        "/series" to "المسلسلات",
        "/movies" to "الأفلام",
        "/catalog" to "دليل الأعمال"
    )
    private val mirrorSections = listOf(
        "/category/new-episodes/" to "المرآة — الحلقات الجديدة",
        "/category/asian-drama/" to "المرآة — الدراما الآسيوية",
        "/category/asian-drama/korean/" to "الدراما الكورية",
        "/category/asian-drama/japanese/" to "الدراما اليابانية",
        "/category/asian-drama/chinese-taiwanese/" to "الدراما الصينية والتايوانية",
        "/category/asian-drama/thai/" to "الدراما التايلاندية",
        "/category/asian-drama/kshow/" to "برامج الترفيه",
        "/category/asian-movies/" to "الأفلام الآسيوية",
        "/status/ongoing-drama/" to "الدراما المستمرة",
        "/completed-dramas/" to "الدراما المكتملة",
        "/status/upcoming-drama/" to "الدراما القادمة"
    )
    override val mainPage get() = mainPageOf(
        *(homeSections.map { (path, title) -> "$mainUrl$path" to title } +
            mirrorSections.map { (path, title) -> "$MIRROR_URL$path" to title }).toTypedArray()
    )
    override val cardSelector = "a[href*='/serie/'], a[href*='/movie/'], a[href*='/episode/']"

    private fun isMirror(url: String): Boolean =
        url.contains("ww1.asia2tv.pw", ignoreCase = true)

    override fun pageUrl(path: String, page: Int): String {
        val base = if (path.startsWith("http")) path else fixUrl(path)
        if (page <= 1) return base
        return if (isMirror(base)) {
            "${base.trimEnd('/')}/page/$page/"
        } else {
            val separator = if (base.contains("?")) "&" else "?"
            "$base${separator}page=$page"
        }
    }

    override fun parseCards(
        document: org.jsoup.nodes.Document,
        sectionPath: String
    ): List<SearchResponse> {
        if (isMirror(sectionPath)) return parseMirrorCards(document, sectionPath)
        return parseCards(document)
    }

    private fun parseMirrorCards(
        document: org.jsoup.nodes.Document,
        sectionPath: String
    ): List<SearchResponse> {
        val results = LinkedHashMap<String, SearchResponse>()
        val forcedMovie = sectionPath.contains("asian-movies", true)
        document.select(".box-item, .postmovie, article, .post").forEach { card ->
            val anchor = if (card.tagName() == "a") card else
                card.select("h2 a[href], h3 a[href], .postmovie-photo > a[href], a[href]").firstOrNull()
                    ?: return@forEach
            val href = absolute(anchor) ?: return@forEach
            if (!isMirror(href) || href.contains("/category/") || href.contains("/genre/") ||
                href.contains("/status/") || href.contains("/page/")) return@forEach
            val title = card.selectFirst("h2, h3, .titlepisode")?.text()?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: anchor.attr("title").trim().takeIf { it.isNotBlank() }
                ?: anchor.selectFirst("img")?.attr("alt")?.trim()?.takeIf { it.isNotBlank() }
                ?: anchor.text().trim()
            if (title.length < 2) return@forEach
            val image = anchor.select("img").firstOrNull()
            val poster: String? = if (image == null) null else
                absolute(image, "src") ?: absolute(image, "data-src") ?: absolute(image, "data-lazy-src")
            val isEpisode = title.contains("الحلقة") || href.contains("الحلقة") ||
                Regex("/episode[s]?/", RegexOption.IGNORE_CASE).containsMatchIn(href)
            val item = if (forcedMovie && !isEpisode) {
                newMovieSearchResponse(title, href, TvType.Movie) { posterUrl = poster }
            } else {
                newTvSeriesSearchResponse(title, href, TvType.TvSeries) { posterUrl = poster }
            }
            results.putIfAbsent(href.substringBefore("#"), item)
        }
        return results.values.toList()
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val requested = request.data.ifBlank { homeSections.firstOrNull()?.first ?: "/" }
        val target = if (requested.startsWith("http")) requested else fixUrl(requested)
        val response = app.get(pageUrl(target, page))
        if (response.code !in 200..299) return newHomePageResponse(request.name, emptyList())
        val items = if (isMirror(target)) parseMirrorCards(response.document, target)
            else parseCards(response.document)
        return newHomePageResponse(request.name, items)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val primary = runCatching { app.get("$mainUrl/catalog?q=$encoded") }
            .getOrNull()?.takeIf { it.code in 200..299 }?.document
            ?.let { parseCards(it) }.orEmpty()
        val mirror = runCatching { app.get("$MIRROR_URL/?s=$encoded") }
            .getOrNull()?.takeIf { it.code in 200..299 }?.document
            ?.let { parseMirrorCards(it, MIRROR_URL) }.orEmpty()
        return (primary + mirror).distinctBy { it.url }
    }

    private fun parseMirrorEpisodes(doc: org.jsoup.nodes.Document, poster: String?): List<Episode> {
        val episodes = LinkedHashMap<String, Episode>()
        doc.select(".loop-episode a[href], .box-episode .loop-episode a[href]").forEach { anchor ->
            val href = absolute(anchor) ?: return@forEach
            if (!isMirror(href)) return@forEach
            val label = anchor.selectFirst(".titlepisode")?.text()?.trim()
                ?.ifBlank { anchor.text().trim() } ?: anchor.text().trim()
            if (label.isBlank()) return@forEach
            val number = episodeNumber(label) ?: return@forEach
            episodes.putIfAbsent(href, newEpisode(href) {
                name = label
                episode = number
                season = 1
                posterUrl = poster
            })
        }
        return episodes.values.sortedBy { it.episode ?: Int.MAX_VALUE }
    }

    private suspend fun loadMirrorPage(url: String): LoadResponse? {
        val response = app.get(url, referer = MIRROR_URL)
        if (response.code !in 200..299) return null
        var doc = response.document
        var seriesUrl = url
        if (doc.selectFirst(".single-episode") != null) {
            val dramaAnchor = doc.select("a.drama-name[href]").firstOrNull()
                ?: return null
            val parent: String = absolute(dramaAnchor) ?: return null
            val seriesResponse = app.get(parent, referer = MIRROR_URL)
            if (seriesResponse.code !in 200..299) return null
            doc = seriesResponse.document
            seriesUrl = parent
        }
        val title = pageTitle(doc)
        val poster = pagePoster(doc)
        val plot = pagePlot(doc)
        val episodes = parseMirrorEpisodes(doc, poster)
        if (episodes.isNotEmpty()) {
            return newTvSeriesLoadResponse(title, seriesUrl, TvType.TvSeries, episodes) {
                posterUrl = poster
                this.plot = plot
            }
        }
        return newMovieLoadResponse(title, url, TvType.Movie, url) {
            posterUrl = poster
            this.plot = plot
        }
    }
    override val searchPath: (String) -> String = {
        "/catalog?q=${URLEncoder.encode(it, "UTF-8")}"
    }

    /**
     * Asia2TV's current catalog is not a WordPress-style post list.
     * Each work is a direct /serie/{id} or /movie/{id} anchor; only these canonical routes are emitted. Parsing
     * generic article wrappers caused the first nested link/title to be
     * reused for several cards and silently classified unknown URLs as series.
     */
    override fun parseCards(document: org.jsoup.nodes.Document): List<SearchResponse> {
        val results = LinkedHashMap<String, SearchResponse>()
        document.select("a[href*='/serie/'], a[href*='/movie/'], a[href*='/episode/']").forEach { anchor ->
            val href = absolute(anchor) ?: return@forEach
            val isMovie = Regex("/movie/\\d+").containsMatchIn(href)
            val isSeries = Regex("/serie/\\d+").containsMatchIn(href)
            val isEpisode = Regex("/episode/\\d+").containsMatchIn(href)
            if (!isMovie && !isSeries && !isEpisode) return@forEach

            val image = anchor.selectFirst("img")
            val title = anchor.selectFirst("h2, h3, .mt-result-title, .c-work-title, .c-card-title")
                ?.text()?.trim()?.takeIf { it.isNotBlank() }
                ?: image?.attr("alt")?.trim()?.takeIf { it.isNotBlank() }
                ?: anchor.attr("aria-label").trim().takeIf { it.isNotBlank() }
                ?: anchor.attr("title").trim().takeIf { it.isNotBlank() }
                ?: anchor.text().replace(Regex("(?i)VIP|مجاني|مميز|قريبًا|حفظ|القصة|البرومو|ASIA2TV"), " ")
                    .replace(Regex("\\s+"), " ").trim()
            if (title.length < 2) return@forEach

            val poster = absolute(image, "src")
                ?: absolute(image, "data-responsive-source")
                ?: absolute(image, "data-src")
                ?: absolute(image, "data-lazy-src")
            val item = if (isMovie) {
                newMovieSearchResponse(title, href, TvType.Movie) { posterUrl = poster }
            } else {
                // Latest-episode cards open their episode URL; load() resolves the parent series.
                newTvSeriesSearchResponse(title, href, TvType.TvSeries) { posterUrl = poster }
            }
            results.putIfAbsent(href.substringBefore("#"), item)
        }
        return results.values.toList()
    }

    private fun parseAsia2Episodes(doc: org.jsoup.nodes.Document, poster: String?): List<Episode> {
        val defaultSeason = Regex("(?:الموسم|season)\\s*0*(\\d+)", RegexOption.IGNORE_CASE)
            .find(doc.text())?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1
        val episodes = LinkedHashMap<String, Episode>()
        doc.select("a[href*='/episode/']").forEach { anchor ->
            val href = absolute(anchor) ?: return@forEach
            val number = episodeNumber(anchor.text()) ?: episodeNumber(anchor.attr("aria-label"))
                ?: episodeNumber(anchor.attr("title")) ?: return@forEach
            val season = anchor.parents().firstOrNull {
                it.hasAttr("data-season") || it.hasAttr("data-season-panel") ||
                    it.id().startsWith("season", true) || it.hasClass("season-panel")
            }?.let { node ->
                Regex("\\d+").find(node.attr("data-season").ifBlank { node.attr("data-season-panel").ifBlank { node.id() } })
                    ?.value?.toIntOrNull()
            } ?: defaultSeason
            episodes.putIfAbsent(href, newEpisode(href) {
                name = "الحلقة $number"
                episode = number
                this.season = season
                posterUrl = poster
            })
        }
        return episodes.values.sortedWith(compareBy<Episode> { it.season ?: 1 }.thenBy { it.episode ?: Int.MAX_VALUE })
    }

    override suspend fun load(url: String): LoadResponse? {
        if (isMirror(url)) return loadMirrorPage(url)
        val response = app.get(url)
        if (response.code !in 200..299) return null
        var doc = response.document
        var seriesUrl = url
        // New-episodes listings point to /episode/{id}; CloudStream must load
        // the parent /serie/{id} catalogue page so every available episode appears.
        if (url.contains("/episode/", true)) {
            val parent = doc.select("a[href*='/serie/']").firstOrNull()?.let { absolute(it) }
                ?: return null
            val seriesResponse = app.get(parent)
            if (seriesResponse.code !in 200..299) return null
            doc = seriesResponse.document
            seriesUrl = parent
        }
        val title = pageTitle(doc)
        val poster = pagePoster(doc)
        val plot = pagePlot(doc)
        val episodeMap = LinkedHashMap<String, Episode>()
        parseAsia2Episodes(doc, poster).forEach { episodeMap.putIfAbsent(it.data, it) }
        val linkedPages = doc.select("a[href*='?page='], a[href*='&page=']")
            .mapNotNull { Regex("[?&]page=(\\d+)").find(it.attr("href"))?.groupValues?.getOrNull(1)?.toIntOrNull() }
            .filter { it > 1 && it <= 20 }.distinct().sorted()
        for (page in linkedPages) {
            val pageUrl = seriesUrl + (if (seriesUrl.contains("?")) "&" else "?") + "page=" + page + "#episodes"
            val pageResponse = app.get(pageUrl)
            if (pageResponse.code in 200..299) {
                parseAsia2Episodes(pageResponse.document, poster)
                    .forEach { episodeMap.putIfAbsent(it.data, it) }
            }
        }
        val episodes = episodeMap.values.toList()
        if (seriesUrl.contains("/serie/", true) || episodes.isNotEmpty()) return newTvSeriesLoadResponse(title, seriesUrl, TvType.TvSeries, episodes) {
            posterUrl = poster
            this.plot = plot
        }
        return newMovieLoadResponse(title, url, TvType.Movie, url) {
            posterUrl = poster
            this.plot = plot
        }
    }

    private suspend fun findMirrorEpisode(primaryDoc: org.jsoup.nodes.Document): String? {
        val primaryEpisodeNumber = episodeNumber(pageTitle(primaryDoc))
            ?: episodeNumber(primaryDoc.text())
        val primarySeriesAnchor = primaryDoc.selectFirst("a[href*='/serie/']")
        val seriesName = primarySeriesAnchor?.text()?.trim()?.takeIf { it.length > 1 }
            ?: return null
        val query = URLEncoder.encode(seriesName, "UTF-8")
        val searchDoc = runCatching { app.get("$MIRROR_URL/?s=$query").document }.getOrNull()
            ?: return null
        val candidates = LinkedHashSet<String>()
        searchDoc.select(".box-item a[href], .postmovie a[href], h2 a[href], h3 a[href]").forEach { a ->
            val href = absolute(a) ?: return@forEach
            if (isMirror(href) && !href.contains("/category/") &&
                !href.contains("الحلقة") && !href.contains("/page/")) candidates.add(href)
        }
        for (candidate in candidates) {
            val seriesDoc = runCatching { app.get(candidate, referer = MIRROR_URL).document }.getOrNull()
                ?: continue
            val matching = parseMirrorEpisodes(seriesDoc, pagePoster(seriesDoc))
            val episode = matching.firstOrNull { it.episode == primaryEpisodeNumber }
                ?: matching.firstOrNull {
                    (it.name ?: "").trim().equals(pageTitle(primaryDoc).trim(), ignoreCase = true)
                }
            if (episode != null) return episode.data
        }
        return null
    }

    override suspend fun loadLinks(
        data: String, isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        // The current .com guest page may expose only the official login/VIP gate.
        // Do not scrape trailers or attempt to bypass that gate: look for the same public
        // episode on the independently published WordPress mirror instead.
        if (isMirror(data)) return extractPublicLinks(data, subtitleCallback, callback)
        val response = app.get(data, referer = mainUrl)
        if (response.code !in 200..299) return false
        val doc = response.document
        if (doc.select("a.c-watch-entry[href*=/login]").isNotEmpty()) {
            val mirrorEpisode = findMirrorEpisode(doc)
            return if (mirrorEpisode != null) {
                extractPublicLinks(mirrorEpisode, subtitleCallback, callback)
            } else false
        }
        return extractPublicLinks(data, subtitleCallback, callback)
    }
}

class FiveTVProvider : AsianSiteProvider() {
    override var mainUrl = "https://5tv.rest"
    override var name = "FiveTV"
    override val homeSections = listOf(
        "/" to "الرئيسية",
        "/category/اسيوي/" to "المسلسلات الآسيوية",
        "/latest-series/" to "أحدث المسلسلات",
        "/latest-movies/" to "أحدث الأفلام",
        "/discover/" to "اكتشف المحتوى",
        "/latest-episodes/" to "آخر الحلقات"
    )
    override val cardSelector = ".ftv-content-card, .ftv-series-card, .ftv-movie-card, article, .post"

    override suspend fun load(url: String): LoadResponse? {
        val response = app.get(url)
        if (response.code !in 200..299) return null
        val doc = response.document
        val title = pageTitle(doc)
        val poster = pagePoster(doc)
        val plot = pagePlot(doc)
        val episodes = parseEpisodes(doc,
            ".ftv-series-episode-card[href], .ftv-episode-card[href], .ftv-episode-completion-item a[href], a[href*='/episode/']", poster)
        if (episodes.isNotEmpty()) return newTvSeriesLoadResponse(title, url, TvType.TvSeries, episodes) {
            posterUrl = poster
            this.plot = plot
        }
        return newMovieLoadResponse(title, url, TvType.Movie, url) {
            posterUrl = poster
            this.plot = plot
        }
    }
}

class CimaLightAsianProvider : AsianSiteProvider() {
    override var mainUrl = "https://e.cimalight.co"
    override var name = "CimaLight آسيوي"
    override val homeSections = listOf(
        "/newvideos.php" to "أحدث الإضافات",
        "/topvideos.php" to "الأكثر مشاهدة",
        "/movies.php" to "كل الأفلام",
        "/all-series.php" to "كل المسلسلات",
        "/episodes.php" to "أحدث الحلقات",
        "/category.php?cat=asian-series" to "مسلسلات آسيوية",
        "/category.php?cat=asian-movies" to "أفلام آسيوية",
        "/category.php?cat=indian-series" to "مسلسلات هندية",
        "/category.php?cat=turkish-series25" to "مسلسلات تركية",
        "/category.php?cat=arabic-series18" to "مسلسلات عربية",
        "/category.php?cat=english-series7" to "مسلسلات أجنبية"
    )
    override val cardSelector = ".block-series, .pm-video, .pm-video-thumb, .pm-li-video, .item, article"
    override val searchPath: (String) -> String = { "/search.php?keywords=${URLEncoder.encode(it, "UTF-8")}" }

    override suspend fun load(url: String): LoadResponse? {
        val response = app.get(url)
        if (response.code !in 200..299) return null
        val doc = response.document
        val title = pageTitle(doc)
        val poster = pagePoster(doc)
        val plot = pagePlot(doc)
        val episodes = parseEpisodes(doc,
            "a[href*='watch.php'], .SeasonsBox a[href], .serie_eps a[href], .episodes a[href]", poster)
        if (episodes.isNotEmpty()) return newTvSeriesLoadResponse(title, url, TvType.TvSeries, episodes) {
            posterUrl = poster
            this.plot = plot
        }
        return newMovieLoadResponse(title, url, TvType.Movie, url) {
            posterUrl = poster
            this.plot = plot
        }
    }

    override suspend fun loadLinks(
        data: String, isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val watchUrl = if (data.contains("watch.php", true)) data else {
            val id = Regex("[?&]vid=([^&]+)").find(data)?.groupValues?.getOrNull(1)
            if (id != null) "$mainUrl/watch.php?vid=$id" else data
        }
        return extractPublicLinks(watchUrl, subtitleCallback, callback)
    }
}

class AsiaShowProvider : AsianSiteProvider() {
    override var mainUrl = "https://asiashow.net"
    override var name = "AsiaShow"
    override val homeSections = listOf(
        "/series/" to "المسلسلات",
        "/movies/" to "الأفلام",
        "/أخر-الحلقات/" to "أحدث الحلقات",
        "/genre/animation/" to "الأنمي",
        "/genre/shows/" to "البرامج"
    )
    override fun pageUrl(path: String, page: Int): String {
        if (page <= 1) return fixUrl(path)
        val base = fixUrl(path).trimEnd('/')
        return if (base.contains("?")) "$base&paged=$page" else "$base/page/$page/"
    }

    override val cardSelector = ".e-loop-item, .elementor-post, .ts-post, article, .post"

    override fun parseCards(
        document: org.jsoup.nodes.Document,
        sectionPath: String
    ): List<SearchResponse> {
        val items = super.parseCards(document)
        if (!sectionPath.contains("animation", true)) return items
        return items.map { item ->
            if (item.url.contains("/movies/", true)) item
            else newAnimeSearchResponse(item.name, item.url, TvType.Anime) {
                posterUrl = item.posterUrl
            }
        }
    }

    override suspend fun load(url: String): LoadResponse? {
        val response = app.get(url)
        if (response.code !in 200..299) return null
        var doc = response.document
        var seriesUrl = url
        if (url.contains("/episodes/", true)) {
            val parent = doc.select("a[href*='/series/']").firstOrNull()?.let { absolute(it) }
            if (!parent.isNullOrBlank()) {
                val seriesResponse = app.get(parent)
                if (seriesResponse.code !in 200..299) return null
                doc = seriesResponse.document
                seriesUrl = parent
            }
        }
        val title = pageTitle(doc)
        val poster = pagePoster(doc)
        val plot = pagePlot(doc)
        val episodes = parseEpisodes(doc,
            "a[href*='/episodes/'], .etk-series-episodes a[href]", poster)
        if (episodes.isNotEmpty()) return newTvSeriesLoadResponse(title, seriesUrl, TvType.TvSeries, episodes) {
            posterUrl = poster
            this.plot = plot
        }
        return newMovieLoadResponse(title, url, TvType.Movie, url) {
            posterUrl = poster
            this.plot = plot
        }
    }

    override suspend fun loadLinks(
        data: String, isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val response = app.get(data, referer = mainUrl)
        if (response.code !in 200..299) return false
        val doc = response.document
        val hosted = doc.selectFirst("[data-etk-hosted-src]")?.attr("data-etk-hosted-src")
        val entry = doc.selectFirst("[data-etk-hosted-entry]")?.attr("data-etk-hosted-entry")
        val candidates = listOfNotNull(hosted, entry).filter { it.startsWith("http") }.distinct()
        var found = false
        for (candidate in candidates) {
            runCatching {
                loadExtractor(candidate, data, subtitleCallback) {
                    found = true
                    callback(it)
                }
            }
        }
        if (found) return true
        return extractPublicLinks(data, subtitleCallback, callback)
    }
}
