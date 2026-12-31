package io.github.stivengjekaj.moekoma.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

/** The tracker client against a fake site that keeps the requests and gives each one an answer, as in Asabunko. */
class TrackerTest {
    private class FakeSite(val answer: (HttpRequest) -> Pair<Int, String>) {
        val requests = mutableListOf<HttpRequest>()
        val fetcher: Fetcher = { request ->
            requests += request
            val (status, body) = answer(request)
            HttpResponse(status, request.url, emptyMap(), body.toByteArray())
        }
    }

    /** A site that keeps one entry of the user, as AniList and MyAnimeList do. The entry is null when the list does not have the title. */
    private class FakeList(private var entry: Pair<Int, String>? = null, private val total: Int? = null) {
        val fetcher: Fetcher = { request ->
            val body = request.body?.decodeToString().orEmpty()
            val answer = if (request.url == "https://graphql.anilist.co") {
                val variables = Json.parseToJsonElement(body).jsonObject["variables"]!!.jsonObject
                variables["progress"]?.let { read ->
                    entry = read.jsonPrimitive.int to variables["status"]!!.jsonPrimitive.content
                    """{"data":{"SaveMediaListEntry":{"id":1,"progress":$read}}}"""
                } ?: """{"data":{"Media":{"chapters":$total,"mediaListEntry":${entry?.let { """{"progress":${it.first},"status":"${it.second}"}""" }}}}}"""
            } else if (request.method == "PATCH") {
                val values = body.split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
                entry = values.getValue("num_chapters_read").toInt() to values.getValue("status")
                "{}"
            } else {
                val status = entry?.let { ""","my_list_status":{"num_chapters_read":${it.first},"status":"${it.second}"}""" }.orEmpty()
                """{"id":7,"title":"Sunrise","num_chapters":${total ?: 0}$status}"""
            }
            HttpResponse(200, request.url, emptyMap(), answer.toByteArray())
        }

        /** Sends a number of chapters, and gives the entry of the site after it. */
        fun send(chapters: Int, kind: TrackerKind): String = runBlocking {
            val now = Tracker(kind, "1", "t", fetcher).setProgress(TrackLink(kind, 7, "Sunrise"), chapters)
            assertEquals("The app gets the number that the site has.", entry?.first, now)
            entry?.let { "${it.first} ${it.second}" } ?: "none"
        }
    }

    private fun body(request: HttpRequest) = request.body?.decodeToString().orEmpty()

    @Test fun findsATitleOnAniListWithNoToken() = runBlocking {
        val site = FakeSite { 200 to """{"data":{"Page":{"media":[{"id":7,"chapters":40,"title":{"userPreferred":"Sunrise"}},{"id":8,"title":{"userPreferred":"Dusk"}}]}}}""" }
        val hits = Tracker(TrackerKind.AniList, "1", null, site.fetcher).search("sunrise")
        assertEquals(listOf(TrackerHit(7, "Sunrise", 40), TrackerHit(8, "Dusk", null)), hits)
        val request = site.requests.single()
        assertEquals("https://graphql.anilist.co", request.url)
        assertNull(request.headers["Authorization"])
        assertTrue(body(request), "\"search\":\"sunrise\"" in body(request))
    }

    @Test fun sendsTheProgressToAniListWithTheToken() = runBlocking {
        val site = FakeSite { request ->
            200 to if ("SaveMediaListEntry" in body(request)) """{"data":{"SaveMediaListEntry":{"id":1,"progress":3}}}""" else """{"data":{"Media":{"chapters":null,"mediaListEntry":null}}}"""
        }
        Tracker(TrackerKind.AniList, "1", "abc", site.fetcher).setProgress(TrackLink(TrackerKind.AniList, 7, "Sunrise"), 3)
        assertEquals("The app reads the entry, and then changes it.", 2, site.requests.size)
        val request = site.requests.last()
        assertEquals("Bearer abc", request.headers["Authorization"])
        val variables = Json.parseToJsonElement(body(request)).jsonObject["variables"]!!.jsonObject
        assertEquals(7, variables["id"]!!.jsonPrimitive.int)
        assertEquals(3, variables["progress"]!!.jsonPrimitive.int)
        assertEquals("CURRENT", variables["status"]!!.jsonPrimitive.content)
    }

    @Test fun refusesAChangeWithNoToken() {
        val site = FakeSite { 200 to "{}" }
        assertThrows(TrackerException.NotSignedIn::class.java) {
            runBlocking { Tracker(TrackerKind.AniList, "1", null, site.fetcher).setProgress(TrackLink(TrackerKind.AniList, 7, "S"), 1) }
        }
        assertTrue("No request goes out with no token.", site.requests.isEmpty())
    }

    @Test fun givesTheMessageOfAnAniListError() {
        val site = FakeSite { 200 to """{"errors":[{"message":"Invalid token"}]}""" }
        val error = assertThrows(TrackerException.Refused::class.java) { runBlocking { Tracker(TrackerKind.AniList, "1", "bad", site.fetcher).search("x") } }
        assertEquals("Invalid token", error.text)
    }

    @Test fun readsTheTokenOfAniListFromTheFragment() = runBlocking {
        val tracker = Tracker(TrackerKind.AniList, "1", null, FakeSite { 200 to "{}" }.fetcher)
        assertEquals("xyz", tracker.token("moekoma://anilist#access_token=xyz&token_type=Bearer&expires_in=3600", "", "mine"))
        assertEquals("https://anilist.co/api/v2/oauth/authorize?client_id=1&response_type=token", tracker.signInUrl("", ""))
    }

    @Test fun changesTheCodeOfMyAnimeListIntoAToken() = runBlocking {
        val site = FakeSite { 200 to """{"access_token":"mal-token","token_type":"Bearer"}""" }
        val tracker = Tracker(TrackerKind.MyAnimeList, "cid", null, site.fetcher)
        val verifier = "v".repeat(50)
        val items = URI(tracker.signInUrl(verifier, "s1")).rawQuery.split('&').associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8) }
        assertEquals("MyAnimeList takes the plain method, so the challenge is the verifier.", verifier, items["code_challenge"])
        assertEquals("plain", items["code_challenge_method"])
        assertEquals("moekoma://myanimelist", items["redirect_uri"])
        assertEquals("mal-token", tracker.token("moekoma://myanimelist?code=c0de&state=s1", verifier, "s1"))
        val request = site.requests.single()
        assertEquals("https://myanimelist.net/v1/oauth2/token", request.url)
        assertEquals("client_id=cid&code=c0de&code_verifier=$verifier&grant_type=authorization_code&redirect_uri=moekoma%3A%2F%2Fmyanimelist", body(request))
    }

    @Test fun searchesAndPatchesMyAnimeListAtATestServer() = runBlocking {
        val site = FakeSite { request ->
            if (request.method == "PATCH") 200 to """{"status":"reading","num_chapters_read":4}"""
            else if (request.url.substringBefore('?').endsWith("/21")) 200 to """{"id":21,"title":"Sunrise","num_chapters":4}"""
            else 200 to """{"data":[{"node":{"id":21,"title":"Sunrise","num_chapters":0}}]}"""
        }
        val tracker = Tracker(TrackerKind.MyAnimeList, "cid", "t", site.fetcher, base = "http://127.0.0.1:9/trackers")
        assertEquals("Zero chapters means that the count is not known.", listOf(TrackerHit(21, "Sunrise", null)), tracker.search("Sunrise"))
        tracker.setProgress(TrackLink(TrackerKind.MyAnimeList, 21, "Sunrise"), 4)
        val (search, read, patch) = site.requests
        assertEquals("/trackers/myanimelist/manga", URI(search.url).path)
        assertEquals("Bearer t", search.headers["Authorization"])
        assertEquals("/trackers/myanimelist/manga/21", URI(read.url).path)
        assertEquals("/trackers/myanimelist/manga/21/my_list_status", URI(patch.url).path)
        assertEquals("num_chapters_read=4&status=completed", body(patch))
    }

    @Test fun doesNotTakeTheProgressOfTheSiteDown() {
        assertEquals("100 COMPLETED", FakeList(100 to "COMPLETED", total = 100).send(5, TrackerKind.AniList))
        assertEquals("100 completed", FakeList(100 to "completed", total = 100).send(5, TrackerKind.MyAnimeList))
        assertEquals("100 CURRENT", FakeList(100 to "CURRENT").send(100, TrackerKind.AniList))
    }

    @Test fun sendsAHigherNumberThanTheSiteHas() {
        assertEquals("5 CURRENT", FakeList(4 to "PAUSED").send(5, TrackerKind.AniList))
        assertEquals("5 reading", FakeList(4 to "on_hold").send(5, TrackerKind.MyAnimeList))
        assertEquals("The title was not in the list.", "5 CURRENT", FakeList().send(5, TrackerKind.AniList))
        assertEquals("5 reading", FakeList().send(5, TrackerKind.MyAnimeList))
    }

    @Test fun keepsTheStatusOfATitleThatIsCompleteOrThatTheUserReadsAgain() {
        assertEquals("5 REPEATING", FakeList(4 to "REPEATING", total = 9).send(5, TrackerKind.AniList))
        assertEquals("5 COMPLETED", FakeList(4 to "COMPLETED").send(5, TrackerKind.AniList))
        assertEquals("5 completed", FakeList(4 to "completed").send(5, TrackerKind.MyAnimeList))
    }

    @Test fun completesATitleOnlyWhenTheSiteCountsNoMoreChapters() {
        for ((total, status) in listOf(null to ("CURRENT" to "reading"), 12 to ("CURRENT" to "reading"), 10 to ("COMPLETED" to "completed"))) {
            assertEquals("10 ${status.first}", FakeList(9 to "CURRENT", total).send(10, TrackerKind.AniList))
            assertEquals("10 ${status.second}", FakeList(9 to "reading", total).send(10, TrackerKind.MyAnimeList))
        }
    }

    @Test fun changesNothingWhenItCannotReadTheEntry() {
        for (kind in TrackerKind.entries) {
            val site = FakeSite { 200 to """{"data":{"x":1}}""" }
            val error = assertThrows(TrackerException.Refused::class.java) { runBlocking { Tracker(kind, "1", "t", site.fetcher).setProgress(TrackLink(kind, 7, "S"), 5) } }
            assertEquals("no entry", error.text)
            assertEquals(1, site.requests.size)
        }
    }

    @Test fun refusesASignInThatTheAppDidNotStart() {
        val site = FakeSite { 200 to """{"access_token":"of-another-person"}""" }
        val callbacks = listOf(
            TrackerKind.MyAnimeList to "moekoma://myanimelist?code=c&state=other", TrackerKind.MyAnimeList to "moekoma://myanimelist?code=c",
            TrackerKind.AniList to "moekoma://anilist#access_token=x&state=other",
        )
        for ((kind, callback) in callbacks) {
            val error = assertThrows(callback, TrackerException.Refused::class.java) { runBlocking { Tracker(kind, "1", null, site.fetcher).token(callback, "v", "mine") } }
            assertEquals("another sign-in", error.text)
        }
        assertTrue(site.requests.isEmpty())
    }

    @Test fun givesTheMessageOfARefusalOfAniList() {
        val site = FakeSite { 429 to """{"data":null,"errors":[{"message":"Too Many Requests.","status":429}]}""" }
        val error = assertThrows(TrackerException.Refused::class.java) { runBlocking { Tracker(TrackerKind.AniList, "1", "t", site.fetcher).search("tea") } }
        assertEquals("Too Many Requests.", error.text)
    }

    @Test fun sendsTheNumbersOfOneEntryOneAfterTheOther() = runBlocking {
        val queue = ProgressQueue()
        val link = TrackLink(TrackerKind.AniList, 7, "S")
        val other = TrackLink(TrackerKind.MyAnimeList, 7, "S")
        val sent = mutableListOf<String>()
        // The call of 5 is slow. The other numbers come while it runs.
        queue.add(5, link) { chapters ->
            if (chapters == 5) {
                for (next in listOf(6, 8, 7)) queue.add(next, link) { sent += "The first call sends the numbers that wait." }
                queue.add(1, other) { sent += "other $it" }
            }
            sent += "$chapters"
        }
        assertEquals(listOf("other 1", "5", "8"), sent)
        // A call that stops does not hold the entry.
        runCatching { queue.add(9, link) { throw IllegalStateException("stop") } }
        queue.add(9, link) { sent += "$it" }
        assertEquals("9", sent.last())
    }

    @Test fun treatsAnExpiredTokenAsSignedOut() {
        val site = FakeSite { 401 to """{"error":"invalid_token"}""" }
        assertThrows(TrackerException.NotSignedIn::class.java) { runBlocking { Tracker(TrackerKind.MyAnimeList, "cid", "old", site.fetcher).search("x") } }
    }

    @Test fun sendsOnlyANumberThatGoesUp() {
        assertEquals("The open chapter is not read yet.", 3, progress(page = 3, sent = 0))
        assertNull(progress(page = 3, sent = 3))
        assertNull("A step back does not go to the tracker.", progress(page = 1, sent = 3))
        assertEquals(10, progress(page = 9, finished = true, sent = 3))
    }

    @Test fun sendsNoPageAsAChapter() {
        for (format in listOf(BookFormat.Comic, BookFormat.Pdf)) {
            assertNull(progress(format, page = 9, sent = 0))
            assertNull(progress(format, page = 9, finished = true, sent = 0))
        }
    }

    /** The number of a book with ten chapters or pages. */
    private fun progress(format: BookFormat = BookFormat.Series, page: Int, finished: Boolean = false, sent: Int): Int? =
        Tracker.progress(Book(title = "A", format = format, fileName = "a", pageCount = 10, page = page, finished = finished), sent)
}
