package com.example.hermes.atelier

import com.example.hermes.atelier.data.Connection
import com.example.hermes.atelier.data.StoryApi
import java.io.IOException
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The answers in resources/ were recorded from the relay of this repository (story/relay.py). */
class StoryApiTest {
    private val sent = mutableListOf<Request>()

    private fun api(code: Int, body: String) = StoryApi(Connection("https://relay.example", "tok"), Interceptor { chain ->
        sent += chain.request()
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    })

    private fun recorded(name: String) = javaClass.getResource("/$name")!!.readText()

    private fun body(request: Request) = Buffer().also { request.body!!.writeTo(it) }.readUtf8()

    @Test fun `a notebook is read whole`() = runTest {
        val book = api(200, recorded("notebook.json")).notebook("s1")
        assertEquals("film", book.story.format)
        assertTrue(book.entries.isNotEmpty() && book.scenes.isNotEmpty() && book.proposals.isNotEmpty())
        assertTrue(book.proposals.any { it.scene != null })
        val last = book.turns.last()
        assertEquals("agent", last.author)
        assertEquals(3, last.leads.size)
        assertTrue(last.noted.isNotEmpty())
        assertEquals("Bearer tok", sent.single().header("Authorization"))
        assertEquals("/api/story/stories/s1", sent.single().url.encodedPath)
    }

    @Test fun `the notebook says how far the story is`() = runTest {
        val progress = api(200, recorded("notebook.json")).notebook("s1").progress!!
        assertEquals("plan", progress.stage)
        assertEquals(4, progress.core.size)
        assertTrue(progress.line.startsWith("Le plan") && progress.left.isNotEmpty() && !progress.complete)
        assertTrue(api(200, recorded("stories.json")).stories().first().progressLine!!.startsWith("Le plan"))
    }

    @Test fun `the description of a scene is read, proposed and sent back`() = runTest {
        val api = api(200, recorded("described.json"))
        val book = api.notebook("s1")
        val scene = book.scenes.first { it.title == "Le bouquet" }
        assertEquals("Inès est pieds nus.", scene.outfits)
        assertEquals(3, book.turns.last().notedDetails.size)
        assertTrue(book.turns.last().notedDetails.first().startsWith("« Le bouquet » · Ambiance : "))
        val proposed = book.proposals.single().scene!!
        assertTrue(proposed.detailsOnly)
        assertEquals(listOf(Detail.Props, Detail.Weapons, Detail.Sounds), Detail.entries.filter { it.of(proposed).isNotBlank() })
        assertEquals(0, book.progress!!.described)
        assertEquals("describe", book.progress!!.toDescribe.first().kind)
        val fields = StoryApi.sceneFields(Detail.Mood.into(scene, "Froid"))
        assertEquals("\"Froid\"", fields["mood"].toString())
        assertEquals("\"Inès est pieds nus.\"", fields["outfits"].toString())
        assertTrue(fields.keys.containsAll(Detail.entries.map { it.key }))
    }

    @Test fun `a sheet is read, proposed and sent back`() = runTest {
        val api = api(200, recorded("sheets.json"))
        val book = api.notebook("s1")
        val place = book.sheets.first()
        assertEquals(listOf("place", "Le phare", 2, emptyList<String>()), listOf(place.kind, place.title, place.scenes.size, place.missing))
        assertTrue(place.boxes.getValue("size").isNotBlank())
        val proposed = book.proposals.single().sheet!!
        assertEquals(listOf("La gardienne"), proposed.names)
        assertEquals(listOf("body", "face", "outfit"), SheetKind.Character.boxes.map { it.key }.filter { it in proposed.boxes })
        assertEquals(listOf(1 to 1, 0 to 2), listOf(SheetKind.Place, SheetKind.Character).map { kind -> book.progress!!.sheets.getValue(kind.key).let { it.done to it.total } })
        assertEquals("Alice", book.progress!!.sheetsLeft.first().name)
        assertEquals(listOf("La cave du phare", "En haut du phare"), book.namesLeft["place"])
        api.saveSheet("s1", place.copy(title = "La tour", names = listOf("Le phare"), boxes = mapOf("size" to "Haute")))
        api.saveSheet("s1", place.copy(id = ""))
        assertEquals("""{"title":"La tour","names":["Le phare"],"boxes":{"size":"Haute"}}""", body(sent[1]))
        assertEquals("PATCH" to "/api/story/stories/s1/sheets/${place.id}", sent[1].method to sent[1].url.encodedPath)
        assertEquals("POST", sent[2].method)
        assertTrue(body(sent[2]).startsWith("""{"kind":"place","title":"Le phare""""))
    }

    @Test fun `a sheet is turned into another kind`() = runTest {
        val api = api(200, """{"change_group":"g","id":"f1"}""")
        api.turnSheet("s1", "f1", "boss")
        assertEquals("""{"kind":"boss"}""", body(sent.single()))
        assertEquals("PATCH" to "/api/story/stories/s1/sheets/f1", sent.single().method to sent.single().url.encodedPath)
    }

    @Test fun `a notebook of an older relay has no sheet`() = runTest {
        val book = api(200, recorded("notebook.json")).notebook("s1")
        assertTrue(book.sheets.isEmpty() && book.namesLeft.isEmpty() && book.progress!!.sheetsLeft.isEmpty())
    }

    @Test fun `what a character wants is needed in a book only`() {
        val wants = SheetKind.Character.boxes.first { it.key == "wants" }
        assertEquals(listOf(true, true, false, false), listOf("novel", "short_story", "game", null).map(wants::neededFor))
        assertEquals(listOf("size", "materials", "light", "traces"), SheetKind.Place.boxes.filter { it.neededFor("game") }.map { it.key })
    }

    @Test fun `a notebook kept from before the progress is still read`() = runTest {
        assertNull(api(200, """{"story":{"id":"s","title":"A"}}""").notebook("s").progress)
    }

    @Test fun `a size and a link are sent as the relay takes them`() = runTest {
        val api = api(200, """{"change_group":"g"}""")
        api.updateStory("s1", format = "film", target = 12)
        api.link("s1", "La cave", "n1")
        assertEquals(listOf("""{"format":"film","target":12}""", """{"to":"La cave","scene_id":"n1"}"""), sent.map(::body))
        assertEquals("/api/story/stories/s1/links", sent.last().url.encodedPath)
    }

    @Test fun `an export is a file, whatever its name says`() = runTest {
        val file = api(200, """{"name":"../le-phare-unity.zip","data":"UEsFBg=="}""").export("s1", "unity")
        assertEquals("le-phare-unity.zip", file.name)
        assertEquals("PK", String(file.bytes, 0, 2))
        assertEquals("/api/story/stories/s1/export/unity", sent.single().url.encodedPath)
    }

    @Test fun `an unreadable export fails like the network`() {
        assertThrows(IOException::class.java) { runTest { api(200, """{"name":"a.zip","data":"%"}""").export("s1", "web") } }
    }

    @Test fun `the stories are listed`() = runTest {
        val stories = api(200, recorded("stories.json")).stories()
        assertEquals("active", stories.first().state)
    }

    @Test fun `a message carries its own id, so a second send asks nothing twice`() = runTest {
        api(202, """{"id":"t","author":"person","text":"oui","status":"pending"}""").say("s1", "oui", "c1")
        assertEquals("""{"text":"oui","client_id":"c1"}""", body(sent.single()))
    }

    @Test fun `filing without a story opens a new one`() = runTest {
        val filed = api(200, """{"story_id":"s9","change_group":"g"}""").file("d1", null)
        assertEquals("s9", filed.storyId)
        assertEquals("""{"story_id":null}""", body(sent.single()))
    }

    @Test fun `only the fields given are changed`() = runTest {
        api(200, """{"change_group":"g"}""").updateStory("s1", format = "film")
        assertEquals("""{"format":"film"}""", body(sent.single()))
    }

    @Test fun `a refusal keeps its code`() {
        val error = assertThrows(StoryApi.Refused::class.java) {
            runTest { api(409, """{"error_code":"STORY_UNDO_REFUSED","message":"x"}""").undo("s1", "g") }
        }
        assertEquals("STORY_UNDO_REFUSED", error.code)
    }

    @Test fun `a wrong token is told apart from the network`() {
        assertThrows(StoryApi.TokenRejected::class.java) { runTest { api(401, "{}").stories() } }
        assertThrows(IOException::class.java) { runTest { api(200, "<html>").stories() } }
        assertEquals("HTTP_502", assertThrows(StoryApi.Refused::class.java) { runTest { api(502, "<html>").stories() } }.code)
    }

    @Test fun `a new field of the relay does not break the app`() = runTest {
        val turn = api(202, """{"id":"t","author":"person","status":"pending","new":[1]}""").say("s1", "", null)
        assertNull(turn.advice)
    }

    @Test fun `a change through the story is read, change by change`() = runTest {
        val revision = api(200, recorded("revision.json")).notebook("s1").revision!!
        assertEquals("ready", revision.status)
        assertEquals("Retire l'enfant.", revision.request)
        assertEquals(listOf(false, true, true, true), revision.changes.map { it.remove })
        val who = revision.changes.first().fields.first { it.label == "Personnages" }
        assertEquals("Alice, L'enfant" to "Alice", who.before to who.after)
        assertEquals(5 to 5, revision.done to revision.total)
    }

    @Test fun `a change is asked, applied or sent again`() = runTest {
        val answer = """{"id":"r1","request":"x","status":"pending","change_group":"g","skipped":1}"""
        val api = api(200, answer)
        assertEquals("pending", api.revise("s1", "Retire l'enfant.", "c1").status)
        assertEquals(1, api.applyRevision("s1", "r1", listOf("c1", "c3")).skipped)
        api.retryRevision("s1", "r1")
        assertEquals(listOf("/api/story/stories/s1/revisions", "/api/story/stories/s1/revisions/r1",
            "/api/story/stories/s1/revisions/r1/retry"), sent.map { it.url.encodedPath })
        assertEquals("""{"text":"Retire l'enfant.","client_id":"c1"}""", body(sent[0]))
        assertEquals("""{"apply":["c1","c3"]}""", body(sent[1]))
    }
}
