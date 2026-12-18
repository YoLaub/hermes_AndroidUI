package com.example.hermes.budget.overview

import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The relay's /api/budget routes, against a fake server. */
class BudgetApiTest {
    private class FakeRelay(private val code: Int, private val body: String) : Interceptor {
        var url: String? = null
        var auth: String? = null
        var method: String? = null
        var sent: String? = null
        override fun intercept(chain: Interceptor.Chain): Response {
            url = chain.request().url.toString()
            auth = chain.request().header("Authorization")
            method = chain.request().method
            sent = chain.request().body?.let { okio.Buffer().also(it::writeTo).readUtf8() }
            return Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }
    }

    private val summaryJson = """
        {"month":"2026-11","scope":"checking","balance":258751,"income":250000,"expenses":-91249,"net":158751,
         "internal_transfers":-30000,"transaction_count":5,
         "latest":[{"id":"t1","account_id":"a","date":"2026-11-12","amount":-1999,"label":"Pharmacie",
                    "category_id":null,"kind":"normal","source":"hermes","status":"to_review","review_hint":"Santé ?"}],
         "categories":[{"category_id":"c1","name":"Logement","color":"#2F5FA7","monthly_budget":null,"amount":-85000,
                        "children":[{"category_id":"c2","name":"Loyer","color":"#2F5FA7","monthly_budget":null,
                                     "amount":-85000,"children":[]}]},
                       {"category_id":null,"name":null,"color":null,"monthly_budget":null,"amount":-1999}]}
    """.trimIndent()

    @Test
    fun summarySendsTheTokenAndParsesEveryField() = runTest {
        val relay = FakeRelay(200, summaryJson)
        val summary = BudgetApi("https://relay.test", "tok", relay).summary(Month(2026, 11), Scope.Checking)
        assertEquals("https://relay.test/api/budget/summary?month=2026-11&scope=checking", relay.url)
        assertEquals("Bearer tok", relay.auth)
        assertEquals(258751L, summary.balance)
        assertEquals(-30000L, summary.internalTransfers)
        assertEquals("to_review", summary.latest.single().status)
        assertEquals(null, summary.categories!![1].name)
        assertEquals("Loyer", summary.categories!![0].children.single().name)
        assertEquals(emptyList<CategorySpend>(), summary.categories!![1].children)
    }

    @Test
    fun theSavingsViewParsesItsOwnFields() = runTest {
        val json = """{"month":"2026-11","scope":"savings","balance":521250,"income":1250,"expenses":-10000,"net":-8750,
            "internal_transfers":30000,"transaction_count":3,"latest":[],"deposits":30000,"withdrawals":-10000,
            "interest":1250,"balance_curve":[{"month":"2026-10","balance":500000},{"month":"2026-11","balance":521250}],
            "goals":[{"id":"g1","name":"Vacances","target_amount":150000,"saved_amount":30000,"due_date":"2027-06-30"}]}"""
        val summary = BudgetApi("https://relay.test", "tok", FakeRelay(200, json)).summary(Month(2026, 11), Scope.Savings)
        assertEquals(30000L, summary.deposits)
        assertEquals(521250L, summary.balanceCurve!!.last().balance)
        assertEquals("Vacances", summary.goals!!.single().name)
        assertEquals(null, summary.categories)
    }

    @Test
    fun aRejectedTokenIsItsOwnError() = runTest {
        val result = runCatching { BudgetApi("https://relay.test", "bad", FakeRelay(401, "{}")).summary(Month(2026, 11), Scope.All) }
        assertTrue(result.exceptionOrNull() is BudgetApi.TokenRejected)
    }

    @Test
    fun pendingValidationsAreParsed() = runTest {
        val relay = FakeRelay(200, """{"pending":[{"id":"p1","tool":"budget_reclassify","actor":"hermes",
            "impact":{"rows":12,"from":"2026-11-01","to":"2026-11-30","amount":-1200},"question":"Reclassify?",
            "created_at":"2026-12-02T10:00:00+00:00","expires_at":"2026-12-02T10:30:00+00:00"}]}""")
        val pending = BudgetApi("https://relay.test", "tok", relay).pending().single()
        assertEquals("https://relay.test/api/budget/pending", relay.url)
        assertEquals(12, pending.impact.rows)
    }

    @Test
    fun changesSinceAGivenTime() = runTest {
        val relay = FakeRelay(200, """{"changes":[{"change_group_id":"g1","actor":"hermes",
            "created_at":"2026-12-02T10:00:00+00:00","undone":false,"counts":{"transactions":{"insert":2}},"amount":-300}]}""")
        val changes = BudgetApi("https://relay.test", "tok", relay).changes("2026-12-02T09:59:00+00:00")
        assertTrue(relay.url!!.startsWith("https://relay.test/api/budget/changes?since=2026-12-02T09"))
        assertEquals(2, changes.single().counts["transactions"]!!["insert"])
    }

    @Test
    fun confirmRejectAndUndoArePosts() = runTest {
        val receipt = """{"change_group_id":"g9","rows":12,"summary":"x"}"""
        val relay = FakeRelay(200, receipt)
        val api = BudgetApi("https://relay.test", "tok", relay)
        assertEquals("g9", api.confirm("p1").changeGroupId)
        assertEquals("POST" to "https://relay.test/api/budget/confirmations/p1", relay.method to relay.url)
        api.undo("g9")
        assertEquals("https://relay.test/api/budget/undo/g9", relay.url)
        api.reject("p1")
        assertEquals("https://relay.test/api/budget/pending/p1/reject", relay.url)
    }

    @Test
    fun aRefusedUndoCarriesTheRelayCode() = runTest {
        val relay = FakeRelay(409, """{"error_code":"BUDGET_UNDO_REFUSED","message":"a later change modified it"}""")
        val error = runCatching { BudgetApi("https://relay.test", "tok", relay).undo("g1") }.exceptionOrNull()
        assertEquals("BUDGET_UNDO_REFUSED", (error as BudgetApi.Refused).code)
    }

    @Test
    fun categoriesAreListedCreatedAndPatched() = runTest {
        val relay = FakeRelay(200, """{"categories":[{"id":"c1","name":"Courses","color":"#0E6B68","description":"Supermarché",
            "monthly_budget":40000,"archived":0,"parent_id":"g1"}]}""")
        val api = BudgetApi("https://relay.test", "tok", relay)
        val category = api.categories().single()
        assertEquals("g1", category.parentId)
        assertEquals(40000L, category.monthlyBudget)
        assertEquals(false, category.archived)
        api.createCategory(mapOf("name" to "Santé", "color" to "#2F5FA7", "monthly_budget" to null))
        assertEquals("POST" to "https://relay.test/api/budget/categories", relay.method to relay.url)
        assertTrue(relay.sent!!.contains("\"monthly_budget\":null") && relay.sent!!.contains("Santé"))
        api.updateCategory("c1", mapOf("monthly_budget" to 5000L))
        assertEquals("PATCH" to "https://relay.test/api/budget/categories/c1", relay.method to relay.url)
        assertTrue(relay.sent!!.contains("\"monthly_budget\":5000"))
    }

    @Test
    fun aLargeMergeComesBackAsAValidationToShow() = runTest {
        val relay = FakeRelay(409, """{"error_code":"BUDGET_VALIDATION_REQUIRED","message":"Merge?","confirmation_id":"p7",
            "impact":{"rows":14,"from":"2026-10-01","to":"2026-11-30","amount":-12300},"question":"Merge?"}""")
        val error = runCatching { BudgetApi("https://relay.test", "tok", relay).mergeCategories(listOf("a", "b"), "c") }
            .exceptionOrNull() as BudgetApi.Refused
        assertEquals("BUDGET_VALIDATION_REQUIRED", error.code)
        assertEquals("p7", error.confirmationId)
        assertEquals(14, error.impact!!.rows)
        assertTrue(relay.sent!!.contains("\"source_ids\":[\"a\",\"b\"]") && relay.sent!!.contains("\"target_id\":\"c\""))
    }

    @Test
    fun theForecastIsParsed() = runTest {
        val relay = FakeRelay(200, """{"scope":"checking","today":"2026-11-20","days":30,
            "series":[{"date":"2026-11-20","balance":80000},{"date":"2026-11-21","balance":79700}],
            "end_balance":79700,"low_point":{"date":"2026-11-21","balance":79700},"overdraft":false,
            "daily_variable_spend":300,"upcoming":[{"date":"2026-11-28","label":"Salaire","amount":250000,
            "category_id":null,"recurring_id":"r1"}],"goals":[{"id":"g1","name":"Vacances","target_amount":150000,
            "saved_amount":30000,"due_date":null,"account_id":"a","created_at":"x","updated_at":"x"}]}""")
        val f = BudgetApi("https://relay.test", "tok", relay).forecast(30)
        assertEquals("https://relay.test/api/budget/forecast?days=30&scope=checking", relay.url)
        assertEquals(79700L, f.lowPoint.balance)
        assertEquals("Salaire", f.upcoming.single().label)
        assertEquals("Vacances", f.goals.single().name)
    }

    @Test
    fun transactionsOfACategoryOrOfTheUnclassifiedOnes() = runTest {
        val relay = FakeRelay(200, """{"transactions":[{"id":"t1","date":"2026-11-12","amount":-1999,"label":"Pharmacie"}]}""")
        val api = BudgetApi("https://relay.test", "tok", relay)
        val found = api.transactions(Month(2026, 11), Scope.Checking, TxnFilter.Category("c1"))
        assertEquals("https://relay.test/api/budget/transactions?month=2026-11&scope=checking&limit=500&category=c1", relay.url)
        assertEquals("Pharmacie", found.single().label)
        api.transactions(Month(2026, 11), Scope.All, TxnFilter.Unclassified)
        assertEquals("https://relay.test/api/budget/transactions?month=2026-11&scope=all&limit=500&uncategorized=true", relay.url)
        api.transactions(Month(2026, 11), Scope.All, TxnFilter.All)
        assertEquals("https://relay.test/api/budget/transactions?month=2026-11&scope=all&limit=500", relay.url)
    }

    @Test
    fun classifyingSendsOnlyTheCategory() = runTest {
        val relay = FakeRelay(200, """{"change_group_id":"g1","rows":1,"id":"t1"}""")
        val receipt = BudgetApi("https://relay.test", "tok", relay).classify("t1", "c1")
        assertEquals("https://relay.test/api/budget/transactions/t1/category", relay.url)
        assertEquals("POST", relay.method)
        assertEquals("""{"category_id":"c1"}""", relay.sent)
        assertEquals("g1", receipt.changeGroupId)
    }

    @Test
    fun aCreatedCategoryReturnsItsId() = runTest {
        val relay = FakeRelay(200, """{"change_group_id":"g2","rows":1,"id":"c9"}""")
        assertEquals("c9", BudgetApi("https://relay.test", "tok", relay).createCategory(mapOf("name" to "Santé")).id)
    }

    @Test
    fun markingATransferBetweenOwnAccounts() = runTest {
        val relay = FakeRelay(200, """{"change_group_id":"g3","rows":1,"id":"t1"}""")
        val receipt = BudgetApi("https://relay.test", "tok", relay).markInternalTransfer("t1")
        assertEquals("https://relay.test/api/budget/transactions/t1/internal-transfer", relay.url)
        assertEquals("POST", relay.method)
        assertEquals("g3", receipt.changeGroupId)
    }

    @Test
    fun reviewsAreReadNewestFirstWithTheRelayFiguresAndMarioComments() = runTest {
        val json = """{"reviews":[{"id":"r2","period_start":"2026-11-26","period_end":"2026-12-10","status":"provisional",
            "headline":"Quinzaine calme.","created_at":"2026-12-10T08:00:03.000000+00:00",
            "figures":{"balances":[{"id":"a","name":"Courant","type":"checking","balance":76881}],
                       "income":125000,"expenses":-109259,"net":15741,"to_review":3,"previous_net":null,
                       "forecast":{"days":15,"low_point":{"date":"2026-12-18","balance":-2000},"overdraft":true}},
            "watch":[{"text":"Assurance auto","amount":-3334,"date":null}],
            "todo":[{"text":"Envoyer le relevé du livret","amount":null,"date":null}],
            "upcoming":[{"text":"Taxe foncière","amount":-42000,"date":"2026-12-15"}],"pending":[]}]}"""
        val relay = FakeRelay(200, json)
        val review = BudgetApi("https://relay.test", "tok", relay).reviews(limit = 1).single()
        assertEquals("https://relay.test/api/budget/reviews?limit=1", relay.url)
        assertEquals("r2", review.id)
        assertTrue(review.provisional)
        assertEquals(76881L, review.figures.balances.single().balance)
        assertEquals(null, review.figures.previousNet)
        assertTrue(review.figures.forecast!!.overdraft)
        assertEquals("2026-12-18", review.figures.forecast!!.lowPoint.date)
        assertEquals(-3334L, review.watch.single().amount)
        assertEquals("2026-12-15", review.upcoming.single().date)
        assertEquals(emptyList<ReviewItem>(), review.pending)
    }

    @Test
    fun bankLinksAreListedWithoutSecrets() = runTest {
        val relay = FakeRelay(200, """{"links":[{"id":"l1","aspsp":"BoursoBank","account_id":"a1",
            "valid_until":"2027-06-16T09:00:00+00:00","status":"active","last_fetch_at":"2026-12-18T18:00:00+00:00",
            "last_error":null,"balance_gap":-750}]}""")
        val link = BudgetApi("https://relay.test", "tok", relay).bankLinks().single()
        assertEquals("https://relay.test/api/budget/bank/links", relay.url)
        assertEquals("BoursoBank", link.aspsp)
        assertEquals("2027-06-16", link.validUntil.take(10))
        assertEquals(false, link.expired)
        assertEquals(-750L, link.balanceGap)
    }

    @Test
    fun banksAreTheFrenchOnesTheRelayKnows() = runTest {
        val relay = FakeRelay(200, """{"banks":[{"name":"BoursoBank","max_days":180}]}""")
        assertEquals(listOf("BoursoBank"), BudgetApi("https://relay.test", "tok", relay).banks())
        assertEquals("https://relay.test/api/budget/bank/banks", relay.url)
    }

    @Test
    fun startingALinkGivesTheBankPage() = runTest {
        val relay = FakeRelay(200, """{"auth_url":"https://auth.enablebanking.com/ais/start?sessionid=x"}""")
        val url = BudgetApi("https://relay.test", "tok", relay).startBankLink("BoursoBank")
        assertEquals("https://auth.enablebanking.com/ais/start?sessionid=x", url)
        assertEquals("POST", relay.method)
        assertEquals("""{"aspsp":"BoursoBank"}""", relay.sent)
    }

    @Test
    fun unlinkDeletesTheLink() = runTest {
        val relay = FakeRelay(200, """{"ok":true}""")
        BudgetApi("https://relay.test", "tok", relay).unlinkBank("l1")
        assertEquals("DELETE", relay.method)
        assertEquals("https://relay.test/api/budget/bank/links/l1", relay.url)
    }

    @Test
    fun anUnconfiguredBankIsRefusedWithItsCode() = runTest {
        val relay = FakeRelay(503, """{"error_code":"BANK_UNAVAILABLE","message":"not configured"}""")
        val error = runCatching { BudgetApi("https://relay.test", "tok", relay).banks() }.exceptionOrNull()
        assertEquals("BANK_UNAVAILABLE", (error as BudgetApi.Refused).code)
    }
}
