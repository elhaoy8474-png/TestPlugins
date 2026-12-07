package com.asian.sources

import org.junit.Assert.assertEquals
import org.junit.Test

class FiveTVParsingTest {
    @Test fun parsesArabicEpisodeDigits() {
        assertEquals(12, FiveTVParsing.episodeNumber("الحلقة ١٢"))
    }

    @Test fun parsesEnglishEpisodeLabel() {
        assertEquals(7, FiveTVParsing.episodeNumber("Episode 007"))
    }

    @Test fun buildsWordPressPaginationPath() {
        assertEquals("https://5tv.rest/latest-episodes/page/3/", FiveTVParsing.pageUrl("https://5tv.rest", "/latest-episodes/", 3))
    }

    @Test fun extractsSeriesTitleFromEpisodeSlug() {
        assertEquals("the hidden shadows", FiveTVParsing.seriesTitleFromEpisodeUrl("https://5tv.rest/episode/the-hidden-shadows-1x13/"))
    }
    @Test fun discoversDownloadButtonsAndPlayerFrames() {
        val html = """
            <div class="ftv-download-server">
                <a class="ftv-download-server__button" href="https://dsvplay.com/d/public-file">تحميل</a>
                <a class="ftv-download-server__button" data-url="/download/mirror-two">سيرفر 2</a>
                <a class="ftv-download-server__button" data-server-vip="1" href="https://vip.example/file">VIP</a>
            </div>
            <iframe class="ftv-player-iframe" src="https://71stream.one/embed/public-video"></iframe>
        """.trimIndent()

        val urls = FiveTVParsing.serverUrls(html, "https://5tv.rest/episode/sample/")

        assertEquals(
            listOf(
                "https://dsvplay.com/d/public-file",
                "https://5tv.rest/download/mirror-two",
                "https://71stream.one/embed/public-video"
            ),
            urls
        )
    }

}
