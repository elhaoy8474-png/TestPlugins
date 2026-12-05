package com.asian.sources

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.net.URLEncoder

/**
 * Asia2TV's current public site adapter.
 *
 * The site now uses /serie/{id}, /movie/{id}, /episode/{id}, and /ar/catalog?q=...
 * Playback is intentionally fail-closed: only an actual public player/embed on
 * the episode page is handed to registered extractors. Login/VIP gates are not
 * bypassed and no hidden media/API endpoint is guessed.
 */
class Asia2TVProviderV2 : MainAPI() {
    override var mainUrl = "https://www.asia2tv.com"
    override var name = "Asia2TV"
    override var lang = "ar"
    override val hasMainPage = true
    override val hasQuickSearch = true
    override val hasDownloadSupport = false
    override val supportedTypes = setOf(TvType.TvSeries, TvType.Movie, TvType.AsianDrama)

    private val headers = mapOf(
        "User-Agent" to "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36",
        "Accept-Language" to "ar,en-US;q=0.9,en;q=0.8",
        "Referer" to "$mainUrl/"
    )

    override val mainPage = mainPageOf(
        "$mainUrl/ar/series" to "المسلسلات",
        "$mainUrl/ar/catalog?sort=latest" to "أحدث الأعمال"
    )

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val base = request.data.ifBlank { "$mainUrl/ar/series" }
        val target = if (page <= 1) base else {
            val separator = if (base.contains("?")) "&" else "?"
            "$base${separator}page=$page"
        }
        val response = try { app.get(target, headers = headers) } catch (_: Exception) {
            return newHomePageResponse(request.name, emptyList())
        }
        if (response.code !in 200..299) return newHomePageResponse(request.name, emptyList())
        return newHomePageResponse(request.name, Asia2TVPageParser.parseCatalog(response.document).mapNotNull { entry ->
            entry.toSearchResponse()
        })
    }

    override suspend fun search(query: String): List<SearchResponse> {
        if (query.isBlank()) return emptyList()
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val target = "$mainUrl/ar/catalog?q=$encoded&browse=1"
        val response = try { app.get(target, headers = headers) } catch (_: Exception) { return emptyList() }
        if (response.code !in 200..299) return emptyList()
        return Asia2TVPageParser.parseCatalog(response.document).mapNotNull { it.toSearchResponse() }
    }

    override suspend fun quickSearch(query: String): List<SearchResponse>? = search(query)

    private fun Asia2TVPageParser.CatalogEntry.toSearchResponse(): SearchResponse? {
        if (title.isBlank() || url.isBlank()) return null
        return if (kind == "movie") {
            newMovieSearchResponse(title, url, TvType.Movie) { posterUrl = poster }
        } else {
            newTvSeriesSearchResponse(title, url, TvType.AsianDrama) { posterUrl = poster }
        }
    }

    private fun cleanHeading(document: Document): String {
        val heading = document.selectFirst("main h1, h1")?.text()?.trim().orEmpty()
        if (heading.isBlank()) return document.selectFirst("meta[property=og:title]")?.attr("content")
            ?.substringBefore(" | ")?.trim().orEmpty().ifBlank { document.title().substringBefore(" | ").trim() }
        val afterSlash = heading.substringAfterLast("/", heading).trim()
        return afterSlash
            .replace(Regex("\\s+(?:19|20)\\d{2}.*$"), "")
            .replace(Regex("\\s+(?:تقرير|حلقات مترجمة).*$"), "")
            .trim()
            .ifBlank { heading }
    }

    override suspend fun load(url: String): LoadResponse? {
        if (!url.startsWith(mainUrl)) return null
        val path = url.substringAfter(mainUrl).substringBefore("?").substringBefore("#")
        val isSeries = Regex("^/(?:ar/)?serie/\\d+/?$").matches(path)
        val isMovie = Regex("^/(?:ar/)?movie/\\d+/?$").matches(path)
        if (!isSeries && !isMovie) return null

        val response = try { app.get(url, headers = headers) } catch (_: Exception) { return null }
        if (response.code !in 200..299) return null
        val document = response.document
        val title = cleanHeading(document).ifBlank { return null }
        val posterMeta: String? = document.selectFirst("meta[property=og:image]")?.attr("content")
        val posterImage: org.jsoup.nodes.Element? = document.selectFirst("main img[src], main img[data-src]")
        val poster: String? = posterMeta?.takeIf { it.startsWith("http") }
            ?: if (posterImage != null) {
                val imageUrl: String = posterImage.attr("data-src").ifBlank { posterImage.attr("src") }
                imageUrl.takeIf { it.isNotBlank() }
            } else null
        val plot = document.selectFirst("meta[name=description], meta[property=og:description]")
            ?.attr("content")?.takeIf { it.isNotBlank() }

        if (isMovie) {
            return newMovieLoadResponse(title, url, TvType.Movie, url) {
                posterUrl = poster
                this.plot = plot
            }
        }

        val episodes = Asia2TVPageParser.parseEpisodes(document).map { item ->
            newEpisode(item.url) {
                name = item.title
                episode = item.number
                season = item.season
                posterUrl = poster
            }
        }
        if (episodes.isEmpty()) return null
        return newTvSeriesLoadResponse(title, url, TvType.AsianDrama, episodes) {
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
        if (!data.startsWith(mainUrl)) return false
        val path = data.substringAfter(mainUrl).substringBefore("?").substringBefore("#")
        if (!Regex("^/(?:ar/)?episode/\\d+/?$").matches(path) &&
            !Regex("^/(?:ar/)?movie/\\d+/?$").matches(path)
        ) return false

        val response = try { app.get(data, headers = headers) } catch (_: Exception) { return false }
        if (response.code !in 200..299) return false
        val document = response.document

        // A login redirect/button or absence of a real public player means no
        // playable guest source is exposed. Do not probe private APIs or guess URLs.
        if (Asia2TVPageParser.requiresLogin(document)) return false
        if (Asia2TVPageParser.isPremiumOnly(document)) return false

        val targets = Asia2TVPageParser.publicPlayerTargets(document)
        if (targets.isEmpty()) return false

        var found = false
        for (target in targets) {
            try {
                loadExtractor(target, data, subtitleCallback) { link ->
                    found = true
                    callback(link)
                }
            } catch (_: Exception) {
                // A failed source must not prevent trying other public embeds.
            }
        }
        return found
    }
}

/** Pure page parsing kept separate so it can be covered by JVM unit tests. */
internal object Asia2TVPageParser {
    internal data class CatalogEntry(
        val title: String,
        val url: String,
        val poster: String?,
        val kind: String
    )

    internal data class EpisodeEntry(
        val title: String,
        val url: String,
        val number: Int?,
        val season: Int
    )

    fun parseCatalog(document: Document): List<CatalogEntry> {
        val result = linkedMapOf<String, CatalogEntry>()
        document.select("a[href]").forEach { anchor ->
            val raw = anchor.attr("href").substringBefore("?").substringBefore("#")
            val match = Regex("^https?://(?:www\\.)?asia2tv\\.com/(?:ar/)?(serie|movie)/(\\d+)/?$")
                .find(raw)
                ?: Regex("^/(?:ar/)?(serie|movie)/(\\d+)/?$").find(raw)
                ?: return@forEach
            val kind = match.groupValues[1]
            val title = anchor.selectFirst("strong, h2, h3, .title")?.text()?.trim().orEmpty()
                .ifBlank { anchor.selectFirst("img[alt]")?.attr("alt")?.trim().orEmpty() }
                .ifBlank { anchor.attr("title").trim() }
            if (title.isBlank() || title.length > 180) return@forEach
            val id = match.groupValues[2]
            val url = "https://www.asia2tv.com/$kind/$id"
            val imageElement: org.jsoup.nodes.Element? = anchor.selectFirst("img")
            val imageUrl: String? = if (imageElement != null) {
                imageElement.attr("data-src").ifBlank { imageElement.attr("src") }
            } else null
            val image: String? = imageUrl?.takeIf { it.startsWith("http") }
            result.putIfAbsent(url, CatalogEntry(title, url, image, kind))
        }
        return result.values.toList()
    }

    fun parseEpisodes(document: Document): List<EpisodeEntry> {
        val result = linkedMapOf<String, EpisodeEntry>()
        document.select("a[href]").forEach { anchor ->
            val raw = anchor.attr("href").substringBefore("?").substringBefore("#")
            val match = Regex("^https?://(?:www\\.)?asia2tv\\.com/(?:ar/)?episode/(\\d+)/?$")
                .find(raw)
                ?: Regex("^/(?:ar/)?episode/(\\d+)/?$").find(raw)
                ?: return@forEach
            val text = anchor.text().replace(Regex("\\s+"), " ").trim()
            val number = Regex("(?:الحلقة|episode|ep\\.?)[^0-9]{0,8}(\\d+)", RegexOption.IGNORE_CASE)
                .find(text)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("^\\s*0*(\\d+)").find(text)?.groupValues?.get(1)?.toIntOrNull()
            val season = Regex("(?:الموسم|season)\\s*0*(\\d+)", RegexOption.IGNORE_CASE)
                .find(anchor.parent()?.parent()?.text().orEmpty())?.groupValues?.get(1)?.toIntOrNull() ?: 1
            val title = if (number != null) "الحلقة $number" else text.take(100).ifBlank { "حلقة" }
            val id = match.groupValues[1]
            val url = "https://www.asia2tv.com/episode/$id"
            result.putIfAbsent(url, EpisodeEntry(title, url, number, season))
        }
        return result.values.sortedWith(compareBy<EpisodeEntry> { it.season }.thenBy { it.number ?: Int.MAX_VALUE })
    }

    fun requiresLogin(document: Document): Boolean =
        document.select("a[href*='/login?episode='], a[href*='/login?work='], form[action*='/login']").isNotEmpty()

    fun isPremiumOnly(document: Document): Boolean {
        val markers = document.select("[data-access], .episode-access, .access-badge, .vip-badge, .premium-badge")
            .text()
        return Regex("(?:\\bVIP\\b|مميز|مدفوع|premium|members? only)", RegexOption.IGNORE_CASE)
            .containsMatchIn(markers)
    }

    fun publicPlayerTargets(document: Document): List<String> {
        val targets = linkedSetOf<String>()
        document.select("iframe[src], video[src], video source[src]").forEach { element ->
            val raw = element.attr("src").trim()
            if (raw.startsWith("https://") || raw.startsWith("http://")) targets.add(raw)
        }
        return targets.toList()
    }
}
