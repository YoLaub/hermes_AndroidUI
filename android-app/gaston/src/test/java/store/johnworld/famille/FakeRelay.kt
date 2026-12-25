package store.johnworld.famille

import java.io.IOException
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import store.johnworld.famille.relay.GastonApi

/** Answers with bodies recorded from a real relay (src/test/resources/relay). */
class FakeRelay : Interceptor {
    val asked = mutableListOf<Request>()
    var offline = false
    /** What the parent does while a call is on its way. */
    var meanwhile: ((Request) -> Unit)? = null
    private val answers = mutableMapOf("GET /inventory" to (200 to recorded("inventory")))

    fun on(call: String, fixture: String? = null, code: Int = 200) {
        answers[call] = code to (fixture?.let(::recorded) ?: "")
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        asked += request
        meanwhile?.invoke(request)
        if (offline) throw IOException("offline")
        val path = request.url.encodedPath.removePrefix("/api/gaston")
        val (code, body) = answers["${request.method} $path"] ?: (404 to """{"detail": "not found"}""")
        return Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }

    fun calls(method: String) = asked.filter { it.method == method }.map { it.url.encodedPath.removePrefix("/api/gaston") }

    fun api(token: String) = GastonApi("https://relay.test", token, OkHttpClient.Builder().addInterceptor(this).build())

    companion object {
        fun recorded(name: String): String = FakeRelay::class.java.getResource("/relay/$name.json")!!.readText()

        fun bodyOf(request: Request): String = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
    }
}
