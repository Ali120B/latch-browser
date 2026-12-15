package dev.latch.browser

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.latch.browser.update.Updater
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UpdaterTest {
    private val releases = "https://github.com/Ali120B/latch-browser/releases"
    private val page = "$releases/tag/2.9.0"

    @Test fun apiDnsFailureUsesTheTaggedApkForEachDevice() {
        val builds = listOf(
            arrayOf("arm64-v8a", "armeabi-v7a") to "latch-2.9.0-arm64.apk",
            arrayOf("armeabi-v7a") to "latch-2.9.0-armeabi-v7a.apk",
            arrayOf("x86_64", "arm64-v8a") to "latch-2.9.0-x86_64.apk",
        )
        for ((abis, name) in builds) {
            val release = Updater.fetchLatest(
                api = { throw UnknownHostException("api.github.com") },
                web = { Updater.releaseFromRedirect(page, abis) },
            )
            assertEquals(page, release.page)
            assertEquals("$releases/download/2.9.0/$name", release.apkUrl)
            assertTrue(Updater.isNewer(release.version, release.versionCode, "2.8.0", 52))
            assertFalse(Updater.isNewer(release.version, release.versionCode, "2.9.0", 53))
        }
    }

    @Test fun apiSuccessKeepsMetadataAndSkipsTheWebsite() {
        val release = Updater.releaseFromRedirect(page, arrayOf("arm64-v8a")).copy(apkSize = 1234)
        assertEquals(release, Updater.fetchLatest(api = { release }, web = { error("Unexpected fallback") }))
    }

    @Test(expected = UnknownHostException::class)
    fun failureOfBothSourcesIsNotAnUpToDateResult() {
        Updater.fetchLatest(api = { error("HTTP 403") }, web = { throw UnknownHostException("github.com") })
    }

    @Test fun rejectsUnrelatedOrUnstableRedirects() {
        for (location in listOf(
            page.replace("github.com", "example.org"), page.replace("Ali120B", "other"),
            page.replace("https:", "http:"), "$page-beta", "$page/extra", "$releases/latest",
        )) {
            assertTrue(location, runCatching { Updater.releaseFromRedirect(location, arrayOf("arm64-v8a")) }.isFailure)
        }
    }

    @Test fun failedCheckCanRetryOnLaunchAfterFifteenMinutes() {
        val minute = 60_000L
        val day = 1440 * minute
        assertTrue(Updater.isDue(day, 0, 0))
        assertFalse(Updater.isDue(day + 14 * minute, 0, day))
        assertTrue(Updater.isDue(day + 15 * minute, 0, day))
        assertFalse(Updater.isDue(day + 30 * minute, day + minute, day))
        assertTrue(Updater.isDue(day * 2, day, 0))
    }
}
