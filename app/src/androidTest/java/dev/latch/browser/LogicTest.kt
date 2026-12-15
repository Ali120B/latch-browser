package dev.latch.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.latch.browser.browser.Engine
import dev.latch.browser.browser.Search
import dev.latch.browser.browser.Summarizer
import dev.latch.browser.data.Prefs
import dev.latch.browser.data.Vault
import dev.latch.browser.ui.opensSearchOnLaunch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Address bar, Secure DNS, summaries and password import/export: the logic that decides what a page or setting does. */
@RunWith(AndroidJUnit4::class)
class LogicTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun setUp() {
        Prefs.init(ctx)
        Vault.init(ctx)
    }

    @Test fun typedAddressesBecomeUrls() {
        assertEquals("https://example.com", Search.resolve("example.com"))
        assertEquals("https://example.com/a?b=c", Search.resolve("  example.com/a?b=c "))
        assertEquals("http://localhost:8080", Search.resolve("localhost:8080"))
        assertEquals("http://192.168.1.1", Search.resolve("192.168.1.1"))
        assertEquals("https://kagi.com/x", Search.resolve("https://kagi.com/x"))
        assertEquals("about:config", Search.resolve("about:config"))
        assertTrue(Search.isUrlLike("sub.domain.co.uk"))
        assertFalse(Search.isUrlLike("hello world"))
        assertFalse(Search.isUrlLike("word"))
    }

    @Test fun searchesGoToTheSearchEngineAndBack() {
        val url = Search.resolve("how fast is ark?")
        assertTrue(url, url.startsWith(Search.engine.template.substringBefore("%s")))
        assertEquals("how fast is ark?", Search.queryOf(url))
        assertNull(Search.queryOf("https://example.com/?q=nope"))
    }

    @Test fun secureDnsAddressesAreValidated() {
        assertTrue(Engine.validDoh("https://dns.quad9.net/dns-query"))
        assertTrue(Engine.validDoh("  https://1.1.1.1/dns-query "))
        assertFalse(Engine.validDoh("http://dns.quad9.net/dns-query"))
        assertFalse(Engine.validDoh("dns.quad9.net"))
        assertFalse(Engine.validDoh(""))
        assertFalse(Engine.validDoh("https://"))
    }

    @Test fun onDeviceSummaryPicksSentences() {
        val text = (1..12).joinToString(" ") { "Sentence number $it talks about the Latch browser engine and how quickly pages render on phones." } +
            "\nAn unrelated closing remark about weather."
        val s = Summarizer.summarize(text, listOf("Speed"), links = 3)
        assertTrue(s.bullets.isNotEmpty())
        assertTrue(s.bullets.size <= 6)
        assertTrue(s.words > 100)
        assertTrue(s.keywords.isNotEmpty())
        assertTrue(Summarizer.summarize("").bullets.isEmpty())
    }

    @Test fun launchOnlySearchesWhenTheKeyboardSwitchAllowsIt() {
        // "Last tab": Search only for a fresh start with nothing to show.
        assertTrue(opensSearchOnLaunch(0, autoKeyboard = true, hasHomepage = false, hasTab = false))
        assertFalse(opensSearchOnLaunch(0, autoKeyboard = true, hasHomepage = false, hasTab = true))
        assertFalse(opensSearchOnLaunch(0, autoKeyboard = false, hasHomepage = false, hasTab = false))
        // "New tab": Search is the new tab, but never against the switch.
        assertTrue(opensSearchOnLaunch(1, autoKeyboard = true, hasHomepage = false, hasTab = true))
        assertFalse(opensSearchOnLaunch(1, autoKeyboard = false, hasHomepage = false, hasTab = false))
        // "Homepage": a page is loaded instead; with only Latch's own home there is no page, so Search follows
        // the switch — this was the launch that raised the keyboard with "Auto-open keyboard" off.
        assertFalse(opensSearchOnLaunch(2, autoKeyboard = true, hasHomepage = true, hasTab = false))
        assertTrue(opensSearchOnLaunch(2, autoKeyboard = true, hasHomepage = false, hasTab = false))
        assertFalse(opensSearchOnLaunch(2, autoKeyboard = false, hasHomepage = false, hasTab = false))
    }

    @Test fun passwordCsvRoundTrip() {
        val site = "ark-test-${System.nanoTime()}.invalid"
        try {
            val csv = "url,username,password\r\nhttps://$site/login,alice,\"p,w\"\"1\"\r\n$site,,skipped-no-user-ok\r\nhttps://$site,bob,\r\n"
            assertEquals(2, Vault.importCsv(csv))
            val mine = Vault.logins.filter { it.host == site }
            assertEquals(setOf("alice", ""), mine.map { it.username }.toSet())
            assertEquals("p,w\"1", mine.first { it.username == "alice" }.password)
            assertEquals("https://$site", mine.first { it.username == "alice" }.origin)
            val out = Vault.exportCsv()
            assertTrue(out.contains("\"https://$site\",\"alice\",\"p,w\"\"1\""))
            // Importing the export again updates in place instead of duplicating.
            Vault.importCsv(out)
            assertEquals(2, Vault.logins.count { it.host == site })
        } finally {
            Vault.logins.filter { it.host == site }.map { it.guid }.forEach { Vault.deleteLogin(it) }
        }
    }
}
