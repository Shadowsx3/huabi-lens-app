package com.huabi.lens.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

/**
 * Pure-JVM parser tests with short synthetic fixtures written in this file.
 * No real article text, no network, no Android runtime required.
 */
class NewsParsingTest {

    private val source = NewsSources.NHK_EASY
    private val now = 1_800_000_000_000L

    // ------------------------------------------------------------ NHK Easy JSON

    @Test
    fun nhkEasyJsonParsesDateGroupsNewestFirst() {
        val json = """
            [
              {"newsDate":"2026-12-24","news":[
                {"news_id":"k10000000000001","title":"古いニュース",
                 "news_web_image_uri":"news/html/20261224/K10000000000001/k10000000000001.jpg"},
                {"news_id":"k10000000000002","title":"同じ日のニュース","news_prearranged_time":"2026-12-24 18:30:00"}
              ]},
              {"newsDate":"2026-12-26","news":[
                {"news_id":"k10000000000003","title":"新しいニュース","title_with_ruby":"新しいニュース",
                 "news_prearranged_time":"2026-12-26 09:15:00",
                 "news_easy_image_uri":"k10000000000003/k10000000000003_01.jpg",
                 "summary":"<p>短い要約です。</p>"}
              ]}
            ]
        """.trimIndent()

        val articles = NhkEasyParser.parseList(json, source, now)

        assertEquals(3, articles.size)
        assertEquals("k10000000000003", articles[0].id)
        assertEquals("新しいニュース", articles[0].title)
        assertEquals("https://news.web.nhk/news/easy/k10000000000003/k10000000000003.html", articles[0].url)
        assertEquals("https://news.web.nhk/news/easy/k10000000000003/k10000000000003_01.jpg", articles[0].thumbnailUrl)
        assertEquals("短い要約です。", articles[0].summary)
        assertEquals(source.id, articles[0].sourceId)
        assertEquals(source.name, articles[0].sourceName)
        assertEquals("ja", articles[0].language)
        assertEquals("N4", articles[0].level)
        assertEquals(now, articles[0].fetchedAt)

        // Same-day article uses its own time; the one without a time falls back
        // to the group date. Order is newest first.
        assertEquals("k10000000000002", articles[1].id)
        assertEquals("k10000000000001", articles[2].id)
        assertEquals(
            NewsDates.parseFlexible("2026-12-24 18:30:00"),
            articles[1].publishedAt,
        )
        assertEquals(
            NewsDates.parseFlexible("2026-12-24"),
            articles[2].publishedAt,
        )
        assertEquals(
            "https://news.web.nhk/news/html/20261224/K10000000000001/k10000000000001.jpg",
            articles[2].thumbnailUrl,
        )
        assertTrue(articles[0].publishedAt!! > articles[1].publishedAt!!)
    }

    @Test
    fun nhkEasyJsonToleratesFlatAndWrappedShapesAndAlternateKeys() {
        val flat = """
            [
              {"newsId":"k20000000000001","news_title":"フラットな形","news_easy_image_uri":"https://example.test/a.jpg","date":"2026-12-25"},
              {"id":"k20000000000002","headline":"別のキー","published_at":"2026-12-23T01:00:00Z"}
            ]
        """.trimIndent()
        val flatArticles = NhkEasyParser.parseList(flat, source, now)
        assertEquals(2, flatArticles.size)
        assertEquals("k20000000000001", flatArticles[0].id)
        assertEquals("フラットな形", flatArticles[0].title)
        assertEquals("https://example.test/a.jpg", flatArticles[0].thumbnailUrl)
        assertEquals("https://news.web.nhk/news/easy/k20000000000002/k20000000000002.html", flatArticles[1].url)

        val wrapped = """
            {"status":"ok","data":{"articles":[
              {"news_id":"k30000000000001","title":"ラップされた形","news_publication_time":"2026-12-22 08:00:00"}
            ]}}
        """.trimIndent()
        val wrappedArticles = NhkEasyParser.parseList(wrapped, source, now)
        assertEquals(1, wrappedArticles.size)
        assertEquals("ラップされた形", wrappedArticles[0].title)
        assertEquals(NewsDates.parseFlexible("2026-12-22 08:00:00"), wrappedArticles[0].publishedAt)

        // Adversarial ids never reach the URL path.
        val unsafe = """[{"news_id":"../../evil","title":"安全でないID","url":"https://example.test/safe"}]"""
        val unsafeArticles = NhkEasyParser.parseList(unsafe, source, now)
        assertEquals(1, unsafeArticles.size)
        assertFalse(unsafeArticles[0].url.contains("evil"))
        assertEquals("https://example.test/safe", unsafeArticles[0].url)
    }

    @Test(expected = NewsJsonException::class)
    fun malformedJsonThrows() {
        NhkEasyParser.parseList("{not json", source, now)
    }

    @Test
    fun emptyOrNonArticleJsonReturnsEmptyList() {
        assertEquals(0, NhkEasyParser.parseList("[]", source, now).size)
        assertEquals(0, NhkEasyParser.parseList("""{"meta":{"count":0}}""", source, now).size)
    }

    @Test
    fun nhkEasyNewSiteListShapeUsesDateKeysNewIdsAndAbsoluteImages() {
        // Shape of the live list served by news.web.nhk/news/easy/news-list.json:
        // one list holding maps keyed by ISO date, articles carrying the new
        // numeric ids and absolute https://news.web.nhk image URLs.
        val json = """
            [{"2026-12-25":[
              {"top_priority_number":1,"news_prearranged_time":"2026-12-25 20:05:00",
               "news_id":"20261225de97456",
               "title":"新しいサイトのニュース",
               "title_with_ruby":"<ruby>新<rt>あたら</rt></ruby>しいサイトのニュース",
               "news_web_image_uri":"https://news.web.nhk/news/nd/kiji/20261225de97329/20261225de97329_1_l.jpg",
               "news_web_url":"https://news.web.nhk/newsweb/na/nd-20261225de97329"}
            ]},
            {"2026-12-24":[
              {"news_id":"ne2026122217311","title":"前の日のニュース"}
            ]}]
        """.trimIndent()
        val articles = NhkEasyParser.parseList(json, source, now)

        assertEquals(2, articles.size)
        val newest = articles[0]
        assertEquals("20261225de97456", newest.id)
        assertEquals("新しいサイトのニュース", newest.title)
        assertEquals("https://news.web.nhk/news/easy/20261225de97456/20261225de97456.html", newest.url)
        assertEquals(
            "https://news.web.nhk/news/nd/kiji/20261225de97329/20261225de97329_1_l.jpg",
            newest.thumbnailUrl,
        )
        assertEquals(NewsDates.parseFlexible("2026-12-25 20:05:00"), newest.publishedAt)
        assertEquals(source.id, newest.sourceId)
        assertEquals("N4", newest.level)

        // An article without its own time falls back to the date-key group.
        val older = articles[1]
        assertEquals("ne2026122217311", older.id)
        assertEquals("https://news.web.nhk/news/easy/ne2026122217311/ne2026122217311.html", older.url)
        assertEquals(NewsDates.parseFlexible("2026-12-24"), older.publishedAt)
        assertNull(older.thumbnailUrl)
    }

    // -------------------------------------------------------------- NHK Easy HTML

    private val articleHtml = """
        <!doctype html>
        <html lang="ja"><head>
          <meta charset="utf-8">
          <title>テストの見出し | NHK NEWS WEB EASY</title>
          <meta property="og:title" content="テストの見出し | NHK NEWS WEB EASY">
          <meta property="article:published_time" content="2026-12-26T10:30:00+09:00">
          <meta property="og:image" content="/news/easy/common/ogp.png">
          <script>var tracking = "<p>広告スクリプト</p>";</script>
          <style>.ad { display: none; }</style>
        </head><body>
          <header><nav><p><a href="/news/easy/">ニュース一覧</a></p></nav></header>
          <h1 class="news-title">テストの見出し</h1>
          <p class="news-date">2026年12月26日 10時30分</p>
          <div class="news-main-body">
            <p>今日は<ruby>新<rt>あたら</rt></ruby>しい<ruby>電車<rt>でんしゃ</rt></ruby>が<ruby>走<rt>はし</rt></ruby>りました。</p>
            <p>会社は「多くの人が利用するでしょう」と話しています。<br>来月から運行が始まります。</p>
            <script>advertise();</script>
            <div class="ad-banner"><p>広告です</p></div>
            <img src="images/train.jpg" alt="電車の写真">
            <img src="data:image/png;base64,AAAA" alt="ignore">
          </div>
          <footer><p>Copyright NHK (Japan Broadcasting Corporation). All rights reserved.</p></footer>
        </body></html>
    """.trimIndent()

    @Test
    fun nhkEasyArticleHtmlExtractsCleanParagraphsAndImages() {
        val base = NewsArticle(
            id = "k40000000000001",
            title = "一覧の見出し",
            sourceId = source.id,
            sourceName = source.name,
            url = NewsSources.easyArticleUrl("k40000000000001"),
            publishedAt = 123L,
            level = "N4",
            language = "ja",
        )
        val parsed = NhkEasyParser.parseArticleHtml(articleHtml, base, fetchedAt = now)

        assertEquals("テストの見出し", parsed.title)
        assertEquals(now, parsed.fetchedAt)
        assertEquals(now, parsed.cachedAt)
        assertEquals("k40000000000001", parsed.id)
        assertEquals(NewsDates.parseFlexible("2026-12-26T10:30:00+09:00"), parsed.publishedAt)

        assertEquals("今日は新しい電車が走りました。", parsed.paragraphs[0])
        // Ruby readings are stripped: the reader adds its own via the engine.
        assertFalse(parsed.paragraphs[0].contains("あたら"))
        assertFalse(parsed.paragraphs[0].contains("でんしゃ"))
        // <br> becomes a line break, so the second paragraph splits in two.
        assertEquals("会社は「多くの人が利用するでしょう」と話しています。", parsed.paragraphs[1])
        assertEquals(3, parsed.paragraphs.size)
        assertEquals("来月から運行が始まります。", parsed.paragraphs[2])

        val joined = parsed.paragraphs.joinToString("\n")
        assertFalse(joined.contains("広告"))
        assertFalse(joined.contains("tracking"))
        assertFalse(joined.contains("Copyright"))
        assertFalse(joined.contains("ニュース一覧"))
        assertFalse(parsed.bodyHtml.contains("<script"))
        assertFalse(parsed.bodyHtml.contains("<rt"))

        assertEquals(
            "https://news.web.nhk/news/easy/k40000000000001/images/train.jpg",
            parsed.imageUrls.first(),
        )
        assertTrue(parsed.imageUrls.contains("https://news.web.nhk/news/easy/common/ogp.png"))
        assertFalse(parsed.imageUrls.any { it.startsWith("data:") })
        assertEquals(parsed.imageUrls.first(), parsed.thumbnailUrl)
        assertTrue(parsed.summary.isNotBlank())
    }

    @Test
    fun nhkEasyArticleHtmlFallsBackToParagraphsAndKeepsBaseFields() {
        val html = """
            <html><head><title>予備の見出し - NHK NEWS WEB EASY</title></head><body>
            <nav><p>このページの先頭へ</p></nav>
            <p>最初の段落です。</p>
            <p>二つ目の段落です。<a href="/news/easy/k5/k5.html">関連記事</a></p>
            <p>Copyright NHK</p>
            </body></html>
        """.trimIndent()
        val base = NewsArticle(
            id = "k50000000000001",
            title = "元の見出し",
            sourceId = source.id,
            sourceName = source.name,
            url = NewsSources.easyArticleUrl("k50000000000001"),
            publishedAt = 777L,
            paragraphs = listOf("元の本文"),
            thumbnailUrl = "https://example.test/old.jpg",
            level = "N4",
        )
        val parsed = NhkEasyParser.parseArticleHtml(html, base, now)
        assertEquals("予備の見出し", parsed.title)
        assertEquals(777L, parsed.publishedAt)
        assertEquals(listOf("最初の段落です。", "二つ目の段落です。関連記事"), parsed.paragraphs)
        assertEquals("https://example.test/old.jpg", parsed.thumbnailUrl)
        // A page with no readable paragraphs keeps the base article's body.
        val empty = NhkEasyParser.parseArticleHtml("<html><body><script>x</script></body></html>", base.copy(paragraphs = listOf("元の本文")), now)
        assertEquals(listOf("元の本文"), empty.paragraphs)
    }

    // Legacy article template still served by news.web.nhk/news/easy/<id>/<id>.html
    // (synthetic fixture, no real NHK text): article-title, p.article-date with a
    // Japanese date, and div.article-body paragraphs built from coloured spans +
    // ruby readings.
    private val legacyEasyArticleHtml = """
        <!DOCTYPE html>
        <html class="no-js"><head>
          <meta charset="utf-8" />
          <meta name="description" content="26日から雪に気をつけてください。" />
          <title>テストの雪ニュース | NHKやさしいことばニュース</title>
          <meta property="og:title" content="テストの雪ニュース | NHKやさしいことばニュース" />
          <meta property="og:image" content="https://news.web.nhk/news/nd/kiji/20261225de97329/20261225de97329_1_l.jpg" />
        </head><body>
          <header class="easy-header"><nav><a href="../">NHKやさしいことばニュース</a></nav></header>
          <main class="l-main easy-news">
            <article class="easy-article">
              <figure id="js-article-figure"></figure>
              <h1 class="article-title"><ruby>雪<rt>ゆき</rt></ruby>のニュース</h1>
              <p class="article-date" id="js-article-date">2026年12月25日 20時05分</p>
              <div class="article-body" id="js-article-body">
                <p><span class="colorB">26</span><span class="color4"><ruby>日<rt>にち</rt></ruby></span><span class="colorB">から</span><span class="color4"><ruby>雪<rt>ゆき</rt></ruby></span><span class="colorB">に</span><span class="color0"><ruby>気<rt>き</rt></ruby></span><span class="color0">をつけ</span><span class="color3">てください</span><span class="colorB">。</span></p>
                <p><span class="colorC"><ruby>気象庁<rt>きしょうちょう</rt></ruby></span><span class="colorB">によると</span><span class="colorB">、</span><span class="colorB">27</span><span class="color4"><ruby>日<rt>にち</rt></ruby></span><span class="colorB">も</span><span class="color4"><ruby>寒<rt>さむ</rt></ruby>い</span><span class="colorB">です</span><span class="colorB">。</span></p>
                <p><span class="color4"><ruby>天気<rt>てんき</rt></ruby></span><span class="colorB">に</span><span class="color0"><ruby>気<rt>き</rt></ruby></span><span class="color0">をつけ</span><span class="color3">て</span><span class="color3">ください</span><span class="colorB">。</span></p>
              </div>
            </article>
          </main>
        </body></html>
    """.trimIndent()

    @Test
    fun nhkEasyLegacyArticlePageExtractsTitleDateParagraphsAndImage() {
        val base = NewsArticle(
            id = "20261225de97456",
            title = "一覧の見出し",
            sourceId = source.id,
            sourceName = source.name,
            url = NewsSources.easyArticleUrl("20261225de97456"),
            publishedAt = 1L,
            level = "N4",
            language = "ja",
        )
        val parsed = NhkEasyParser.parseArticleHtml(legacyEasyArticleHtml, base, fetchedAt = now)

        assertEquals("テストの雪ニュース", parsed.title)
        assertEquals(NewsDates.parseFlexible("2026年12月25日 20時05分"), parsed.publishedAt)
        assertEquals(
            listOf(
                "26日から雪に気をつけてください。",
                "気象庁によると、27日も寒いです。",
                "天気に気をつけてください。",
            ),
            parsed.paragraphs,
        )
        assertFalse(parsed.paragraphs.joinToString("\n").contains("ゆき"))
        assertFalse(parsed.bodyHtml.contains("<rt"))
        assertTrue(
            parsed.imageUrls.contains("https://news.web.nhk/news/nd/kiji/20261225de97329/20261225de97329_1_l.jpg"),
        )
        assertEquals("https://news.web.nhk/news/easy/20261225de97456/20261225de97456.html", parsed.url)
        assertEquals(now, parsed.fetchedAt)
    }

    // ------------------------------------------------------------ charset / html

    @Test
    fun charsetUsesHeaderMetaShiftJisAndHeuristicFallback() {
        val sample = "今日は良い天気です。電車が来ました。"
        val sjis = sample.toByteArray(Charset.forName("Shift_JIS"))
        assertEquals(sample, NewsCharset.decode(sjis, "text/html; charset=Shift_JIS"))
        assertEquals(sample, NewsCharset.decode(sjis, "text/html; charset=shift_jis"))
        // No charset in the header, <meta charset="Shift_JIS"> in the page.
        val withMeta = "<html><head><meta charset=\"Shift_JIS\"></head><body><p>$sample</p></body></html>".toByteArray(Charset.forName("Shift_JIS"))
        assertTrue(NewsCharset.decode(withMeta, "text/html").contains(sample))
        // No declaration at all: strict UTF-8 fails, Shift_JIS succeeds.
        assertEquals(sample, NewsCharset.decode(sjis, null))
        // Mislabeled as UTF-8: strict UTF-8 fails, Shift_JIS is tried next.
        assertEquals(sample, NewsCharset.decode(sjis, "text/html; charset=utf-8"))
        // Correct UTF-8 with BOM.
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + sample.toByteArray(Charsets.UTF_8)
        assertEquals(sample, NewsCharset.decode(bom, null))
        // Entity decoding never emits an em dash.
        val decoded = NewsHtml.decodeEntities("A &amp; B &mdash; C &#x3042; &nbsp; &lt;x&gt; &unknown;")
        assertTrue(decoded.contains("A & B - C"))
        assertTrue(decoded.contains("あ"))
        assertFalse(decoded.contains('\u2014'))
        assertTrue(decoded.contains("&unknown;"))
    }

    @Test
    fun urlResolutionHandlesRelativeRootAndUnsafeSchemes() {
        val base = "https://www3.nhk.or.jp/news/easy/k1/k1.html"
        assertEquals("https://www3.nhk.or.jp/news/easy/k1/pic.jpg", NewsHtml.resolveUrl(base, "pic.jpg"))
        assertEquals("https://www3.nhk.or.jp/news/top.jpg", NewsHtml.resolveUrl(base, "/news/top.jpg"))
        assertEquals("https://cdn.example.test/a.jpg", NewsHtml.resolveUrl(base, "//cdn.example.test/a.jpg"))
        assertEquals("https://example.test/b", NewsHtml.resolveUrl(base, "https://example.test/b"))
        assertNull(NewsHtml.resolveUrl(base, "javascript:alert(1)"))
        assertNull(NewsHtml.resolveUrl(base, "data:image/png;base64,xx"))
        assertNull(NewsHtml.resolveUrl(base, "mailto:a@b.c"))
        assertNull(NewsHtml.resolveUrl(base, "  "))
        assertTrue(NewsHtml.isHttpUrl("https://example.test"))
        assertFalse(NewsHtml.isHttpUrl("ftp://example.test"))
    }

    // -------------------------------------------------------------- RSS / Atom

    @Test
    fun rssFeedParsesItemsDescriptionsImagesAndDates() {
        val rss = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0" xmlns:media="http://search.yahoo.com/mrss/" xmlns:dc="http://purl.org/dc/elements/1.1/">
              <channel>
                <title>サンプルニュース</title>
                <link>https://news.example.test/</link>
                <item>
                  <title>一つ目の記事 &amp; 速報</title>
                  <link>/articles/1</link>
                  <guid isPermaLink="false">article-1</guid>
                  <pubDate>Sat, 26 Dec 2026 09:00:00 +0900</pubDate>
                  <description><![CDATA[<p>最初の段落です。</p><p>次の段落です。</p>]]></description>
                  <media:thumbnail url="https://cdn.example.test/one.jpg" />
                </item>
                <item>
                  <title><![CDATA[二つ目の記事]]></title>
                  <link>https://news.example.test/articles/2</link>
                  <dc:date>2026-12-25T10:00:00+09:00</dc:date>
                  <description>要約だけの記事です。 &lt;img src="/img/two.jpg"&gt;</description>
                  <enclosure url="/audio/ignored.mp3" type="audio/mpeg" />
                </item>
                <item>
                  <title>リンクのない記事</title>
                  <description>無視されます。</description>
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val feed = FeedParser.parse(rss, NewsSources.NHK_NEWS, now)

        assertEquals(FeedParser.FeedFormat.RSS, feed.format)
        assertEquals("サンプルニュース", feed.title)
        assertEquals(2, feed.articles.size)

        val first = feed.articles[0]
        assertEquals("一つ目の記事 & 速報", first.title)
        assertEquals("https://news.example.test/articles/1", first.url)
        assertEquals(NewsDates.parseFlexible("Sat, 26 Dec 2026 09:00:00 +0900"), first.publishedAt)
        assertEquals(listOf("最初の段落です。", "次の段落です。"), first.paragraphs)
        assertEquals("最初の段落です。", first.summary)
        assertEquals("https://cdn.example.test/one.jpg", first.thumbnailUrl)
        assertEquals(NewsSources.NHK_NEWS.id, first.sourceId)
        assertEquals("N3", first.level)
        // The id is stable across parses and keyed by the guid.
        assertEquals(first.id, FeedParser.parse(rss, NewsSources.NHK_NEWS, now + 5000).articles[0].id)

        val second = feed.articles[1]
        assertEquals("二つ目の記事", second.title)
        assertEquals("https://news.example.test/articles/2", second.url)
        assertEquals(NewsDates.parseFlexible("2026-12-25T10:00:00+09:00"), second.publishedAt)
        assertTrue(second.paragraphs.first().contains("要約だけの記事です。"))
        assertEquals("https://news.example.test/img/two.jpg", second.thumbnailUrl)
        assertTrue(first.id != second.id)
    }

    @Test
    fun atomFeedParsesEntriesAlternateLinksAndThumbnails() {
        val atom = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom" xmlns:media="http://search.yahoo.com/mrss/">
              <title>Atom サンプル</title>
              <link rel="self" href="https://feeds.example.test/atom.xml" />
              <entry>
                <title>新しい Atom 記事</title>
                <link rel="self" href="https://feeds.example.test/entry/1" />
                <link rel="alternate" href="https://example.test/entry/1" />
                <id>tag:example.test,2026:1</id>
                <published>2026-12-26T08:00:00Z</published>
                <updated>2026-12-26T09:00:00Z</updated>
                <summary type="html">&lt;p&gt;Atom の要約です。&lt;/p&gt;</summary>
                <media:thumbnail url="https://cdn.example.test/atom.jpg" />
              </entry>
              <entry>
                <title>古い Atom 記事</title>
                <link href="https://example.test/entry/2" />
                <id>tag:example.test,2026:2</id>
                <updated>2026-12-20T08:00:00Z</updated>
                <content type="html"><![CDATA[<p>本文その一。</p><p>本文その二。</p>]]></content>
              </entry>
            </feed>
        """.trimIndent()
        val custom = NewsSources.customSource("custom_atom", "My Atom", "https://feeds.example.test/atom.xml", level = "N2")
        val feed = FeedParser.parse(atom, custom, now)

        assertEquals(FeedParser.FeedFormat.ATOM, feed.format)
        assertEquals("Atom サンプル", feed.title)
        assertEquals(2, feed.articles.size)
        val first = feed.articles[0]
        assertEquals("新しい Atom 記事", first.title)
        assertEquals("https://example.test/entry/1", first.url)
        assertTrue(first.publishedAt!! > feed.articles[1].publishedAt!!)
        assertEquals(listOf("Atom の要約です。"), first.paragraphs)
        assertEquals("https://cdn.example.test/atom.jpg", first.thumbnailUrl)
        assertEquals("custom_atom", first.sourceId)
        assertEquals("N2", first.level)
        assertEquals("My Atom", first.sourceName)

        val second = feed.articles[1]
        assertEquals("https://example.test/entry/2", second.url)
        assertEquals(listOf("本文その一。", "本文その二。"), second.paragraphs)
        assertNull(second.thumbnailUrl)
    }

    @Test
    fun feedParsingRejectsHtmlErrorPagesAndEmptyFeeds() {
        val html = "<html><body><h1>Service unavailable</h1><p>Try later</p></body></html>"
        val parsed = FeedParser.parse(html, NewsSources.NHK_NEWS, now)
        assertEquals(0, parsed.articles.size)
        assertEquals(0, FeedParser.parse("<rss><channel><title>Empty</title></channel></rss>", NewsSources.NHK_NEWS, now).articles.size)
    }

    // ------------------------------------------------------------ JSON and dates

    @Test
    fun jsonCodecRoundTripsArticlesWithUnicodeAndNulls() {
        val article = NewsArticle(
            id = "k60000000000001",
            title = "円「高」\nテスト \\ \"引用\"",
            sourceId = "nhk_easy",
            sourceName = "NHK News Web Easy",
            url = NewsSources.easyArticleUrl("k60000000000001"),
            publishedAt = 1_800_000_000_000L,
            summary = "要約",
            bodyHtml = "<p>本文</p>",
            paragraphs = listOf("一行目。", "二行目。"),
            imageUrls = listOf("https://example.test/a.jpg"),
            thumbnailUrl = "https://example.test/a.jpg",
            level = "N4",
            levelIsEstimate = true,
            language = "ja",
            saved = true,
            read = true,
            fetchedAt = 123L,
            cachedAt = 456L,
            savedAt = 789L,
            readAt = 790L,
        )
        val encoded = NewsJson.stringify(NewsCodec.articleToMap(article))
        val decoded = NewsCodec.articleFromMap(NewsJson.parse(encoded).jsonMap())
        assertEquals(article, decoded)

        val parsed = NewsJson.parse("""{"a":[1,2.5,true,false,null,"x\u3042"],"b":{"c":-3}}""").jsonMap()!!
        assertEquals(listOf(1L, 2.5, true, false, null, "xあ"), parsed["a"])
        assertEquals(-3L, parsed["b"].jsonMap()!!["c"])
        assertNotNull(NewsCodec.sourceFromMap(NewsCodec.sourceToMap(NewsSources.NHK_EASY)))
        assertEquals(NewsSources.NHK_EASY, NewsCodec.sourceFromMap(NewsCodec.sourceToMap(NewsSources.NHK_EASY)))
        assertNull(NewsCodec.articleFromMap(null))
    }

    @Test
    fun datesParseFeedAndJapaneseFormats() {
        val jst = NewsDates.JST
        val expected = java.time.LocalDateTime.of(2026, 12, 26, 9, 30).atZone(jst).toInstant().toEpochMilli()
        assertEquals(expected, NewsDates.parseFlexible("2026-12-26 09:30:00"))
        assertEquals(expected, NewsDates.parseFlexible("2026/12/26 09:30"))
        assertEquals(expected, NewsDates.parseFlexible("2026年12月26日 9時30分"))
        assertEquals(
            java.time.LocalDate.of(2026, 12, 26).atStartOfDay(jst).toInstant().toEpochMilli(),
            NewsDates.parseFlexible("2026年12月26日"),
        )
        assertEquals(1_800_000_000_000L, NewsDates.parseFlexible("1800000000000"))
        assertEquals(1_800_000_000_000L, NewsDates.parseFlexible("1800000000"))
        assertEquals(
            java.time.Instant.parse("2026-12-26T00:30:00Z").toEpochMilli(),
            NewsDates.parseFlexible("Sat, 26 Dec 2026 09:30:00 +0900"),
        )
        assertNull(NewsDates.parseFlexible(null))
        assertNull(NewsDates.parseFlexible("not a date"))
    }
}
