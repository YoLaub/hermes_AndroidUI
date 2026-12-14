package com.example.hermes.tdah.data

import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The relay's TDAH app API (/api/tdah/...), against a fake relay: the token on every call, the spec's error codes. */
class TdahApiTest {

    private class FakeRelay : Interceptor {
        val seen = mutableListOf<Triple<String, String?, String>>() // method + path?query, Authorization, body
        var reply: Pair<Int, String> = 200 to "{}"

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val body = request.body?.let { Buffer().also(it::writeTo).readUtf8() } ?: ""
            val query = request.url.encodedQuery?.let { "?$it" }.orEmpty()
            seen += Triple("${request.method} ${request.url.encodedPath}$query", request.header("Authorization"), body)
            return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(reply.first).message("x")
                .body(reply.second.toResponseBody("application/json".toMediaType())).build()
        }
    }

    private val relay = FakeRelay()
    private val api = TdahApi("https://relay.test", "tok", transport = relay)

    @Test
    fun homeReadsTheNextActionWithItsItemAndTheDeadlines() = runTest {
        relay.reply = 200 to """{"next_action":{"id":"n1","kind":"item","item_id":"i1","reason":"Le plus proche",
            "chosen_by":"agent","item":{"id":"i1","kind":"task","title":"Appeler le garage","due_at":"2026-12-17",
            "due_uncertain":0,"state":"open","source":"agent","created_at":"x"}},"to_triage":2,
            "deadlines":[{"id":"i1","kind":"task","title":"Appeler le garage","due_at":"2026-12-17","state":"open"}],
            "uncertain_deadlines":[{"id":"i2","kind":"task","title":"Plombier","due_uncertain":1,
            "due_hint":"début de semaine prochaine","state":"open"}]}"""
        val home = api.home()
        assertEquals("GET /api/tdah/home", relay.seen.single().first)
        assertEquals("Bearer tok", relay.seen.single().second)
        assertEquals("Le plus proche", home.nextAction!!.reason)
        assertEquals("Appeler le garage", home.nextAction!!.item!!.title)
        assertEquals(2, home.toTriage)
        assertEquals("2026-12-17", home.deadlines.single().dueAt)
        assertTrue(home.uncertainDeadlines.single().dueUncertain)
        assertEquals("début de semaine prochaine", home.uncertainDeadlines.single().dueHint)
    }

    @Test
    fun anEmptyHomeHasNoNextAction() = runTest {
        relay.reply = 200 to """{"next_action":null,"to_triage":0,"deadlines":[],"uncertain_deadlines":[]}"""
        assertNull(api.home().nextAction)
    }

    @Test
    fun itemsAreFilteredByState() = runTest {
        relay.reply = 200 to """{"items":[{"id":"i1","kind":"idea","title":"Semis","state":"abandoned",
            "state_reason":"Plus utile"}]}"""
        val item = api.items(state = "abandoned").single()
        assertEquals("GET /api/tdah/items?state=abandoned", relay.seen.single().first)
        assertEquals("Plus utile", item.stateReason)
    }

    @Test
    fun theTriageSendsOnlyWhatIsGiven() = runTest {
        relay.reply = 200 to """{"change_group_id":"g1","rows":1,"summary":"item updated","id":"i1"}"""
        assertEquals("g1", api.setState("i1", "postponed", reason = null, postponedUntil = "2026-12-20").changeGroupId)
        val (call, _, body) = relay.seen.single()
        assertEquals("POST /api/tdah/items/i1/state", call)
        assertEquals("""{"state":"postponed","postponed_until":"2026-12-20"}""", body)
    }

    @Test
    fun delegatingSaysToWhom() = runTest {
        relay.reply = 200 to """{"change_group_id":"g2","rows":1,"summary":"item updated","id":"i1"}"""
        api.setState("i1", "delegated", reason = null, delegatedTo = "Léa")
        assertEquals("""{"state":"delegated","delegated_to":"Léa"}""", relay.seen.single().third)
    }

    @Test
    fun changesSinceAMomentForReceipts() = runTest {
        relay.reply = 200 to """{"changes":[{"change_group_id":"g1","actor":"agent","created_at":"t","undone":false,
            "counts":{"item":{"insert":2}},"titles":["Garage","Semis"],"groups":["Maison"]}]}"""
        val change = api.changes(since = "2026-12-13T10:00:00").single()
        assertTrue(relay.seen.single().first.startsWith("GET /api/tdah/changes?since=2026-12-13T10"))
        assertEquals(mapOf("item" to mapOf("insert" to 2)), change.counts)
        assertEquals(listOf("Garage", "Semis"), change.titles)
        assertEquals(listOf("Maison"), change.groups)
    }

    @Test
    fun groupsByIdAndName() = runTest {
        relay.reply = 200 to """{"groups":[{"id":"g1","name":"Garage","created_at":"x","updated_at":"x"}]}"""
        val group = api.groups().single()
        assertEquals("GET /api/tdah/groups", relay.seen.single().first)
        assertEquals("Bearer tok", relay.seen.single().second)
        assertEquals("g1" to "Garage", group.id to group.name)
    }

    @Test
    fun aRejectedTokenAndARefusalAreTold() = runTest {
        relay.reply = 401 to "{}"
        assertThrows(TdahApi.TokenRejected::class.java) { kotlinx.coroutines.runBlocking { api.home() } }
        relay.reply = 409 to """{"error_code":"TDAH_UNDO_REFUSED","message":"already undone"}"""
        val refused = assertThrows(TdahApi.Refused::class.java) { kotlinx.coroutines.runBlocking { api.undo("g1") } }
        assertEquals("TDAH_UNDO_REFUSED", refused.code)
    }

    @Test
    fun aPhotoIsStoredAsItsRawBytesAndGivesItsFileRef() = runTest {
        var type: String? = null
        val relay = Interceptor { chain ->
            val request = chain.request()
            type = request.body?.contentType()?.toString()
            assertEquals("POST /api/tdah/photos", "${request.method} ${request.url.encodedPath}")
            assertEquals("Bearer tok", request.header("Authorization"))
            assertEquals(4L, request.body?.contentLength())
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(201).message("x")
                .body("""{"file_ref":"abc.jpg"}""".toResponseBody("application/json".toMediaType())).build()
        }
        val ref = TdahApi("https://relay.test", "tok", transport = relay).storePhoto(byteArrayOf(-1, -40, -1, 0), "image/jpeg")
        assertEquals("abc.jpg", ref)
        assertTrue(type!!.startsWith("image/jpeg"))
    }

    @Test
    fun aRefusedPhotoIsTold() = runTest {
        relay.reply = 400 to """{"error_code":"INVALID_ARGUMENTS","message":"only JPEG, PNG or WebP photos are accepted"}"""
        val refused = assertThrows(TdahApi.Refused::class.java) {
            kotlinx.coroutines.runBlocking { api.storePhoto(byteArrayOf(1), "image/jpeg") }
        }
        assertEquals("INVALID_ARGUMENTS", refused.code)
    }
}
