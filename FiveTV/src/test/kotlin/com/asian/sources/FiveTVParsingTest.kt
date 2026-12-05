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
}
