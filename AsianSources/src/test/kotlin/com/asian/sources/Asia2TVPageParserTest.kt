package com.asian.sources

import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Test

class Asia2TVPageParserTest {
    @Test
    fun parsesOnlyActualSeriesAndMovieCards() {
        val doc = Jsoup.parse("""
            <nav><a href="/login">دخول</a></nav>
            <main>
              <a href="/serie/2512"><img src="https://cdn.example/poster.jpg"><strong>من التاسعة إلى السادسة</strong></a>
              <a href="/movie/2519"><img src="https://cdn.example/movie.jpg"><strong>البطة القبيحة السيدة مينغ</strong></a>
              <a href="/episode/24229">الحلقة 1</a>
              <a href="/plans">الباقات</a>
            </main>
        """.trimIndent(), "https://www.asia2tv.com")
        val items = Asia2TVPageParser.parseCatalog(doc)
        assertEquals(2, items.size)
        assertEquals("من التاسعة إلى السادسة", items[0].title)
        assertEquals("serie", items[0].kind)
        assertEquals("movie", items[1].kind)
    }

    @Test
    fun parsesEpisodeIdsAndNumbersWithoutTreatingOtherLinksAsEpisodes() {
        val doc = Jsoup.parse("""
            <main id="episodes">
              <a href="/episode/24288">04 الحلقة 4 أضيفت 3 ديسمبر</a>
              <a href="/episode/24283">03 الحلقة 3 أضيفت 2 ديسمبر</a>
              <a href="/serie/2512">العمل</a>
              <a href="/login?episode=24229">تسجيل الدخول</a>
            </main>
        """.trimIndent(), "https://www.asia2tv.com")
        val episodes = Asia2TVPageParser.parseEpisodes(doc)
        assertEquals(2, episodes.size)
        assertEquals(3, episodes.first().number)
        assertEquals("https://www.asia2tv.com/episode/24283", episodes.first().url)
    }

    @Test
    fun identifiesLoginGateAndDoesNotInventPublicPlayer() {
        val doc = Jsoup.parse("""
            <main>
              <h1>الحلقة 1</h1>
              <a href="/login?episode=24229">مشاهدة الحلقة - سجّل الدخول</a>
            </main>
        """.trimIndent(), "https://www.asia2tv.com")
        assertTrue(Asia2TVPageParser.requiresLogin(doc))
        assertTrue(Asia2TVPageParser.publicPlayerTargets(doc).isEmpty())
    }

    @Test
    fun acceptsOnlyExplicitPublicPlayerEmbeds() {
        val doc = Jsoup.parse("""
            <main>
              <iframe src="https://player.example/embed/123"></iframe>
              <video><source src="https://cdn.example/video.m3u8"></video>
              <a href="https://fake.example/not-a-player">unrelated</a>
            </main>
        """.trimIndent())
        assertEquals(
            listOf("https://player.example/embed/123", "https://cdn.example/video.m3u8"),
            Asia2TVPageParser.publicPlayerTargets(doc)
        )
    }
}
