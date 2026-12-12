package com.fullmatchshows

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import java.net.URLEncoder

class FullMatchShows : MainAPI() {
    override var mainUrl = "https://fullmatchshows.com"
    override var name = "FullMatchShows"
    override var lang = "en"
    override val hasMainPage = true
    override val hasDownloadSupport = false
    override val supportedTypes = setOf(TvType.Movie)

    override val mainPage = mainPageOf(
        "$mainUrl/" to "Latest Matches",
        "$mainUrl/leagues/premier-league/" to "Premier League",
        "$mainUrl/leagues/la-liga/" to "La Liga",
        "$mainUrl/leagues/serie-a/" to "Serie A",
        "$mainUrl/leagues/bundesliga/" to "Bundesliga",
        "$mainUrl/leagues/ligue-1/" to "Ligue 1",
        "$mainUrl/leagues/champions-league/" to "Champions League",
        "$mainUrl/leagues/europa-league/" to "Europa League",
        "$mainUrl/leagues/saudi-pro-league/" to "Saudi Pro League"
    )

    private fun FullMatchShowsParser.MatchCard.toSearchResponse() = newMovieSearchResponse(title, url, TvType.Movie) {
        posterUrl = poster
        year?.let { this.year = it }
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val base = request.data.trimEnd('/')
        val url = if (page <= 1) request.data else "$base/page/$page/"
        val html = app.get(url, headers = mapOf("Referer" to "$mainUrl/", "User-Agent" to "Mozilla/5.0")).text
        val items = FullMatchShowsParser.parseCards(html, mainUrl).map { it.toSearchResponse() }
        return newHomePageResponse(request.name, items, FullMatchShowsParser.hasNextPage(html, mainUrl))
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val term = query.trim()
        if (term.isBlank()) return emptyList()
        val url = "$mainUrl/?s=${URLEncoder.encode(term, "UTF-8")}"
        val html = app.get(url, headers = mapOf("Referer" to "$mainUrl/", "User-Agent" to "Mozilla/5.0")).text
        return FullMatchShowsParser.parseCards(html, mainUrl).map { it.toSearchResponse() }
    }

    override suspend fun load(url: String): LoadResponse? {
        val html = app.get(url, headers = mapOf("Referer" to "$mainUrl/", "User-Agent" to "Mozilla/5.0")).text
        val details = FullMatchShowsParser.parseDetails(html, url)
        if (details.title.isBlank()) return null
        return newMovieLoadResponse(details.title, url, TvType.Movie, url) {
            posterUrl = details.poster
            plot = details.plot
            tags = details.tags
            details.year?.let { year = it }
        }
    }

    override suspend fun loadLinks(data: String, isCasting: Boolean, subtitleCallback: (SubtitleFile) -> Unit, callback: (ExtractorLink) -> Unit): Boolean {
        val html = app.get(data, headers = mapOf("Referer" to "$mainUrl/", "User-Agent" to "Mozilla/5.0")).text
        val links = FullMatchShowsParser.extractPlayerUrls(html, data)
        var found = false
        for (url in links) {
            try {
                val extension = url.substringBefore('?').substringAfterLast('.', "").lowercase()
                if (extension in setOf("m3u8", "mp4", "webm", "mpd")) {
                    val linkType = when (extension) {
                        "m3u8" -> ExtractorLinkType.M3U8
                        "mpd" -> ExtractorLinkType.DASH
                        else -> ExtractorLinkType.VIDEO
                    }
                    callback.invoke(newExtractorLink(name, "FullMatchShows", url, linkType) {
                        referer = data
                        quality = Qualities.Unknown.value
                    })
                    found = true
                } else if (loadExtractor(url, data, subtitleCallback, callback)) {
                    found = true
                }
            } catch (_: Exception) { }
        }
        return found
    }
}
