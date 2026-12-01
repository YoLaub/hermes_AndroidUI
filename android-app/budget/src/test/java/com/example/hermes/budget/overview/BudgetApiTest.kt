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
        override fun intercept(chain: Interceptor.Chain): Response {
            url = chain.request().url.toString()
            auth = chain.request().header("Authorization")
            return Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }
    }

    private val summaryJson = """
        {"month":"2026-11","scope":"checking","balance":258751,"income":250000,"expenses":-91249,"net":158751,
         "internal_transfers":-30000,"transaction_count":5,
         "latest":[{"id":"t1","account_id":"a","date":"2026-11-12","amount":-1999,"label":"Pharmacie",
                    "category_id":null,"kind":"normal","source":"hermes","status":"to_review","review_hint":"Santé ?"}],
         "categories":[{"category_id":"c1","name":"Logement","color":"#2F5FA7","monthly_budget":null,"amount":-85000},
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
}
