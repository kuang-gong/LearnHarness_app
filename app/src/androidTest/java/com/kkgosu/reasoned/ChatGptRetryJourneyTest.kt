package com.kkgosu.reasoned

import android.app.Activity
import android.app.ActivityManager
import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kkgosu.reasoned.api.ChatGptAuth
import com.kkgosu.reasoned.api.Connections
import com.kkgosu.reasoned.api.SignInService
import com.kkgosu.reasoned.storage.CredentialStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** A stalled first browser visit, explicit retry, declined consent and cancellation. Loopback only. */
@RunWith(AndroidJUnit4::class)
class ChatGptRetryJourneyTest {
    private val app get() = ApplicationProvider.getApplicationContext<ReasonedApplication>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Suppress("DEPRECATION")
    private fun listenerInForeground() = app.getSystemService(ActivityManager::class.java)
        .getRunningServices(100).any { it.service.className == SignInService::class.java.name && it.foreground }

    private fun ActivityScenario<MainActivity>.await(
        step: String, ready: MainActivity.() -> Boolean
    ) = runBlocking {
        var done = false
        withTimeoutOrNull(10_000) {
            while (!done) {
                onActivity { done = it.ready() }
                if (!done) delay(30)
            }
        }
        assertTrue(step, done)
    }

    private fun MainActivity.available(id: Int) = findViewById<View>(id)?.let {
        it.isShown && it.isEnabled && it.isLaidOut && it.isClickable && it.hasWindowFocus()
    } == true

    private fun ActivityScenario<MainActivity>.click(id: Int) {
        await("Waiting for " + app.resources.getResourceEntryName(id)) { available(id) }
        onActivity { assertTrue(it.findViewById<View>(id).performClick()) }
    }

    private fun ActivityScenario<MainActivity>.tabletAction(title: String) {
        await("Waiting for $title") {
            val matches = ArrayList<View>()
            window.decorView.findViewsWithText(matches, title, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
            matches.firstOrNull { it.contentDescription == title && it.isShown && it.isLaidOut && it.isEnabled &&
                it.isClickable && it.hasWindowFocus() }?.performClick() == true
        }
    }

    private fun choose(labelId: Int) = choose(app.getString(labelId))

    private fun choose(label: String) = runBlocking {
        val automation = instrumentation.uiAutomation
        withTimeout(6000) {
            while (true) {
                var row = automation.rootInActiveWindow?.findAccessibilityNodeInfosByText(label)
                    ?.firstOrNull { it.text?.toString().equals(label, ignoreCase = true) }
                while (row != null && !row.isClickable) row = row.parent
                if (row?.isEnabled == true && row.performAction(AccessibilityNodeInfo.ACTION_CLICK)) break
                delay(30)
            }
        }
    }

    // Keep the intercepted values in memory. Never print the browser URL or include it in assertions.
    private class Attempt(intent: Uri) {
        val clientId = intent.getQueryParameter("client_id")
        val state = requireNotNull(intent.getQueryParameter("state"))
        val challenge = requireNotNull(intent.getQueryParameter("code_challenge"))
        val callback = Uri.parse(requireNotNull(intent.getQueryParameter("redirect_uri")))

        init {
            check(state.isNotBlank() && challenge.isNotBlank())
            check(intent.getQueryParameter("code_challenge_method") == "S256")
            check(callback.host == "127.0.0.1" && callback.path == "/auth/callback")
        }

        fun expectClosed() {
            try {
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", callback.port), 1500) }
                fail("An abandoned sign-in listener is still reachable")
            } catch (_: ConnectException) {
                // A TCP refusal confirms the listener closed. A timeout would fail this test.
            }
        }

        fun decline() = submit(callback.buildUpon().appendQueryParameter("state", state)
            .appendQueryParameter("error", "access_denied").build())

        fun register() = submit(callback.buildUpon().appendQueryParameter("state", state)
            .appendQueryParameter("client_id", "oaiapp_incomplete")
            .appendQueryParameter("code", "fixture").build())

        private fun submit(url: Uri) {
            Socket("127.0.0.1", url.port).use { peer ->
                peer.soTimeout = 3000
                val request = "GET ${url.encodedPath}?${url.encodedQuery} HTTP/1.1\r\n" +
                    "Host: 127.0.0.1:${url.port}\r\nConnection: close\r\n\r\n"
                peer.getOutputStream().write(request.toByteArray())
                assertTrue(peer.getInputStream().bufferedReader().readText().startsWith("HTTP/1.1 200"))
            }
        }
    }

    @Test fun firstLoginCanRetryBeforeTimeoutThenRecoverFromDenialAndCancel() {
        val attempts = LinkedBlockingQueue<Uri>()
        val browser = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != Intent.ACTION_VIEW) return null
                intent.data?.let { attempts.add(it) }
                return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
            }
        }
        val requested = AtomicBoolean()
        val client = OkHttpClient.Builder().addInterceptor {
            check(it.request().url.toString() == ChatGptAuth.TOKEN)
            requested.set(true)
            throw IOException("HTTP disabled in sign-in recovery test")
        }.build()
        val name = "retry-${UUID.randomUUID()}"
        val auth = ChatGptAuth(app, client, name)
        val delegate = ReasonedApplication::class.java.getDeclaredField("chatGpt\$delegate")
            .apply { isAccessible = true }
        val previous = delegate.get(app)
        val prefs = app.providerPreferences
        val previousConnection = prefs.getString("connection", null)
        instrumentation.addMonitor(browser)
        try {
            delegate.set(app, lazyOf(auth))
            app.saveConnection(Connections.key("openai"))
            val before = prefs.all
            ActivityScenario.launch(MainActivity::class.java).use { ui ->
                fun nextAttempt(): Attempt {
                    val uri = attempts.poll(10, TimeUnit.SECONDS) ?: error("Browser was not reopened")
                    ui.await("Pending login must expose retry and cancel") {
                        auth.state.value.busy && available(R.id.runtime_chatgpt_retry) &&
                            available(R.id.runtime_chatgpt_sign_in) &&
                            findViewById<TextView>(R.id.runtime_chatgpt_sign_in).text.toString() ==
                            getString(R.string.chatgpt_cancel)
                    }
                    return Attempt(uri)
                }

                val tablet = app.resources.configuration.smallestScreenWidthDp >= 600
                if (tablet) {
                    ui.tabletAction("未连接")
                    ui.tabletAction("连接订阅")
                    ui.await("Subscription setup must wait for consent") { available(R.id.runtime_chatgpt_sign_in) }
                    assertTrue(attempts.isEmpty() && before == prefs.all)
                } else {
                    ui.click(R.id.home_probe)
                    instrumentation.uiAutomation.waitForIdle(450, 5000)
                    ui.click(R.id.probe_setup)
                    ui.await("Provider settings opened") { available(R.id.runtime_provider) }
                    instrumentation.uiAutomation.waitForIdle(450, 5000)
                }
                fun selectPlan(retry: Boolean = false) {
                    if (tablet) {
                        ui.click(if (retry) R.id.runtime_chatgpt_retry else R.id.runtime_chatgpt_sign_in)
                    } else {
                        ui.click(R.id.runtime_provider)
                        choose(R.string.chatgpt_use_plan)
                        choose(android.R.string.ok)
                    }
                }
                selectPlan()

                val original = nextAttempt()
                assertTrue(listenerInForeground())
                ui.recreate()
                // Retry through the visible recovery action after Android restores the screen.
                selectPlan(retry = true)
                val first = nextAttempt()
                assertTrue(original.state != first.state)
                original.expectClosed()
                ui.click(R.id.runtime_chatgpt_retry)
                val second = nextAttempt()
                assertTrue("Restart must rotate state", first.state != second.state)
                assertTrue("Restart must rotate PKCE", first.challenge != second.challenge)
                first.expectClosed()
                // Simulate returning from a browser that covered the activity for a while.
                ui.moveToState(Lifecycle.State.CREATED)
                android.os.SystemClock.sleep(12_000)
                assertTrue(listenerInForeground())
                second.decline()
                ui.moveToState(Lifecycle.State.RESUMED)
                ui.await("Decline must be visible and allow sign-in again") {
                    !auth.state.value.busy && available(R.id.runtime_chatgpt_sign_in) &&
                        findViewById<TextView>(R.id.runtime_chatgpt_status)?.let {
                            it.isShown && it.text.contains(getString(R.string.chatgpt_error_declined))
                        } == true
                }
                second.expectClosed()
                ui.click(R.id.runtime_chatgpt_sign_in)
                var third = nextAttempt()
                // Opt in to exercising the full production deadline without shortening it in the app.
                if (InstrumentationRegistry.getArguments().getString("waitForAuthTimeout") == "true") {
                    runBlocking { withTimeout(165_000) { auth.state.first { !it.busy } } }
                    ui.await("Real timeout should leave the user on a retryable plan screen") {
                        auth.state.value.error == "chatgpt_sign_in_timeout" && !listenerInForeground() &&
                            available(R.id.runtime_chatgpt_sign_in) &&
                            findViewById<TextView>(R.id.runtime_chatgpt_status).text.toString() ==
                            getString(R.string.chatgpt_error_timeout)
                    }
                    third.expectClosed()
                    ui.click(R.id.runtime_chatgpt_sign_in)
                    third = nextAttempt()
                }
                ui.click(R.id.runtime_chatgpt_sign_in)
                ui.await("Cancel should release the login") { !auth.state.value.busy }
                third.expectClosed()
                ui.await("The one-shot foreground service must stop") { !listenerInForeground() }
                assertTrue(attempts.isEmpty())
                assertTrue(auth.state.value.accounts.isEmpty())
                assertTrue("Original provider settings must be retained", before == prefs.all)
                assertTrue("No token exchange before a valid callback", !requested.get())

                // A failed exchange retains the registration, but choosing it must retry login
                // without overwriting the working connection with a disconnected account.
                selectPlan()
                nextAttempt().register()
                ui.await("Simulated token exchange failure must allow another attempt") {
                    requested.get() && !auth.state.value.busy && auth.state.value.error.isNotBlank() &&
                        available(R.id.runtime_chatgpt_account)
                }
                assertTrue(before == prefs.all)
                ui.click(R.id.runtime_chatgpt_account)
                choose("ChatGPT")
                assertTrue(nextAttempt().clientId == "oaiapp_incomplete")
                ui.click(R.id.runtime_chatgpt_sign_in)
                ui.await("Retrying an incomplete registration must still be cancellable") {
                    !auth.state.value.busy && !listenerInForeground()
                }
                assertTrue(before == prefs.all)
            }
        } finally {
            try {
                instrumentation.runOnMainSync { auth.cancelSignIn() }
                runBlocking { withTimeout(5000) { auth.state.first { !it.busy } } }
            } finally {
                instrumentation.removeMonitor(browser)
                delegate.set(app, previous)
                prefs.edit().putString("connection", previousConnection).commit()
                CredentialStore(app, name).forget()
            }
        }
    }
}
