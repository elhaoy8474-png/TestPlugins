package com.faselhd

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URI

internal object FaselHDParser {
    internal data class Card(
        val title: String,
        val url: String,
        val poster: String?,
        val isMovie: Boolean,
        val isAnime: Boolean,
        val isAsianDrama: Boolean = false
    )

    internal data class EpisodeItem(
        val title: String,
        val url: String,
        val number: Int
    )

    internal data class SeasonItem(
        val url: String,
        val number: Int
    )

    fun absoluteUrl(baseUrl: String, raw: String): String {
        val value = raw.trim()
            .replace("\\/", "/")
            .replace("&amp;", "&")
            .replace("&#038;", "&")
        if (value.isBlank()) return ""
        return try {
            URI(baseUrl).resolve(value).toString()
        } catch (_: Exception) {
            value
        }
    }

    fun isChallengePage(html: String): Boolean {
        if (html.isBlank()) return false
        val lower = html.lowercase()
        val markers = listOf(
            "cf-chl-",
            "challenge-platform",
            "cdn-cgi/challenge-platform",
            "just a moment",
            "checking your browser",
            "verify you are human",
            "performing security verification",
            "enable javascript and cookies to continue"
        )
        return markers.any { lower.contains(it) }
    }

    private fun cleanText(value: String?): String =
        value.orEmpty()
            .replace(Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun Element.cardTitle(): String {
        val imageTitle = cleanText(selectFirst("img")?.attr("alt"))
        val title = imageTitle
             .ifBlank { cleanText(attr("title")) }
             .ifBlank { cleanText(selectFirst(".title, .h1, .h2, .h3, .h4, .h5")?.text()) }
             .ifBlank { cleanText(text()) }
        return cleanText(title.lineSequence().firstOrNull { it.isNotBlank() })
    }

    private fun Element.cardPoster(baseUrl: String): String? {
        val image = selectFirst("img")
            ?: parent()?.selectFirst("img")
            ?: parent()?.parent()?.selectFirst("img")
            ?: return null
        val raw = image.attr("data-src")
            .ifBlank { image.attr("data-lazy-src") }
            .ifBlank { image.attr("data-original") }
            .ifBlank { image.attr("src") }
        return raw.takeIf { it.isNotBlank() && !it.startsWith("data:") }
            ?.let { absoluteUrl(baseUrl, it) }
    }

    private fun classify(path: String): Pair<Boolean, Boolean>? {
        val normalized = path.lowercase()
        // Episode feeds are not series catalog entries. Anime has its own
        // episode route family on the live site.
        if (normalized.startsWith("/episodes/") ||
            normalized.startsWith("/asian-episodes/") ||
            normalized.startsWith("/anime-episodes/")) return null
        if (normalized.startsWith("/movies/") ||
            normalized.startsWith("/all-movies/") ||
            normalized.startsWith("/asian-movies/") ||
            normalized.startsWith("/anime-movies/") ||
            normalized.startsWith("/dubbed-movies/") ||
            normalized.startsWith("/hindi/")) return true to false
        if (normalized.startsWith("/anime/") ||
            normalized.startsWith("/recent_anime/")) return false to true
        if (normalized.startsWith("/series/") ||
            normalized.startsWith("/seasons/") ||
            normalized.startsWith("/asian_seasons/") ||
            normalized.startsWith("/asian-series/") ||
            normalized.startsWith("/recent_asian/") ||
            normalized.startsWith("/tvshows/") ||
            normalized.startsWith("/recent_series/") ||
            normalized.startsWith("/recent_tvshows/") ||
            normalized.startsWith("/tv-shows/")) return false to false
        return null
    }

    fun parseCards(html: String, baseUrl: String): List<Card> {
        val document = Jsoup.parse(html, baseUrl)
        val cards = linkedMapOf<String, Card>()

        // FaselHD search results use .postDiv cards. The title (.h1) can be
        // a sibling of the image link, not a descendant of the anchor itself.
        // Parse the whole card first, then fall back to generic linked cards.
        val postCards = document.select(".postDiv, .result, .search-item, .search-result, article")
        // The live /main page uses .blockMovie wrappers. Titles may be siblings
        // of the poster link, so parse the wrapper instead of only the anchor.
        val blockMovieCards = document.select(".blockMovie")
        val featuredCards = document.select(".slideContent")

        // classify() filters navigation/episode links; the URL-keyed map
        // removes duplicate anchors found inside the same card wrapper.
        val candidates: List<Element> =
            postCards + blockMovieCards + featuredCards + document.select("a[href]")

        candidates.forEach { candidate ->
            val anchor = if (candidate.tagName().equals("a", true)) {
                candidate
            } else {
                candidate.selectFirst("a[href]") ?: return@forEach
            }
            val href = anchor.attr("href").trim()
            if (href.isBlank()) return@forEach
            val url = absoluteUrl(baseUrl, href).substringBefore("#")
            val path = try { URI(url).path.orEmpty() } catch (_: Exception) { "" }
            val kind = classify(path) ?: return@forEach

            val title = candidate.selectFirst(".h1, .title, .h2, .h3, .h4, .h5")
                ?.text()?.trim().orEmpty()
                .ifBlank { anchor.cardTitle() }
            if (title.isBlank() || title.length > 220) return@forEach

            val poster = candidate.cardPoster(baseUrl) ?: anchor.cardPoster(baseUrl)
            val asianDrama = !kind.first && !kind.second &&
                (path.startsWith("/asian") || path.startsWith("/recent_asian"))
            cards.putIfAbsent(url, Card(title, url, poster, kind.first, kind.second, asianDrama))
        }
        return cards.values.toList()
    }

    /**
     * Search pages are less consistent than catalog pages: some themes return
     * postDiv cards, others return bare anchors or AJAX fragments. Mirror the
     * proven CS-AR extraction strategy, but validate host/type and reject
     * episode/navigation links before creating results.
     */
    fun parseSearchCards(html: String, baseUrl: String): List<Card> {
        if (html.isBlank() || isChallengePage(html)) return emptyList()
        val document = Jsoup.parse(html, baseUrl)
        val baseHost = runCatching { URI(baseUrl).host.orEmpty().removePrefix("www.") }
            .getOrDefault("")
        val cards = linkedMapOf<String, Card>()
        val wrappers = document.select(
            "#postList .postDiv, #postList article, .postDiv, .blockMovie, " +
                ".result, .search-item, .search-result, article"
        )

        // Some AJAX themes return a bare list of anchors without a card
        // wrapper. Include those anchors as candidates as well; the URL map
        // below safely deduplicates them against their parent wrappers.
        val candidates = (wrappers + document.select("a[href]")).distinct()

        candidates.forEach { candidate ->
            val anchor = if (candidate.tagName().equals("a", true)) {
                candidate
            } else {
                candidate.selectFirst("a[href]") ?: return@forEach
            }
            // For a bare anchor the anchor itself is the result card;
            // using its parent can accidentally borrow a neighboring title/poster.
            val wrapper = candidate
            val rawHref = anchor.attr("href").trim()
            if (rawHref.isBlank() || rawHref.startsWith("#") ||
                rawHref.startsWith("javascript:", true)) return@forEach

            val url = absoluteUrl(baseUrl, rawHref).substringBefore("#")
            val uri = runCatching { URI(url) }.getOrNull() ?: return@forEach
            val host = uri.host.orEmpty().removePrefix("www.")
            if (!uri.scheme.orEmpty().startsWith("http") || host.isBlank() ||
                (baseHost.isNotBlank() && host != baseHost)) return@forEach

            val path = uri.path.orEmpty().lowercase()
            if (path.contains("episode") || path.startsWith("/category/") ||
                path.startsWith("/tag/") || path.startsWith("/author/") ||
                path.startsWith("/page/") || path.startsWith("/wp-")) return@forEach

            val title = wrapper.selectFirst(".h1, .h4, .h5, .title, h1, h2, h3, h4, h5")
                ?.text()?.let(::cleanText).orEmpty()
                .ifBlank { cleanText(anchor.attr("title")) }
                .ifBlank { cleanText(anchor.selectFirst("img")?.attr("alt")) }
                .ifBlank { cleanText(anchor.text()) }
            if (title.isBlank() || title.length > 220) return@forEach

            val knownKind = classify(path)
            val lowerTitle = title.lowercase()
            val isMovie = knownKind?.first
                ?: (path.contains("movie") || lowerTitle.contains("فيلم"))
            val isAnime = if (isMovie) false else knownKind?.second
                ?: (path.contains("anime") || lowerTitle.contains("أنمي") ||
                    lowerTitle.contains("انمي"))
            val poster = wrapper.cardPoster(baseUrl) ?: anchor.cardPoster(baseUrl)
            val isAsianDrama = !isMovie && !isAnime &&
                (path.startsWith("/asian") || path.startsWith("/recent_asian"))
            cards.putIfAbsent(url, Card(title, url, poster, isMovie, isAnime, isAsianDrama))
        }

        return cards.values.toList()
    }

    fun normalizeDigits(value: String): String = buildString {
        value.forEach { char ->
            append(
                when (char) {
                    '٠' -> '0'
                    '١' -> '1'
                    '٢' -> '2'
                    '٣' -> '3'
                    '٤' -> '4'
                    '٥' -> '5'
                    '٦' -> '6'
                    '٧' -> '7'
                    '٨' -> '8'
                    '٩' -> '9'
                    else -> char
                }
            )
        }
    }

    fun episodeNumber(value: String): Int? {
        val normalized = normalizeDigits(value)
        val match = Regex("""(?:الحلقة|حلقة|episode|ep)\s*[-:#]?\s*(\d+)""", RegexOption.IGNORE_CASE)
            .find(normalized)
            ?: Regex("""(\d+)\s*$""").find(normalized)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()
    }

    fun seasonNumber(value: String): Int {
        val normalized = normalizeDigits(value)
        val numeric = Regex("""(?:الموسم|موسم|season)\s*[-:#]?\s*(\d+)""", RegexOption.IGNORE_CASE)
            .find(normalized)?.groupValues?.getOrNull(1)?.toIntOrNull()
        if (numeric != null) return numeric
        val lower = normalized.lowercase()
        val words = listOf(
            "الأول" to 1, "الاول" to 1, "الأولى" to 1, "الاولى" to 1,
            "الثاني" to 2, "الثانية" to 2,
            "الثالث" to 3, "الثالثة" to 3,
            "الرابع" to 4, "الرابعة" to 4,
            "الخامس" to 5, "الخامسة" to 5,
            "السادس" to 6, "السادسة" to 6,
            "السابع" to 7, "السابعة" to 7,
            "الثامن" to 8, "الثامنة" to 8,
            "التاسع" to 9, "التاسعة" to 9,
            "العاشر" to 10, "العاشرة" to 10
        )
        return words.firstOrNull { lower.contains(it.first) }?.second ?: 1
    }


    fun parseSeasons(html: String, baseUrl: String): List<SeasonItem> {
        val document = Jsoup.parse(html, baseUrl)
        val seasons = linkedMapOf<String, SeasonItem>()
        document.select("#seasonList .seasonDiv[onclick]").forEach { element ->
            val onclick = element.attr("onclick")
            val rawUrl = Regex("""(?:window\.)?location\.href\s*=\s*['\"]([^'\"]+)['\"]""")
                .find(onclick)?.groupValues?.getOrNull(1).orEmpty()
            if (rawUrl.isBlank()) return@forEach
            val url = absoluteUrl(baseUrl, rawUrl).substringBefore("#")
            val label = element.selectFirst(".title")?.text().orEmpty()
            val number = seasonNumber(label)
            if (url.startsWith("http")) seasons.putIfAbsent(url, SeasonItem(url, number))
        }
        return seasons.values.sortedBy { it.number }
    }

    fun parseEpisodes(html: String, baseUrl: String): List<EpisodeItem> {
        val document = Jsoup.parse(html, baseUrl)
        val episodes = linkedMapOf<String, EpisodeItem>()
        document.select("#epAll a[href], .epAll a[href]").forEach { anchor ->
            val rawUrl = anchor.attr("href").trim()
            if (rawUrl.isBlank()) return@forEach
            val url = absoluteUrl(baseUrl, rawUrl).substringBefore("#")
            if (!url.contains("/episodes/") &&
                !url.contains("/asian-episodes/") &&
                !url.contains("/anime-episodes/")) return@forEach
            val title = anchor.text().trim().ifBlank { "الحلقة" }
            val number = episodeNumber(title) ?: episodeNumber(url.substringAfterLast("/")) ?: return@forEach
            episodes.putIfAbsent(url, EpisodeItem(title, url, number))
        }
        return episodes.values.sortedBy { it.number }
    }
}
