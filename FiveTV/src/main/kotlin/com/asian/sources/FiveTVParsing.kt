package com.asian.sources

import java.net.URLDecoder
import java.net.URI
import org.jsoup.Jsoup

internal object FiveTVParsing {
    fun pageUrl(mainUrl: String, path: String, page: Int): String {
        val base = if (path.startsWith("http", true)) path else mainUrl.trimEnd('/') + "/" + path.trimStart('/')
        return if (page <= 1) base else base.trimEnd('/') + "/page/$page/"
    }

    fun episodeNumber(text: String): Int? {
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


    fun serverUrls(html: String, baseUrl: String): List<String> {
        val document = Jsoup.parse(html, baseUrl)
        val selectors = listOf(
            ".ftv-download-server__button",
            ".ftv-download-server a[href]",
            ".ftv-download-server [data-url]",
            ".ftv-download-server [data-link]",
            ".ftv-download-server [data-src]",
            ".ftv-media-servers a[href]",
            ".ftv-media-servers iframe[src]",
            "[data-server-url]",
            ".ftv-player-iframe[src]",
            ".ftv-player-iframe[data-src]",
            "iframe[name=player_iframe][src]",
            "iframe[name=player_iframe][data-src]",
            "video[src]",
            "video source[src]"
        ).joinToString(",")
        val urls = LinkedHashSet<String>()
        document.select(selectors).forEach elementLoop@ { element ->
            if (element.attr("data-server-vip") == "1" ||
                element.parents().any { it.attr("data-server-vip") == "1" }) return@elementLoop
            listOf("data-server-url", "data-url", "data-link", "data-src", "href", "src")
                .forEach attributeLoop@ { attribute ->
                    val raw = element.attr(attribute).trim()
                    if (raw.isBlank() || raw.startsWith("javascript:", true) ||
                        raw.startsWith("data:", true) || raw.startsWith("mailto:", true)) return@attributeLoop
                    val absolute = runCatching { URI(baseUrl).resolve(raw).toString() }.getOrDefault(raw)
                    if (absolute.startsWith("http://", true) || absolute.startsWith("https://", true)) {
                        val lower = absolute.lowercase()
                        if (listOf("google.com/recaptcha", "googlesyndication.com", "googletagmanager.com")
                                .none { lower.contains(it) }) urls.add(absolute)
                    }
                }
        }
        return urls.toList()
    }

    fun seriesTitleFromEpisodeUrl(url: String): String {
        val slug = url.substringAfter("/episode/", "").substringBeforeLast('/')
            .replace(Regex("-\\d+x\\d+$"), "")
        return runCatching { URLDecoder.decode(slug, "UTF-8").replace('-', ' ') }
            .getOrDefault(slug).trim()
    }
}
