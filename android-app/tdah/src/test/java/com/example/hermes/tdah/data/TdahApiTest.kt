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
    fun anItemCarriesItsChosenReminderTimeWhenTheRelayGivesOne() = runTest {
        relay.reply = 200 to """{"items":[{"id":"i1","kind":"task","title":"Appeler","state":"open",
            "remind_at":"2026-12-17T15:00"},{"id":"i2","kind":"task","title":"Lire","state":"open","remind_at":null},
            {"id":"i3","kind":"task","title":"Ranger","state":"open"}]}"""
        val items = api.items(state = "open")
        assertEquals("2026-12-17T15:00", items[0].remindAt)
        assertNull(items[1].remindAt)
        assertNull(items[2].remindAt)
    }

    @Test
    fun theNextActionItemCarriesItsChosenReminderTime() = runTest {
        relay.reply = 200 to """{"next_action":{"id":"n1","kind":"item","reason":"r","chosen_by":"agent",
            "item":{"id":"i1","kind":"task","title":"Appeler","state":"open","remind_at":"2026-12-17T15:00"}}}"""
        assertEquals("2026-12-17T15:00", api.home().nextAction!!.item!!.remindAt)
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

    /** Copied from the relay's own tdah_list_projects output (ids shortened), plus one field it may add later. */
    private val projectsJson = """{"projects":[
        {"id":"p1","title":"Lettre au bailleur","kind":"digital","state":"exploring","outcome":"Une lettre prête",
         "limits":"Pas d envoi","interest":"","benefits":"","constraints":"","unknowns":"","first_action":"",
         "created_at":"2026-12-16T09:46:39.095325+00:00","updated_at":"2026-12-16T09:46:39.095325+00:00",
         "steps":[],"steps_total":0,"steps_done":0,"missions":[
          {"id":"m1","project_id":"p1","goal":"Rédiger la lettre","limits":"Brouillon seulement","status":"blocked",
           "status_reason":"Autorisation manquante : document.write","result":null,"result_verified":false,
           "created_at":"2026-12-16T09:46:39.096168+00:00","updated_at":"2026-12-16T09:46:39.096795+00:00",
           "authorisations":[{"id":"a1","mission_id":"m1","capability":"document.write",
             "scope":"{\"folder\": \"lettres\"}","granted_at":"2026-12-16T09:46:43.044568+00:00",
             "revoked_at":null,"created_at":"2026-12-16T09:46:43.044719+00:00",
             "updated_at":"2026-12-16T09:46:43.044719+00:00","valid":true}],
           "has_document":true,"someday":"ignored"}]},
        {"id":"p2","title":"Bureau","kind":"real_world","state":"planned","outcome":"","limits":"","interest":"",
         "benefits":"","constraints":"","unknowns":"","first_action":"",
         "created_at":"2026-12-16T09:46:39.097293+00:00","updated_at":"2026-12-16T09:46:39.097293+00:00",
         "steps":[{"id":"s1","project_id":"p2","position":0,"title":"Vider","state":"done",
           "created_at":"2026-12-16T09:46:39.097293+00:00","updated_at":"2026-12-16T09:46:39.097293+00:00"},
          {"id":"s2","project_id":"p2","position":1,"title":"Trier","state":"todo",
           "created_at":"2026-12-16T09:46:39.097293+00:00","updated_at":"2026-12-16T09:46:39.097293+00:00"}],
         "steps_total":2,"steps_done":1,"missions":[]},
        {"id":"p3","title":"Jardin","kind":"idea","state":"exploring","outcome":"","limits":"","interest":"Calme",
         "benefits":"De l air","constraints":"Peu de place","unknowns":"Le sol","first_action":"Lister les plantes",
         "created_at":"2026-12-16T09:46:39.097898+00:00","updated_at":"2026-12-16T09:46:39.097898+00:00",
         "steps":[],"steps_total":0,"steps_done":0,"missions":[],"mind_map":{}}]}"""

    @Test
    fun projectsReadEveryProjectWithItsStepsAndMissions() = runTest {
        relay.reply = 200 to projectsJson
        val projects = api.projects()
        assertEquals("GET /api/tdah/projects", relay.seen.single().first)
        assertEquals("Bearer tok", relay.seen.single().second)
        assertEquals(listOf("p1", "p2", "p3"), projects.map { it.id })

        val letter = projects[0]
        assertEquals("Lettre au bailleur", letter.title)
        assertEquals("digital", letter.kind)
        assertEquals("exploring", letter.state)
        assertEquals("Une lettre prête", letter.outcome)
        assertEquals("Pas d envoi", letter.limits)
        val mission = letter.missions.single()
        assertEquals("m1", mission.id)
        assertEquals("p1", mission.projectId)
        assertEquals("Rédiger la lettre", mission.goal)
        assertEquals("Brouillon seulement", mission.limits)
        assertEquals("blocked", mission.status)
        assertEquals("Autorisation manquante : document.write", mission.statusReason)
        assertNull(mission.result)
        assertEquals(false, mission.resultVerified)
        assertEquals(true, mission.hasDocument)
        val grant = mission.authorisations.single()
        assertEquals("document.write", grant.capability)
        assertEquals("{\"folder\": \"lettres\"}", grant.scope)
        assertEquals("2026-12-16T09:46:43.044568+00:00", grant.grantedAt)
        assertNull(grant.revokedAt)
        assertTrue(grant.valid)

        val office = projects[1]
        assertEquals("real_world", office.kind)
        assertEquals("planned", office.state)
        assertEquals(2, office.stepsTotal)
        assertEquals(1, office.stepsDone)
        assertEquals(listOf("Vider" to "done", "Trier" to "todo"), office.steps.map { it.title to it.state })
        assertEquals(listOf(0, 1), office.steps.map { it.position })

        val garden = projects[2]
        assertEquals("Calme", garden.interest)
        assertEquals("De l air", garden.benefits)
        assertEquals("Peu de place", garden.constraints)
        assertEquals("Le sol", garden.unknowns)
        assertEquals("Lister les plantes", garden.firstAction)
    }

    @Test
    fun aVerifiedMissionWithAResultIsRead() = runTest {
        relay.reply = 200 to """{"projects":[{"id":"p1","title":"Lettre","kind":"digital","state":"delegated",
            "steps":[],"steps_total":0,"steps_done":0,"missions":[{"id":"m1","project_id":"p1","goal":"Rédiger",
            "status":"done","status_reason":"Prête","result":"La lettre est écrite","result_verified":true,
            "authorisations":[],"has_document":true}]}]}"""
        val mission = api.projects().single().missions.single()
        assertEquals("La lettre est écrite", mission.result)
        assertTrue(mission.resultVerified)
    }

    // ── Project / mission detail (issue #76) ──────────────────────────────────

    /** The relay's tdah_get_mission shape: authorisations each valid or not, the document, every pending action. */
    private val missionJson = """{"mission":{"id":"m1","project_id":"p1","goal":"Rédiger la lettre",
        "limits":"Brouillon seulement","status":"needs_decision","status_reason":"Envoyer dépasse mes limites",
        "result":null,"result_verified":false,"created_at":"t","updated_at":"t",
        "authorisations":[{"id":"a1","mission_id":"m1","capability":"document.write","scope":"{}",
          "granted_at":"t","revoked_at":"t2","created_at":"t","updated_at":"t","valid":false}],
        "document":{"id":"d1","mission_id":"m1","content":"# Lettre\n\nMadame, Monsieur,","created_at":"t",
          "updated_at":"t"},
        "pending_actions":[{"id":"c1","mission_id":"m1","tool":"tdah_create_item","actor":"agent",
          "arguments":{"mission_id":"m1","kind":"task","title":"Envoyer"},"reason":"Envoyer dépasse mes limites",
          "status":"open","created_at":"t","expires_at":"2026-12-23T10:00:00+00:00","decided_at":null,
          "change_group_id":"g0"},
          {"id":"c0","mission_id":"m1","tool":"tdah_write_mission_document","actor":"agent","arguments":{},
          "reason":"Réécrire","status":"expired","created_at":"t","expires_at":"t","decided_at":null,
          "change_group_id":"g9"}]}}"""

    @Test
    fun aMissionIsReadWithItsDocumentAndItsPendingActions() = runTest {
        relay.reply = 200 to missionJson
        val mission = api.mission("m1")
        assertEquals("GET /api/tdah/missions/m1", relay.seen.single().first)
        assertEquals("Bearer tok", relay.seen.single().second)
        assertEquals("Rédiger la lettre", mission.goal)
        assertEquals(false, mission.authorisations.single().valid)
        assertEquals("# Lettre\n\nMadame, Monsieur,", mission.document!!.content)
        assertEquals(listOf("c1" to "open", "c0" to "expired"), mission.pendingActions.map { it.id to it.status })
        assertEquals("tdah_create_item", mission.pendingActions[0].tool)
        assertEquals("Envoyer dépasse mes limites", mission.pendingActions[0].reason)
        assertEquals("Envoyer", mission.pendingActions[0].proposedTitle)
    }

    @Test
    fun aMissionWithoutDocumentHasNone() = runTest {
        relay.reply = 200 to """{"mission":{"id":"m1","goal":"G","status":"todo","authorisations":[],
            "document":null,"pending_actions":[]}}"""
        assertNull(api.mission("m1").document)
    }

    @Test
    fun aProjectIsReadAlone() = runTest {
        relay.reply = 200 to """{"project":{"id":"p1","title":"Lettre","kind":"digital","state":"delegated",
            "outcome":"Une lettre","limits":"Pas d envoi","steps":[],"steps_total":0,"steps_done":0,
            "missions":[{"id":"m1","project_id":"p1","goal":"Rédiger","status":"running","authorisations":[],
            "has_document":false}]}}"""
        val project = api.project("p1")
        assertEquals("GET /api/tdah/projects/p1", relay.seen.single().first)
        assertEquals("Une lettre", project.outcome)
        assertEquals("Rédiger", project.missions.single().goal)
    }

    @Test
    fun grantingSendsTheCapabilityAndReadsTheReceipt() = runTest {
        relay.reply = 200 to """{"change_group_id":"g1","rows":2,"summary":"authorisation granted","id":"a2",
            "authorisation":{"id":"a2","mission_id":"m1","capability":"items.write","scope":"{}","granted_at":"t",
            "revoked_at":null,"valid":true}}"""
        val receipt = api.grant("m1", "items.write")
        val (call, auth, body) = relay.seen.single()
        assertEquals("POST /api/tdah/missions/m1/authorisations", call)
        assertEquals("Bearer tok", auth)
        assertEquals("""{"capability":"items.write"}""", body)
        assertEquals("g1", receipt.changeGroupId)
    }

    @Test
    fun grantingWhatIsAlreadyGrantedHasNoChangeToUndo() = runTest {
        relay.reply = 200 to """{"change_group_id":null,"rows":0,"summary":"already granted","id":"a2",
            "authorisation":{"id":"a2","capability":"items.write","valid":true}}"""
        assertNull(api.grant("m1", "items.write").changeGroupId)
    }

    @Test
    fun revokingDeletesTheAuthorisationById() = runTest {
        relay.reply = 200 to """{"change_group_id":"g2","rows":1,"summary":"authorisation revoked","id":"a1",
            "authorisation":{"id":"a1","capability":"document.write","revoked_at":"t","valid":false}}"""
        assertEquals("g2", api.revoke("m1", "a1").changeGroupId)
        assertEquals("DELETE /api/tdah/missions/m1/authorisations/a1", relay.seen.single().first)
        assertEquals("Bearer tok", relay.seen.single().second)
    }

    @Test
    fun verifyingSendsOnlyVerified() = runTest {
        relay.reply = 200 to """{"change_group_id":"g3","rows":1,"summary":"result verified","id":"m1"}"""
        assertEquals("g3", api.verify("m1", true).changeGroupId)
        val (call, _, body) = relay.seen.single()
        assertEquals("POST /api/tdah/missions/m1/verify", call)
        assertEquals("""{"verified":true}""", body)
        api.verify("m1", false)
        assertEquals("""{"verified":false}""", relay.seen.last().third)
    }

    @Test
    fun theOpenPendingActionsAreListedWithTheirItemTitle() = runTest {
        relay.reply = 200 to """{"pending":[{"id":"c1","mission_id":"m1","tool":"tdah_update_item","actor":"agent",
            "arguments":{"id":"i1","state":"done","mission_id":"m1"},"reason":"Fermer la tâche","status":"open",
            "created_at":"t","expires_at":"t2","decided_at":null,"change_group_id":"g0","item_title":"Garage"}]}"""
        val pending = api.pending().single()
        assertEquals("GET /api/tdah/pending", relay.seen.single().first)
        assertEquals("Bearer tok", relay.seen.single().second)
        assertEquals("m1", pending.missionId)
        assertEquals("Garage", pending.itemTitle)
        assertEquals("Fermer la tâche", pending.reason)
    }

    @Test
    fun confirmingRunsTheFrozenActionAndGivesItsReceipt() = runTest {
        relay.reply = 200 to """{"change_group_id":"g4","rows":2,"summary":"item created","id":"i9",
            "confirmation_id":"c1"}"""
        assertEquals("g4", api.confirm("c1").changeGroupId)
        assertEquals("POST /api/tdah/confirmations/c1", relay.seen.single().first)
        assertEquals("Bearer tok", relay.seen.single().second)
    }

    @Test
    fun rejectingClosesThePendingAction() = runTest {
        relay.reply = 200 to """{"rejected":"c1"}"""
        api.reject("c1")
        assertEquals("POST /api/tdah/pending/c1/reject", relay.seen.single().first)
        assertEquals("Bearer tok", relay.seen.single().second)
    }

    @Test
    fun aRefusalKeepsTheRelaysMessage() = runTest {
        relay.reply = 404 to """{"error_code":"TDAH_NOT_FOUND",
            "message":"confirmation unknown, already used, rejected or expired"}"""
        val refused = assertThrows(TdahApi.Refused::class.java) { kotlinx.coroutines.runBlocking { api.confirm("c1") } }
        assertEquals("TDAH_NOT_FOUND", refused.code)
        assertEquals("confirmation unknown, already used, rejected or expired", refused.reason)
        relay.reply = 403 to """{"error_code":"TDAH_NOT_AUTHORISED","message":"no","capability":"items.write"}"""
        val denied = assertThrows(TdahApi.Refused::class.java) { kotlinx.coroutines.runBlocking { api.grant("m1", "x") } }
        assertEquals("TDAH_NOT_AUTHORISED", denied.code)
    }

    // ── Appointments (issue #73, spec §5.4) ──────────────────────────────────

    @Test
    fun anAppointmentProposalCarriesItsEventAndOutcome() = runTest {
        relay.reply = 200 to """{"mission":{"id":"m1","goal":"G","status":"needs_decision","authorisations":[],
            "pending_actions":[{"id":"c1","mission_id":"m1","tool":"calendar_create","actor":"agent",
            "arguments":{"mission_id":"m1","title":"Contrôle technique","start":"2026-12-17T09:00",
            "end":"2026-12-17T10:00"},"reason":"Je l’ajoute ?","status":"open","outcome":null,
            "event":{"title":"Contrôle technique","start":"2026-12-17T09:00","end":"2026-12-17T10:00","location":null}},
            {"id":"c0","mission_id":"m1","tool":"calendar_create","arguments":{},"reason":"r","status":"confirmed",
            "outcome":"created","event":{"title":"Dentiste","start":"2026-12-18T14:30","end":"2026-12-18T15:00",
            "location":"Cabinet"}},
            {"id":"c2","mission_id":"m1","tool":"tdah_create_item","arguments":{},"reason":"r","event":null}]}}"""
        val (open, created, other) = api.mission("m1").pendingActions
        assertEquals(CalendarEvent("Contrôle technique", "2026-12-17T09:00", "2026-12-17T10:00", null), open.event)
        assertNull(open.outcome)
        assertEquals("created", created.outcome)
        assertEquals("Cabinet", created.event!!.location)
        assertNull(other.event)
    }

    @Test
    fun claimingAnAppointmentGivesBackTheFrozenEvent() = runTest {
        relay.reply = 200 to """{"change_group_id":"g5","rows":1,"summary":"appointment handed to the phone",
            "confirmation_id":"c1","mission_id":"m1","tool":"calendar_create",
            "event":{"title":"Contrôle technique","start":"2026-12-17T09:00","end":"2026-12-17T10:00","location":"Garage"}}"""
        val event = api.claimAppointment("c1")
        val (call, auth, body) = relay.seen.single()
        assertEquals("POST /api/tdah/confirmations/c1", call)
        assertEquals("Bearer tok", auth)
        assertEquals("", body)
        assertEquals(CalendarEvent("Contrôle technique", "2026-12-17T09:00", "2026-12-17T10:00", "Garage"), event)
    }

    @Test
    fun aClaimThatIsNotAnAppointmentIsRefusedRatherThanWritten() = runTest {
        relay.reply = 200 to """{"change_group_id":"g4","rows":2,"summary":"item created","confirmation_id":"c1"}"""
        assertThrows(java.io.IOException::class.java) { kotlinx.coroutines.runBlocking { api.claimAppointment("c1") } }
    }

    @Test
    fun theOutcomeIsReportedWithADetailOnlyWhenGiven() = runTest {
        relay.reply = 200 to """{"change_group_id":"g6","rows":1,"summary":"appointment created","outcome":"created"}"""
        api.reportAppointment("c1", "created")
        assertEquals("POST /api/tdah/calendar/c1/outcome", relay.seen.last().first)
        assertEquals("Bearer tok", relay.seen.last().second)
        assertEquals("""{"outcome":"created"}""", relay.seen.last().third)
        api.reportAppointment("c1", "failed", "Aucun calendrier modifiable sur ce téléphone")
        assertEquals("""{"outcome":"failed","detail":"Aucun calendrier modifiable sur ce téléphone"}""", relay.seen.last().third)
    }

    @Test
    fun aCancelIsReportedWithNoBody() = runTest {
        relay.reply = 200 to """{"change_group_id":"g7","rows":1,"summary":"appointment cancelled","outcome":"cancelled"}"""
        api.reportAppointmentCancelled("c1")
        val (call, auth, body) = relay.seen.single()
        assertEquals("POST /api/tdah/calendar/c1/cancelled", call)
        assertEquals("Bearer tok", auth)
        assertEquals("", body)
    }

    @Test
    fun anItemReadsItsDurationAndWhenItLastChanged() = runTest {
        relay.reply = 200 to """{"items":[{"id":"i1","kind":"task","title":"Mutuelle","duration_min":5,
            "updated_at":"2026-12-17T08:00:00.000000+00:00"},{"id":"i2","kind":"task","title":"Plombier",
            "duration_min":null},{"id":"i3","kind":"task","title":"Ancien relais"}]}"""
        val (timed, unset, older) = api.items()
        assertEquals(5, timed.durationMin)
        assertEquals("2026-12-17T08:00:00.000000+00:00", timed.updatedAt)
        assertNull(unset.durationMin)
        assertNull("a relay without the key: no duration", older.durationMin)
        assertNull(older.updatedAt)
    }

    @Test
    fun theNextActionReadsItsAlternativesEachWithItsReason() = runTest {
        relay.reply = 200 to """{"next_action":{"id":"n1","kind":"item","reason":"Le plus proche","chosen_by":"agent",
            "item":{"id":"i1","kind":"task","title":"Mutuelle"},
            "alternatives":[{"item":{"id":"i2","kind":"task","title":"Dentiste"},"reason":"Un seul appel"}]}}"""
        val alternative = api.home().nextAction!!.alternatives.single()
        assertEquals("Dentiste", alternative.item.title)
        assertEquals("Un seul appel", alternative.reason)
    }

    @Test
    fun aNextActionWithoutTheKeyHasNoAlternatives() = runTest {
        relay.reply = 200 to """{"next_action":{"id":"n1","kind":"item","reason":"r","chosen_by":"agent"}}"""
        assertEquals(emptyList<Alternative>(), api.home().nextAction!!.alternatives)
    }

    @Test
    fun choosingAnAlternativeNamesItsItem() = runTest {
        relay.reply = 200 to """{"change_group_id":"g7","rows":1}"""
        assertEquals("g7", api.chooseNext("i2").changeGroupId)
        val (call, _, body) = relay.seen.single()
        assertEquals("POST /api/tdah/next-action/choose", call)
        assertEquals("""{"item_id":"i2"}""", body)
    }

    @Test
    fun aDayChosenSetsTheItemsDate() = runTest {
        relay.reply = 200 to """{"change_group_id":"g8","rows":1}"""
        assertEquals("g8", api.setDue("i1", "2026-12-21").changeGroupId)
        val (call, _, body) = relay.seen.single()
        assertEquals("POST /api/tdah/items/i1/due", call)
        assertEquals("""{"due_at":"2026-12-21"}""", body)
    }

    @Test
    fun aKeptGestureCarriesTheItemAsRead() = runTest {
        relay.reply = 200 to """{"change_group_id":"g9","rows":1}"""
        api.setState("i1", "done", reason = null, expectedUpdatedAt = "2026-12-17T08:00:00+00:00")
        assertEquals("""{"state":"done","expected_updated_at":"2026-12-17T08:00:00+00:00"}""", relay.seen.single().third)
    }

    @Test
    fun anItemChangedSinceItWasReadIsToldApart() = runTest {
        relay.reply = 409 to """{"error_code":"INVALID_ARGUMENTS","changed":true,"message":"item changed"}"""
        val error = assertThrows(TdahApi.Changed::class.java) {
            kotlinx.coroutines.runBlocking { api.setState("i1", "done", null, expectedUpdatedAt = "x") }
        }
        assertEquals("INVALID_ARGUMENTS", error.code)
    }

    @Test
    fun anOtherRefusalIsNotAChange() = runTest {
        relay.reply = 400 to """{"error_code":"INVALID_ARGUMENTS","message":"bad state"}"""
        val error = assertThrows(TdahApi.Refused::class.java) {
            kotlinx.coroutines.runBlocking { api.setState("i1", "done", null) }
        }
        assertTrue(error !is TdahApi.Changed)
    }

    @Test
    fun capturesAreReadByStatus() = runTest {
        relay.reply = 200 to """{"captures":[{"id":"c1","status":"new","raw_text":"x","source":"text",
            "created_at":"2026-12-17T08:00:00+00:00"}]}"""
        val capture = api.captures(status = "new").single()
        assertEquals("GET /api/tdah/captures?status=new", relay.seen.single().first)
        assertEquals("2026-12-17T08:00:00+00:00", capture.createdAt)
        assertEquals("new", capture.status)
    }

    @Test
    fun aMalformedAlternativeIsSkippedNotTheWholeHome() = runTest {
        relay.reply = 200 to """{"next_action":{"id":"n1","kind":"item","reason":"r","chosen_by":"agent",
            "item":{"id":"i1","kind":"task","title":"Mutuelle"},
            "alternatives":[{"reason":"sans élément"},{"item":{"id":"i2","kind":"task","title":"Dentiste"},"reason":"Un appel"},
            "texte",{"item":{"id":"i3"},"reason":"sans titre"}]},"to_triage":1}"""
        val home = api.home()
        assertEquals(listOf("Dentiste"), home.nextAction!!.alternatives.map { it.item.title })
        assertEquals(1, home.toTriage)
    }

    @Test
    fun nullAlternativesAreNone() = runTest {
        relay.reply = 200 to """{"next_action":{"id":"n1","kind":"item","reason":"r","chosen_by":"agent","alternatives":null}}"""
        assertEquals(emptyList<Alternative>(), api.home().nextAction!!.alternatives)
    }

    // ── Mind map of an idea (issue #105, spec §12.5) ─────────────────────────

    @Test
    fun theMapIsReadWithItsFiveBranchesAndTheirNodes() = runTest {
        relay.reply = 200 to """{"project_id":"p1","title":"App de jardinage","count":2,"max":30,"branches":[
            {"branch":"interest","label":"Intérêt","nodes":[]},
            {"branch":"benefits","label":"Bénéfices","nodes":[]},
            {"branch":"constraints","label":"Contraintes","nodes":[]},
            {"branch":"unknowns","label":"Inconnues","nodes":[{"id":"n1","label":"Photos ?","children":[
                {"id":"n2","label":"Lesquelles ?","children":[]}]}]},
            {"branch":"first_action","label":"Première action","nodes":[]}]}"""
        val map = api.ideaMap("p1")
        assertEquals("GET /api/tdah/projects/p1/map", relay.seen.single().first)
        assertEquals("Bearer tok", relay.seen.single().second)
        assertEquals("p1", map.projectId)
        assertEquals("App de jardinage", map.title)
        assertEquals(2, map.count)
        assertEquals(30, map.max)
        assertEquals(listOf("interest", "benefits", "constraints", "unknowns", "first_action"), map.branches.map { it.branch })
        val photos = map.branches[3].nodes.single()
        assertEquals("Photos ?", photos.label)
        assertEquals("Lesquelles ?", photos.children.single().label)
    }

    @Test
    fun aNodeIsAddedUnderABranchWithOnlyTheContractKeys() = runTest {
        relay.reply = 200 to """{"node_id":"n3","change_group_id":"g1"}"""
        val added = api.addIdeaNode("p1", "unknowns", parentId = null, label = "Quel budget ?")
        assertEquals("POST /api/tdah/projects/p1/map/nodes", relay.seen.single().first)
        assertEquals("""{"branch":"unknowns","label":"Quel budget ?"}""", relay.seen.single().third)
        assertEquals("n3", added.nodeId)
        assertEquals("g1", added.changeGroupId)
    }

    @Test
    fun aSubNodeNamesItsParent() = runTest {
        relay.reply = 200 to """{"node_id":"n4","change_group_id":"g2"}"""
        api.addIdeaNode("p1", "unknowns", parentId = "n1", label = "Combien ?")
        assertEquals("""{"branch":"unknowns","parent_id":"n1","label":"Combien ?"}""", relay.seen.single().third)
    }

    @Test
    fun aNodeIsRenamedAndRemovedByItsId() = runTest {
        relay.reply = 200 to """{"change_group_id":"g5"}"""
        assertEquals("g5", api.renameIdeaNode("n1", "Des photos ?").changeGroupId)
        assertEquals("PATCH /api/tdah/map/nodes/n1", relay.seen.last().first)
        assertEquals("""{"label":"Des photos ?"}""", relay.seen.last().third)
        assertEquals("g5", api.removeIdeaNode("n1").changeGroupId)
        assertEquals("DELETE /api/tdah/map/nodes/n1", relay.seen.last().first)
        assertEquals("Bearer tok", relay.seen.last().second)
    }

    @Test
    fun aRefusalCarriesTheRelaysReasonKeyWhenGiven() = runTest {
        relay.reply = 400 to """{"error_code":"INVALID_ARGUMENTS","reason":"map_full","message":"30 nodes at most"}"""
        val full = assertThrows(TdahApi.Refused::class.java) {
            kotlinx.coroutines.runBlocking { api.addIdeaNode("p1", "interest", null, "x") }
        }
        assertEquals("INVALID_ARGUMENTS", full.code)
        assertEquals("map_full", full.refusalReason)
        assertEquals("30 nodes at most", full.reason)
        relay.reply = 404 to """{"error_code":"TDAH_NOT_FOUND","message":"no node"}"""
        val gone = assertThrows(TdahApi.Refused::class.java) { kotlinx.coroutines.runBlocking { api.removeIdeaNode("n9") } }
        assertNull(gone.refusalReason)
    }
}
