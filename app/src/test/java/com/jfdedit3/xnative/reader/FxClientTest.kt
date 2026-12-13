package com.jfdedit3.xnative.reader

import org.junit.Assert.*
import org.junit.Test
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer

class FxClientTest {
    private val tweet = """{"id":"20","url":"https://x.com/jack/status/20","text":"hello","author":{"name":"Jack","screen_name":"jack"},"created_timestamp":1142974214,"likes":8,"retweets":2,"media":{"all":[{"url":"https://example.org/a.jpg","type":"photo"}]}}"""
    private val rss = """<?xml version="1.0"?><rss version="2.0" xmlns:media="http://search.yahoo.com/mrss/"><channel><title>Channel</title><item><title>Hello</title><link>https://x.com/jack/status/20</link><pubDate>Tue, 21 Mar 2006 20:50:14 GMT</pubDate><description><![CDATA[<p>Hello &amp; world</p>]]></description><enclosure url="https://example.org/video.mp4" type="video/mp4"/><media:thumbnail url="https://example.org/thumb.jpg"/></item></channel></rss>"""

    @Test fun acceptsOnlyTwitterStatusLinks() {
        assertEquals("20", Links.postId("Regarde https://x.com/jack/status/20?s=2"))
        assertEquals("20", Links.postId("https://fxtwitter.com/jack/status/20/photo/1"))
        assertEquals("20", Links.postId("https://twitter.com/i/web/status/20"))
        assertEquals("20", Links.postId("https://vxtwitter.com/jack/status/20"))
        assertEquals("20", Links.postId("https://fixvx.com/jack/status/20"))
        listOf("https://evil.org/jack/status/20", "https://x.com.evil.org/jack/status/20", "https://x.com/jack", "https://x.com/jack/status/nope").forEach {
            assertTrue(runCatching { Links.postId(it) }.isFailure)
        }
        assertEquals("nasa", Links.handle(" @NASA "))
        assertTrue(runCatching { Links.handle("../bad") }.isFailure)
    }
    @Test fun parsesV1AndV2GroupedTimelines() {
        val post = PostParser.api("""{"code":200,"tweet":$tweet}""").single()
        assertEquals(8L, post.likes)
        assertEquals(2L, post.reposts)
        assertEquals(false, post.media.single().video)
        val grouped = PostParser.api("""{"code":200,"results":[{"type":"thread","statuses":[$tweet]},$tweet,{"type":"tombstone","id":"30"}]}""")
        assertEquals(listOf("20"), grouped.map { it.id })
        assertTrue(runCatching { PostParser.api("""{"code":404,"message":"Not found"}""") }.isFailure)
    }
    @Test fun parsesRssDatesEntitiesAndVideo() {
        val post = PostParser.rss(rss, "jack").single()
        assertEquals("Hello & world", post.text)
        assertEquals(1142974214L, post.timestamp)
        assertEquals("https://example.org/thumb.jpg", post.media.single().thumbnail)
        assertTrue(post.media.single().video)
        assertNull(post.likes)
        assertEquals("RSS", post.source)
        assertTrue(runCatching { PostParser.rss("<!DOCTYPE rss><rss/>", "jack") }.isFailure)
        assertTrue(runCatching { PostParser.rss("<html/>", "jack") }.isFailure)
    }
    @Test fun keepsAllFourPhotosFromRealFxTwitterRssWithoutEnclosureDuplicates() {
        val body = javaClass.getResource("/fxtwitter-four-photos.xml")!!.readText()
        val media = PostParser.rss(body, "nasa").single().media
        assertEquals(4, media.size)
        assertEquals(listOf("HUiP9IrX0AARv5Q.jpg", "HUiP9WsWMAAUlkf.jpg", "HUiP9sNWAAAQVxh.jpg", "HUiQA_cXIAEVbgo.jpg"), media.map { java.net.URI(it.url).path.substringAfterLast('/') })
        assertTrue(media.none { it.video })
    }
    @Test fun keepsMixedRssAttachmentsHtmlVideosAndMediaContentInOrder() {
        val body = """<rss xmlns:media="http://search.yahoo.com/mrss/"><channel><item>
            <link>https://x.com/jack/status/20</link>
            <enclosure url="https://example.org/a.jpg" type="image/jpeg"/>
            <enclosure url="https://example.org/b.mp4" type="video/mp4"/>
            <media:thumbnail url="https://example.org/b.jpg"/>
            <media:content url="https://example.org/c.webm" type="video/webm"/>
            <description><![CDATA[<p>Mixed</p><a href="https://example.org/a.jpg"><img src="https://example.org/a.jpg"/></a>
            <a href="https://example.org/b.mp4">Media</a><video poster="https://example.org/d.jpg"><source src="https://example.org/d.mp4?x=1&amp;y=2"/></video>
            <img src="https://example.org/e.gif"/><a href="https://example.org/article">Article</a>]]></description>
            </item><item><link>https://x.com/jack/status/21</link><description>Text only</description></item></channel></rss>"""
        val posts = PostParser.rss(body, "jack")
        val media = posts.first().media
        assertEquals(listOf("https://example.org/a.jpg", "https://example.org/b.mp4", "https://example.org/c.webm", "https://example.org/d.mp4?x=1&y=2", "https://example.org/e.gif"), media.map { it.url })
        assertEquals(listOf(false, true, true, true, false), media.map { it.video })
        assertEquals("https://example.org/b.jpg", media[1].thumbnail)
        assertEquals("https://example.org/d.jpg", media[3].thumbnail)
        assertTrue(posts[1].media.isEmpty())
    }
    @Test fun keepsAllMixedApiMediaInSourceOrder() {
        val mixed = tweet.replace("\"media\":{\"all\":[{\"url\":\"https://example.org/a.jpg\",\"type\":\"photo\"}]}", """"media":{"all":[{"url":"https://example.org/a.jpg","type":"photo"},{"url":"https://example.org/b.mp4","type":"video","thumbnail_url":"https://example.org/b.jpg"},{"url":"https://example.org/c.mp4","type":"gif"}]}""")
        val media = PostParser.api("""{"tweet":$mixed}""").single().media
        assertEquals(3, media.size)
        assertEquals(listOf(false, true, true), media.map { it.video })
        assertEquals("https://example.org/b.jpg", media[1].thumbnail)
    }
    @Test fun fallsBackToRssOnApiFailure() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setBody(rss))
            val base = server.url("/").toString().trimEnd('/')
            val result = FxClient(apiBase = base, rssBase = base).timeline("NASA", false)
            assertEquals("RSS", result.single().source)
            assertEquals("/2/profile/nasa/statuses?count=30&safe=1", server.takeRequest().path)
            assertEquals("/nasa/feed.xml?count=30&safe=1", server.takeRequest().path)
        }
    }
    @Test fun rssModeSkipsApi() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody(rss))
            val base = server.url("/").toString().trimEnd('/')
            assertEquals(1, FxClient(apiBase = base, rssBase = base).timeline("jack", true).size)
            assertEquals(1, server.requestCount)
            assertEquals("/jack/feed.xml?count=30&safe=1", server.takeRequest().path)
        }
    }
    @Test fun importUsesValidatedIdAndReportsRateLimits() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"code":200,"tweet":$tweet}"""))
            val base = server.url("/").toString().trimEnd('/')
            val client = FxClient(apiBase = base, vxBase = base)
            assertEquals("20", client.status("https://x.com/jack/status/20").id)
            assertEquals("/status/20", server.takeRequest().path)
            server.enqueue(MockResponse().setResponseCode(429))
            server.enqueue(MockResponse().setResponseCode(503))
            val failure = runCatching { client.status("https://x.com/jack/status/20") }.exceptionOrNull()
            assertTrue(failure!!.message!!.contains("limite"))
        }
    }
    private val vxTweet = """{"tweetID":"20","user_screen_name":"jack","user_name":"Jack","text":"hello vx","date_epoch":1142974214,"likes":8,"retweets":2,"replies":1,"media_extended":[{"type":"image","url":"https://pbs.twimg.com/media/a.jpg"},{"type":"video","url":"https://video.twimg.com/b.mp4","thumbnail_url":"https://pbs.twimg.com/b.jpg","duration_millis":2500}],"mediaURLs":["https://pbs.twimg.com/media/a.jpg","https://video.twimg.com/b.mp4","https://pbs.twimg.com/c.gif"]}"""
    @Test fun vxFallbackPreservesMediaAndCounters() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setBody(vxTweet))
            val base = server.url("/").toString().trimEnd('/')
            val post = FxClient(apiBase = base, vxBase = base).status("https://fixvx.com/jack/status/20")
            assertEquals("vxTwitter", post.source)
            assertEquals("hello vx", post.text)
            assertEquals("jack", post.handle)
            assertEquals(1142974214L, post.timestamp)
            assertEquals(8L, post.likes)
            assertEquals(2L, post.reposts)
            assertEquals(listOf(false, true, false), post.media.map { it.video })
            assertEquals(2.5, post.media[1].duration!!, 0.001)
            assertEquals("https://pbs.twimg.com/b.jpg", post.media[1].thumbnail)
            assertEquals("/status/20", server.takeRequest().path)
            assertEquals("/i/status/20", server.takeRequest().path)
        }
    }
    @Test fun vxFallbackOnInvalidPrimaryAndRejectsMismatchedId() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"unexpected":true}"""))
            server.enqueue(MockResponse().setBody(vxTweet.replace("\"20\"", "\"21\"")))
            val base = server.url("/").toString().trimEnd('/')
            val failure = runCatching { FxClient(apiBase = base, vxBase = base).status("https://x.com/jack/status/20") }.exceptionOrNull()
            assertTrue(failure!!.message!!.contains("vxTwitter"))
            assertEquals(2, server.requestCount)
        }
    }
    @Test fun noVxFallbackOnAccessDeniedOrInvalidLink() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(403))
            val base = server.url("/").toString().trimEnd('/')
            val client = FxClient(apiBase = base, vxBase = base)
            assertTrue(runCatching { client.status("https://x.com/jack/status/20") }.isFailure)
            assertTrue(runCatching { client.status("https://example.org/jack/status/20") }.isFailure)
            assertEquals(1, server.requestCount)
        }
    }
    @Test fun libraryMergesDeduplicatesAndRoundTripsOffline() {
        val first = PostParser.api("""{"tweet":$tweet}""").single()
        val second = first.copy(id = "21", timestamp = first.timestamp + 1)
        val library = Library(accounts = listOf("jack"), feeds = mapOf("jack" to listOf(first, second)), imported = listOf(first), saved = listOf(first))
        assertEquals(listOf("21", "20"), library.timeline().map { it.id })
        val encoded = PostParser.json.encodeToString(Library.serializer(), library)
        assertEquals(library, PostParser.json.decodeFromString<Library>(encoded))
    }
}
