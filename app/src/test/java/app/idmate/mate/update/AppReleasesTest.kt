// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** System L-144: which version is the newer one, and what a release's answer says. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [36])
class AppReleasesTest {
    @Test fun numbersNotLetters() {
        assertTrue(AppReleases.isNewer("2.5.60", "2.5.9"))
        assertFalse(AppReleases.isNewer("2.5.9", "2.5.60"))
        assertTrue(AppReleases.isNewer("2.10.0", "2.9.99"))
        assertTrue(AppReleases.isNewer("3.0.0", "2.99.99"))
    }

    @Test fun theSameVersionIsNotNewer() {
        assertFalse(AppReleases.isNewer("2.5.59", "2.5.59"))
        assertFalse(AppReleases.isNewer("v2.5.59", "2.5.59"))
        assertEquals(0, AppReleases.compare("2.5", "2.5.0"))
        assertTrue(AppReleases.isNewer("2.5.1", "2.5"))
    }

    @Test fun aBuildAtTheDeskCountsByItsTag() {
        assertEquals(listOf(2, 5, 59), AppReleases.numbers("2.5.59-3-gabc1234-dev"))
        assertFalse(AppReleases.isNewer("2.5.59", "2.5.59-3-gabc1234-dev"))
        assertTrue(AppReleases.isNewer("2.5.60", "2.5.59-3-gabc1234-dev"))
        assertEquals(listOf(2, 5, 59), AppReleases.numbers("2.5.59-probe"))
    }

    @Test fun aNameWithoutNumbersIsOlderThanAnyRelease() {
        assertEquals(emptyList<Int>(), AppReleases.numbers("dev"))
        assertTrue(AppReleases.isNewer("2.5.59", "dev"))
        assertFalse(AppReleases.isNewer("dev", "2.5.59"))
    }

    @Test fun percentOfADownload() {
        assertEquals(0, AppReleases.percent(0, 107_000_000))
        assertEquals(50, AppReleases.percent(53_500_000, 107_000_000))
        assertEquals(100, AppReleases.percent(107_000_000, 107_000_000))
        assertEquals(0, AppReleases.percent(5_000, 0))
    }

    private val answer = """
        {"url":"https://api.github.com/repos/TheInGoF/AARE-Mate/releases/1","tag_name":"v2.5.59","name":"Mate 2.5.59","draft":false,
         "prerelease":false,"assets":[
           {"name":"notes.txt","size":120,"browser_download_url":"https://github.com/TheInGoF/AARE-Mate/releases/download/v2.5.59/notes.txt"},
           {"name":"mate-2.5.59.apk","size":107374182,"content_type":"application/vnd.android.package-archive",
            "browser_download_url":"https://github.com/TheInGoF/AARE-Mate/releases/download/v2.5.59/mate-2.5.59.apk"}],
         "body":"Mate Navi: ..."}
    """.trimIndent()

    @Test fun theReleaseInTheAnswer() {
        val r = AppReleases.parse(answer)!!
        assertEquals("2.5.59", r.version)
        assertEquals("https://github.com/TheInGoF/AARE-Mate/releases/download/v2.5.59/mate-2.5.59.apk", r.apkUrl)
        assertEquals(107374182L, r.size)
    }

    @Test fun matesOwnApkBeforeAnother() {
        val r = AppReleases.parse("""{"tag_name":"v3.0.0","assets":[
            {"name":"other.apk","size":1,"browser_download_url":"https://example.org/other.apk"},
            {"name":"mate-3.0.0.apk","size":2,"browser_download_url":"https://example.org/mate-3.0.0.apk"}]}""")!!
        assertEquals("https://example.org/mate-3.0.0.apk", r.apkUrl)
    }

    @Test fun noReleaseWithoutAnApkOrAVersion() {
        assertNull(AppReleases.parse("""{"tag_name":"v2.5.59","assets":[]}"""))
        assertNull(AppReleases.parse("""{"tag_name":"v2.5.59"}"""))
        assertNull(AppReleases.parse("""{"tag_name":"latest","assets":[{"name":"mate.apk","size":1,"browser_download_url":"https://example.org/mate.apk"}]}"""))
        assertNull(AppReleases.parse("""{"message":"Not Found"}"""))
        assertNull(AppReleases.parse("<html>rate limit</html>"))
        // an APK that is not offered over https is not taken
        assertNull(AppReleases.parse("""{"tag_name":"v1.0.0","assets":[{"name":"mate-1.0.0.apk","size":1,"browser_download_url":"http://example.org/mate.apk"}]}"""))
    }
}
