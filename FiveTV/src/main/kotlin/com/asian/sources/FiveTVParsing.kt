package com.asian.sources

import java.net.URLDecoder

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

    fun seriesTitleFromEpisodeUrl(url: String): String {
        val slug = url.substringAfter("/episode/", "").substringBeforeLast('/')
            .replace(Regex("-\\d+x\\d+$"), "")
        return runCatching { URLDecoder.decode(slug, "UTF-8").replace('-', ' ') }
            .getOrDefault(slug).trim()
    }
}
