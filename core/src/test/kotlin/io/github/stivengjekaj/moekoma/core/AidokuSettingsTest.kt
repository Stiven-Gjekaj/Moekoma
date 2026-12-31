package io.github.stivengjekaj.moekoma.core

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.URI

/**
 * The settings form of an Aidoku source. The settings have the shapes of real sources: a sign-in with a link that
 * needs it, a page with a button, and an editable list. As in Asabunko.
 */
class AidokuSettingsTest {
    private val json = """
        [
          {"type": "group", "title": "Account", "footer": "Sign in to read more.", "items": [
            {"type": "login", "key": "login", "title": "Sign in", "logoutTitle": "Sign out", "method": "basic", "useEmail": true},
            {"type": "link", "title": "Content warnings", "url": "https://site.test/settings", "external": true, "requires": "login"}
          ]},
          {"type": "group", "title": "Reading", "items": [
            {"type": "switch", "key": "hd", "title": "HD pages", "default": true},
            {"type": "select", "key": "server", "title": "Server", "values": ["a", "b"], "titles": ["Alpha", "Beta"], "default": "a"},
            {"type": "segment", "key": "quality", "title": "Quality", "options": ["Low", "High"], "default": 1},
            {"type": "stepper", "key": "count", "title": "Count", "minimumValue": 1, "maximumValue": 5, "default": 2},
            {"type": "text", "key": "token", "title": "Token", "secure": true, "requiresFalse": "hd"},
            {"type": "group", "items": [{"type": "multi-select", "key": "types", "title": "Types", "values": ["m", "w"], "titles": ["Manga", "Webtoon"]}]}
          ]},
          {"type": "page", "key": "filters", "title": "Content filters", "items": [
            {"type": "group", "items": [{"type": "editable-list", "key": "blocklist", "title": "Blocked tags", "placeholder": "Tag", "default": []}]},
            {"type": "button", "key": "reset", "title": "Reset", "confirmText": "Remove all filters?", "destructive": true}
          ]}
        ]
    """.trimIndent().toByteArray()

    private fun settings(defaults: AidokuDefaults, languages: List<String> = listOf("en")) = AidokuSettings(json, null, defaults, languages, false)
    private fun empty() = AidokuDefaults(null, emptyMap())
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private fun AidokuDefaults.text(key: String) = this[key]?.let { runCatching { PostcardReader(it).string() }.getOrNull() }

    @Test fun showsTheGroupsAsSectionsAndHidesTheRowsThatNeedASetting() {
        val form = settings(empty()).form("root")
        assertEquals(listOf("Account", "Reading", null), form.sections.map { it.header })
        assertEquals("Sign in to read more.", form.sections[0].footer)
        // The link needs the sign-in, and the token needs HD off. The group in the group gives its row to the outer group.
        assertEquals(listOf(SourceForm.Row.Kind.Login), form.sections[0].rows.map { it.kind })
        assertEquals(listOf("hd", "server", "quality", "count", "types"), form.sections[1].rows.map { it.id })
        assertEquals(
            listOf(SourceForm.Row.Kind.Toggle, SourceForm.Row.Kind.Link, SourceForm.Row.Kind.Link, SourceForm.Row.Kind.Stepper, SourceForm.Row.Kind.Link),
            form.sections[1].rows.map { it.kind },
        )
        // A setting with no value has its default.
        assertEquals(true, form.sections[1].rows[0].on)
        assertEquals("Alpha", form.sections[1].rows[1].value)
        assertEquals("High", form.sections[1].rows[2].value)
        assertEquals(2.0, form.sections[1].rows[3].number)
        assertEquals("None", form.sections[1].rows[4].value)
        assertEquals(listOf("page:filters"), form.sections[2].rows.map { it.form })
        val login = form.sections[0].rows[0].login!!
        assertTrue(login.method == "basic" && login.useEmail == true && !login.signedIn)
    }

    @Test fun keepsEachValueInTheFormThatTheSourceReads() {
        val defaults = empty()
        val settings = settings(defaults)
        settings.act("root", "hd", FormInput.Toggle(false), null, null)
        assertArrayEquals(bytes(0x00), defaults["hd"])
        var form = settings.form("root")
        // The token shows when HD is off.
        assertEquals(true, form.sections[1].rows.first { it.id == "token" }.secure)

        settings.act("select:server", "b", FormInput.Tap, null, null)
        assertArrayEquals(bytes(0x01, 0x62), defaults["server"])
        settings.act("select:quality", "0", FormInput.Tap, null, null)
        // A segment keeps the index of its choice.
        assertArrayEquals(bytes(0x00), defaults["quality"])
        settings.act("multi:types", "w", FormInput.Tap, null, null)
        settings.act("multi:types", "m", FormInput.Tap, null, null)
        // The choices keep the order of the source.
        assertArrayEquals(bytes(0x02, 0x01, 0x6D, 0x01, 0x77), defaults["types"])
        assertEquals(listOf("included", "included"), settings.form("multi:types").sections[0].rows.map { it.mark })
        settings.act("root", "count", FormInput.Number(9.0), null, null)
        // A stepper stays in its range.
        assertArrayEquals(PostcardWriter.write { f32(5f) }, defaults["count"])
        form = settings.form("root")
        assertTrue("Beta" in form.sections[1].rows.mapNotNull { it.value })
        assertEquals("Manga, Webtoon", form.sections[1].rows.first { it.id == "types" }.value)
    }

    @Test fun addsAndRemovesTheEntriesOfAList() {
        val settings = settings(empty())
        val page = settings.form("page:filters")
        assertEquals(listOf(SourceForm.Row.Kind.Link, SourceForm.Row.Kind.Button), page.sections.flatMap { it.rows }.map { it.kind })
        assertEquals("Remove all filters?", page.sections.flatMap { it.rows }.last().confirm)
        settings.act("list:blocklist", "add", FormInput.Text(" gore "), null, null)
        settings.act("list:blocklist", "add", FormInput.Text("drama"), null, null)
        settings.act("list:blocklist", "entry:0", FormInput.Tap, null, null)
        val list = settings.form("list:blocklist")
        assertEquals(listOf("drama"), list.sections[0].rows.map { it.title })
        assertEquals(listOf(SourceForm.Row.Kind.Input), list.sections[1].rows.map { it.kind })
        assertEquals("1", settings.form("page:filters").sections[0].rows[0].value)
    }

    @Test fun signsInAndOutWithTheKeysOfTheAidokuApp() {
        val defaults = empty()
        val settings = settings(defaults)
        settings.act("root", "login", FormInput.Login("mina@site.test", "tea"), null, null)
        assertEquals("logged_in", defaults.text("login"))
        assertEquals("mina@site.test", defaults.text("login.username"))
        assertEquals("tea", defaults.text("login.password"))
        var form = settings.form("root")
        // The link shows after the sign-in.
        assertEquals(listOf("Sign out", "Content warnings"), form.sections[0].rows.map { it.title })
        assertEquals(true, form.sections[0].rows[0].login?.signedIn)
        assertEquals("mina@site.test", form.sections[0].rows[0].subtitle)
        assertEquals("https://site.test/settings", form.sections[0].rows[1].url)
        settings.act("root", "login", FormInput.Logout, null, null)
        assertNull(defaults["login"])
        assertNull(defaults["login.password"])
        form = settings.form("root")
        assertEquals(listOf("Sign in"), form.sections[0].rows.map { it.title })
    }

    @Test fun makesTheOAuthPageWithPkceAndTheTokenRequest() {
        val oauth = """
            [{"type": "login", "key": "login", "method": "oauth", "title": "Log in",
              "url": "https://auth.test/auth?client_id=neko&redirect_uri=neko://auth", "tokenUrl": "https://auth.test/token",
              "pkce": true, "callbackScheme": "neko"}]
        """.trimIndent().toByteArray()
        val defaults = empty()
        // A verifier with each character that a verifier can have, so that the test does not depend on a random verifier.
        defaults["login.codeVerifier"] = PostcardWriter.write { string("Az09-._~Az09-._~Az09-._~Az09-._~Az09-._~Az09-._~Az09-._~Az09-._~") }
        val settings = AidokuSettings(oauth, null, defaults, emptyList(), false)
        val login = settings.form("root").sections[0].rows[0].login!!
        assertEquals("neko", login.callbackScheme)
        val verifier = defaults.text("login.codeVerifier")!!
        assertTrue(login.url!!.contains("code_challenge=${settings.challenge(verifier)}&"))
        assertTrue(login.url!!.contains("client_id=neko"))
        // The verifier stays the same while the user has not signed in.
        assertEquals(login.url, settings.form("root").sections[0].rows[0].login?.url)

        val request = settings.tokenRequest("login", "neko://auth?code=abc")!!
        assertEquals("https://auth.test/token", request.url)
        assertEquals("POST", request.method)
        assertEquals("client_id=neko&code=abc&code_verifier=$verifier&grant_type=authorization_code&redirect_uri=neko%3A%2F%2Fauth", String(request.body!!))
        settings.act("root", "login", FormInput.Callback("neko://auth?code=abc"), """{"access_token":"t"}""", null)
        assertEquals("""{"access_token":"t"}""", defaults.text("login"))
    }

    @Test fun givesAChoiceOfTheLanguagesOfTheSource() {
        val defaults = empty()
        val settings = settings(defaults, listOf("en", "ja"))
        assertEquals("Languages", settings.form("root").sections[0].header)
        settings.act("select:languages", "ja", FormInput.Tap, null, null)
        // A single language is a list of one.
        assertArrayEquals(bytes(0x01, 0x02, 0x6A, 0x61), defaults["languages"])
    }

    @Test fun readsTheSettingsOfGetSettings() {
        // A group with a footer and one switch, in the postcard form of aidoku-rs.
        val data = PostcardWriter.write {
            unsigned(1)
            string("group"); string(""); string("Dynamic"); repeat(4) { u8(0) }
            unsigned(0); option("Made in code.") { string(it) }
            unsigned(1)
            string("switch"); string("fast"); string("Fast mode"); repeat(4) { u8(0) }
            unsigned(3); option<String>(null) { string(it) }; option<Boolean>(null) { bool(it) }; bool(true)
        }
        val defaults = empty()
        val form = AidokuSettings(null, data, defaults, emptyList(), false).form("root")
        assertEquals(listOf("Dynamic"), form.sections.map { it.header })
        assertEquals("Made in code.", form.sections[0].footer)
        assertEquals(listOf(true), form.sections[0].rows.map { it.on })
        // A setting of get_settings gets its default.
        assertArrayEquals(bytes(0x01), defaults["fast"])
    }

    /** Opens each form of each English source of Aidoku Community. It runs only with MOEKOMA_LIVE=1. */
    @Test fun opensTheSettingsOfRealPackages() = runBlocking {
        assumeTrue(System.getenv("MOEKOMA_LIVE") == "1")
        fun get(url: String) = (URI(url).toURL().openConnection() as HttpURLConnection).inputStream.use { it.readBytes() }
        val listUrl = "https://aidoku-community.github.io/sources/index.min.json"
        val infos = AidokuIndex.parse(get(listUrl), listUrl).filter { it.language == "en" }
        val offline: Fetcher = { throw java.io.IOException("No network in this test.") }
        val opened = mutableListOf<String>()
        var forms = 0
        val kinds = sortedMapOf<String, Int>()
        for (info in infos) {
            val file = kotlin.io.path.createTempFile(info.id, ".aix").toFile().apply { writeBytes(get(info.code)); deleteOnExit() }
            val source = runCatching { AidokuSource.load(info, file, null, offline, null) }.getOrNull() ?: continue
            if (source.hasSettingsForm) {
                opened += info.id
                val queue = mutableListOf(source.form("root"))
                while (queue.isNotEmpty()) {
                    val form = queue.removeAt(queue.size - 1)
                    forms++
                    for (row in form.sections.flatMap { it.rows }) {
                        kinds.merge(row.kind.name, 1, Int::plus)
                        row.form?.let { queue += source.form(it) }
                    }
                }
            }
            source.close()
        }
        println("LIVE settings: ${infos.size} packages, ${opened.size} with settings $opened, $forms forms, $kinds")
        assertFalse("Each row of a real form is a row that the app can do.", "Unsupported" in kinds)
    }

    @Test fun takesTheNewInitialValuesOfAnUpdatedSource() {
        fun text(value: String) = PostcardWriter.write { string(value) }
        fun json(quality: String) = """[{"type":"text","key":"quality","title":"Quality","default":"$quality"}]""".toByteArray()
        val file = File(temporaryFolder(), "settings.json")
        val old = AidokuDefaults(file, mapOf("url" to text("https://old.test"), "server" to text("a")))
        AidokuSettings(json("low"), null, old, listOf("en"), false)
        old["server"] = text("b")
        assertEquals("low", old.text("quality"))

        val new = AidokuDefaults(file, mapOf("url" to text("https://new.test"), "server" to text("c")))
        AidokuSettings(json("high"), null, new, listOf("en"), false)
        assertEquals("The user did not change the address.", "https://new.test", new.text("url"))
        assertEquals("A default of the form is not a change of the user.", "high", new.text("quality"))
        assertEquals("The choice of the user stays.", "b", new.text("server"))
        new["server"] = null
        assertEquals("With no choice, the initial value is there again.", "c", new.text("server"))
    }

    /** The versions before this one kept the initial values in the file too. */
    @Test fun dropsASavedValueThatIsTheInitialValue() {
        val file = File(temporaryFolder(), "settings.json").apply { writeText("""{"url":"AQ==","hd":"AA=="}""") }
        AidokuDefaults(file, mapOf("url" to bytes(1)))["other"] = bytes(5)
        val updated = AidokuDefaults(file, mapOf("url" to bytes(2)))
        assertArrayEquals(bytes(2), updated["url"])
        assertArrayEquals(bytes(0), updated["hd"])
    }

    @Test fun asksForTheTokenWithTheClientOfAnAddressInAnotherKey() {
        val defaults = AidokuDefaults(null, mapOf("auth" to PostcardWriter.write { string("https://x.test/auth?client_id=me&redirect_uri=aidoku%3A%2F%2Fend") }))
        val json = """[{"type":"login","key":"login","title":"Sign in","method":"oauth","pkce":true,"urlKey":"auth","tokenUrl":"https://x.test/token"}]"""
        val settings = AidokuSettings(json.toByteArray(), null, defaults, listOf("en"), false)
        settings.form("root")
        val fields = settings.tokenRequest("login", "aidoku://end?code=c")!!.body!!.decodeToString().split('&')
        assertTrue("$fields", "client_id=me" in fields && "redirect_uri=aidoku%3A%2F%2Fend" in fields)
    }

    private fun encoded(value: String) = java.util.Base64.getEncoder().encodeToString(PostcardWriter.write { string(value) })
    private fun saved(file: File) = Json.decodeFromString<Map<String, String>>(file.readText())
    private fun open(file: File, box: SecretBox): AidokuDefaults =
        AidokuDefaults(file, mapOf("server" to PostcardWriter.write { string("a") }, "token" to PostcardWriter.write { string("") }), box.secrets)

    @Test fun keepsTheSignInInTheSecretsOfTheDevice() {
        val file = File(temporaryFolder(), "settings.json")
        val box = SecretBox()
        val defaults = open(file, box)
        val form = settings(defaults)
        form.act("root", "login", FormInput.Login("mina", "tea"), null, null)
        form.act("root", "token", FormInput.Text("my-token"), null, null)
        form.act("select:server", "b", FormInput.Tap, null, null)
        // A source can keep the answer of its sign-in under a key that no setting has.
        defaults["session"] = PostcardWriter.write { string("my-session") }
        assertEquals(mapOf("server" to encoded("b")), saved(file))

        val next = open(file, box)
        val again = settings(next)
        assertEquals(listOf("tea", "my-token", "my-session", "b"), listOf("login.password", "token", "session", "server").map { next.text(it) })
        again.act("root", "login", FormInput.Logout, null, null)
        next["session"] = null
        next["token"] = null
        assertEquals("", next.text("token"))
        assertNull("A source with no secret value keeps no entry.", box.value)
    }

    @Test fun movesTheSignInOfAnOlderVersion() {
        val file = File(temporaryFolder(), "settings.json")
        val old = mapOf("login" to "logged_in", "login.password" to "tea", "token" to "my-token", "server" to "b").mapValues { encoded(it.value) }
        file.writeText(Json.encodeToString(old))
        // The device refuses the secrets, so the only copy stays in the file.
        val kept = open(file, SecretBox(works = false)).also { settings(it) }
        assertEquals(listOf("tea", "my-token"), listOf("login.password", "token").map { kept.text(it) })
        kept["server"] = PostcardWriter.write { string("c") }
        assertEquals(old + ("server" to encoded("c")), saved(file))

        val box = SecretBox()
        repeat(2) {
            val defaults = open(file, box).also { settings(it) }
            assertEquals(listOf("logged_in", "tea", "my-token", "c"), listOf("login", "login.password", "token", "server").map { defaults.text(it) })
            assertEquals(mapOf("server" to encoded("c")), saved(file))
        }
    }
}
