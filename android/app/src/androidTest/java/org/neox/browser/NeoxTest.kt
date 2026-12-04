package org.neox.browser

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * NEOX inside GeckoView on a real (emulated) phone: the engine, the built-in add-ons, HTTPS-only,
 * the search box, Tor for private tabs and the companion hook.
 */
@RunWith(AndroidJUnit4::class)
class NeoxTest {
    private val instr = InstrumentationRegistry.getInstrumentation()
    private val app = instr.targetContext.applicationContext as NeoxApp

    private fun <T> onMain(block: () -> T): T {
        var out: T? = null
        instr.runOnMainSync { out = block() }
        @Suppress("UNCHECKED_CAST") return out as T
    }

    private fun waitFor(what: String, seconds: Long, check: () -> Boolean) {
        val end = System.currentTimeMillis() + seconds * 1000
        while (System.currentTimeMillis() < end) {
            if (onMain(check)) return
            Thread.sleep(250)
        }
        throw AssertionError("timed out after ${seconds}s waiting for: $what")
    }

    @Test fun addonsInstallAndTheAddonTalksToTheApp() {
        onMain { app.engine }
        waitFor("NEOX Home", 60) { app.engine.home.value != null }
        assertTrue(app.engine.home.value!!.startsWith("moz-extension://"))
        assertTrue(app.engine.home.value!!.endsWith("/home/home.html"))
        waitFor("Shields installed and on", 60) { app.engine.shields.value == true }
        // the add-on's background connects to the app's "neox" port and says hello
        waitFor("the add-on's port", 60) { app.engine.addonConnected.value }
    }

    @Test fun searchListIsExactlyNeoxsFive() {
        assertEquals(listOf("startpage", "brave", "mojeek", "qwant", "ecosia"), app.search.engines.map { it.id })
        assertEquals("startpage", app.search.default)
    }

    @Test fun httpsOnlyUpgradesPages() {
        val tab = onMain { app.tabs.open("http://example.com/") }
        try {
            waitFor("example.com over HTTPS", 90) { tab.url.value.startsWith("https://example.com") && tab.progress.value == 100 }
            assertTrue(onMain { tab.secure.value })
        } finally { onMain { app.tabs.close(tab) } }
    }

    @Test fun addressBoxSearchesWithTheChosenEngine() {
        onMain { app.engine.setSearch("mojeek") }
        try {
            assertEquals("https://www.mojeek.com/search?q=gecko+engine", app.search.resolve(app.store.search, "gecko engine"))
            assertEquals("https://example.org", app.search.resolve(app.store.search, "example.org"))
        } finally { onMain { app.engine.setSearch("startpage") } }
    }

    @Test fun privateTabsUseTor() {
        onMain { app.engine.torTabsOn() }
        val tab = onMain { app.tabs.open("https://check.torproject.org/", private = true) }
        try {
            waitFor("Tor to start", 240) { app.tor.state.value.state == "on" }
            assertNotNull(app.tor.state.value.port)
            // the add-on is told, so private requests go to Tor's SOCKS port
            val state = onMain { app.engine.stateJson() }
            assertEquals(true, state.getJSONObject("tor").getBoolean("mode"))
            assertEquals(app.tor.state.value.port, state.getJSONObject("tor").getInt("port"))
            // the tab was opened before Tor was ready: NEOX holds it back, then loads it once Tor is on
            waitFor("check.torproject.org to load through Tor", 180) {
                tab.title.value.contains("Congratulations") || tab.title.value.contains("Sorry")
            }
            assertTrue("title was: ${tab.title.value}", tab.title.value.contains("Congratulations"))
        } finally {
            onMain { app.tabs.close(tab) }
            waitFor("Tor to stop with the last private tab", 30) { app.tor.state.value.state == "off" }
        }
    }

    @Test fun companionHookAnswersHelloAndNothingElse() {
        val ctx: Context = instr.targetContext
        val bound = CountDownLatch(1)
        var service: Messenger? = null
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) { service = Messenger(binder); bound.countDown() }
            override fun onServiceDisconnected(name: ComponentName?) {}
        }
        val intent = Intent(CompanionService.ACTION).setPackage(ctx.packageName)
        assertTrue(ctx.bindService(intent, conn, Context.BIND_AUTO_CREATE))
        try {
            assertTrue(bound.await(20, TimeUnit.SECONDS))
            fun ask(json: String): JSONObject {
                val got = CountDownLatch(1)
                var answer: String? = null
                val reply = Messenger(object : Handler(Looper.getMainLooper()) {
                    override fun handleMessage(msg: Message) { answer = msg.data.getString(CompanionService.KEY); got.countDown() }
                })
                service!!.send(Message.obtain().apply { replyTo = reply; data = Bundle().apply { putString(CompanionService.KEY, json) } })
                assertTrue(got.await(10, TimeUnit.SECONDS))
                return JSONObject(answer!!)
            }
            assertEquals(true, ask("""{"type":"hello"}""").getBoolean("ok"))
            assertEquals("not-available", ask("""{"type":"open","url":"https://example.com"}""").getString("error"))
        } finally { ctx.unbindService(conn) }
    }
}
