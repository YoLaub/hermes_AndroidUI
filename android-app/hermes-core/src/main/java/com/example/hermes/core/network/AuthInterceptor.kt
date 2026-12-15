package com.example.hermes.core.network

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.util.concurrent.ConcurrentHashMap

class AuthInterceptor : Interceptor {

    @Volatile
    var sessionCookie: String? = null
        set(value) {
            // Servers sign the profile cookie against the login session: a new session voids them.
            if (value != field) signedProfiles.clear()
            field = value
        }

    /** The profile's plain name, as the UI shows it. */
    @Volatile
    var activeProfile: String? = null

    var onSessionCookieUpdated: ((String?) -> Unit)? = null
    var onProfileCookieUpdated: ((String) -> Unit)? = null

    /** Profile name to the cookie value the server gave for it ("name.<hmac>" or, on older servers, "name"). */
    private val signedProfiles = ConcurrentHashMap<String, String>()
    private val fetchLock = Any()

    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()
        val target = (originalRequest.tag(RequestProfile::class.java)?.name ?: activeProfile)?.let(::profileName)
        if (target != null && sessionCookie != null && !signedProfiles.containsKey(target) && !isProfileSwitch(originalRequest)) {
            // The first screens fire several calls at once: only one of them asks, the others wait for its answer.
            synchronized(fetchLock) {
                if (!signedProfiles.containsKey(target)) fetchProfileCookie(chain, originalRequest, target)
            }
        }

        val response = chain.proceed(withCookies(originalRequest, target?.let { signedProfiles[it] ?: it }))
        readSetCookies(response, updatesActiveProfile = originalRequest.tag(RequestProfile::class.java) == null)
        return response
    }

    /** Servers from WebUI v0.52 ignore an unsigned profile cookie: ask for the signed one once per profile. */
    private fun fetchProfileCookie(chain: Interceptor.Chain, original: Request, profile: String) {
        val body = """{"name":"$profile"}""".toRequestBody("application/json; charset=utf-8".toMediaType())
        val switch = Request.Builder().url(original.url.newBuilder().encodedPath(apiPrefix(original) + SWITCH_PATH).query(null).build())
            .post(body).build()
        runCatching {
            chain.proceed(withCookies(switch, profile)).use { readSetCookies(it, updatesActiveProfile = false) }
        }
    }

    private fun withCookies(request: Request, profileCookie: String?): Request {
        val cookieParts = mutableListOf<String>()
        sessionCookie?.let { cookieParts.add("hermes_session=$it") }
        profileCookie?.let { cookieParts.add("hermes_profile=$it") }
        if (cookieParts.isEmpty()) return request
        return request.newBuilder().header("Cookie", cookieParts.joinToString("; ")).build()
    }

    private fun readSetCookies(response: Response, updatesActiveProfile: Boolean) {
        for (header in response.headers("Set-Cookie")) {
            if (header.contains("hermes_session=")) {
                val value = header.substringAfter("hermes_session=").substringBefore(";")
                if (value.isNotEmpty()) {
                    sessionCookie = value
                    onSessionCookieUpdated?.invoke(value)
                } else if (header.contains("Max-Age=0")) {
                    sessionCookie = null
                    onSessionCookieUpdated?.invoke(null)
                }
            }
        }
        for (header in response.headers("Set-Cookie")) {
            if (header.contains("hermes_profile=")) {
                val value = header.substringAfter("hermes_profile=").substringBefore(";")
                if (value.isEmpty()) continue
                val name = profileName(value)
                signedProfiles[name] = value
                if (updatesActiveProfile) {
                    activeProfile = name
                    onProfileCookieUpdated?.invoke(name)
                }
            }
        }
    }

    private fun isProfileSwitch(request: Request) = request.url.encodedPath.endsWith(SWITCH_PATH)

    /** Keeps a server mounted under a sub-path ("https://host/hermes/api/...") working. */
    private fun apiPrefix(request: Request) = request.url.encodedPath.substringBefore("/api/", missingDelimiterValue = "")

    private companion object {
        const val SWITCH_PATH = "/api/profile/switch"
        val SIGNATURE = Regex("\\.[0-9a-f]{64}$")

        fun profileName(cookieValue: String) = cookieValue.replace(SIGNATURE, "")
    }
}
