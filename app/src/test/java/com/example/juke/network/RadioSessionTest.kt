package com.example.juke.network

import android.content.SharedPreferences
import com.example.juke.network.JukesApi.Session
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class RadioSessionTest {
    private val data = mutableMapOf<String, Any>("token" to "old", "session" to "CONNECTED", "personalised" to true)
    private var cleared = false

    private inline fun <reified T> stub(crossinline method: (Any, String, Array<out Any?>) -> Any?) =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { obj, m, args ->
            method(obj, m.name, args ?: emptyArray())
        } as T

    private val editor = stub<SharedPreferences.Editor> { obj, name, args ->
        when (name) {
            "putString", "putBoolean" -> data[args[0] as String] = args[1]!!
            "remove" -> data.remove(args[0])
        }
        obj
    }
    private val prefs = stub<SharedPreferences> { _, name, args ->
        if (name == "edit") editor else data[args[0]] ?: args[1]
    }

    @Before fun setup() {
        JukesApi.restoreRadio(prefs)
        JukesApi.clearRadioBrowser = { cleared = true }
    }

    @After fun reset() {
        data.clear()
        JukesApi.restoreRadio(prefs)
        JukesApi.clearRadioBrowser = {}
    }

    private fun reply(body: String, code: Int = 200) = HttpClient(MockEngine {
        respond(body, HttpStatusCode.fromValue(code))
    })

    @Test fun staleRadioPersistsAndCanStillDelete() = runTest {
        for (status in listOf("personalization_unavailable", "anonymous", "reconnect_required")) {
            data["session"] = "CONNECTED"
            JukesApi.restoreRadio(prefs)
            JukesApi.radio("abcdefghijk", client = reply("""{"personalization_status":"$status"}"""))
            JukesApi.restoreRadio(prefs)
            assertEquals(if (status == "personalization_unavailable") Session.CONNECTED else Session.RECONNECT,
                JukesApi.session.value)
        }
        JukesApi.disconnectYoutube(HttpClient(MockEngine {
            assertEquals("DELETE", it.method.value)
            assertEquals("/v1/me", it.url.encodedPath)
            assertEquals("Bearer old", it.headers["Authorization"])
            respond("", HttpStatusCode.NoContent)
        }))
        assertTrue(cleared)
        assertFalse(data.containsKey("token"))
        assertFalse(JukesApi.personalisedRadio)
        assertEquals(Session.OFF, JukesApi.session.value)
    }

    @Test fun failedDeleteKeepsRetryAndRevokedIsAlreadyGone() = runTest {
        assertTrue(runCatching { JukesApi.disconnectYoutube(reply("{}", 503)) }.isFailure)
        assertTrue(cleared)
        assertEquals("old", data["token"])
        JukesApi.disconnectYoutube(reply("""{"error":{"code":"invalid_token"}}""", 401))
        assertEquals(Session.OFF, JukesApi.session.value)
    }

    @Test fun unavailableCheckDoesNotSignOut() = runTest {
        for (code in listOf(401, 429, 503)) {
            JukesApi.checkRadioSession(reply("{}", code))
            assertEquals(Session.CONNECTED, JukesApi.session.value)
        }
        JukesApi.checkRadioSession(reply("""{"connected":false}"""))
        assertEquals(Session.RECONNECT, JukesApi.session.value)
        assertEquals("old", data["token"])
        JukesApi.checkRadioSession(reply("""{"connected":true}"""))
        assertEquals(Session.RECONNECT, JukesApi.session.value)
    }

    @Test fun revokedTokenReplacedOnceDuringSignIn() = runTest {
        var count = 0
        JukesApi.connectYoutube("fake", HttpClient(MockEngine {
            when (++count) {
                1 -> respond("""{"error":{"code":"invalid_token"}}""", HttpStatusCode.Unauthorized)
                2 -> respond("""{"token":"new"}""")
                else -> {
                    assertEquals("Bearer new", it.headers["Authorization"])
                    respond("""{"connected":true}""")
                }
            }
        }))
        assertEquals(3, count)
        assertEquals("new", data["token"])
        assertEquals(Session.CONNECTED, JukesApi.session.value)
    }

    @Test fun lateCheckCannotInvalidateReplacedSession() = runTest {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val check = async {
            JukesApi.checkRadioSession(HttpClient(MockEngine {
                started.complete(Unit)
                finish.await()
                respond("""{"connected":false}""")
            }))
        }
        started.await()
        JukesApi.connectYoutube("fake", reply("""{"connected":true}"""))
        finish.complete(Unit)
        check.await()
        assertEquals(Session.CONNECTED, JukesApi.session.value)
    }
}
