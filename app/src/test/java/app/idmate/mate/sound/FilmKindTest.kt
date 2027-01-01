// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.sound

import android.content.Context
import android.content.pm.ApplicationInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** System L-146: film and video apps (YouTube, the cinema's apps) are a kind of their own, flat unless chosen otherwise. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [36])
class FilmKindTest {
    private val none = ApplicationInfo.CATEGORY_UNDEFINED

    @Test fun youTubeAndOtherVideoAppsByName() {
        assertEquals(CarSound.Kind.FILM, CarSound.kindOfName("com.google.android.youtube"))
        assertEquals(CarSound.Kind.FILM, CarSound.kindOfName("YouTube"))
        assertEquals(CarSound.Kind.FILM, CarSound.kindOfName("com.netflix.mediaclient"))
        assertEquals(CarSound.Kind.FILM, CarSound.kindOfName("com.amazon.avod.thirdpartyclient"))
        assertEquals(CarSound.Kind.FILM, CarSound.kindOfName("Prime Video"))
        assertEquals(CarSound.Kind.FILM, CarSound.kindOfName("com.disney.disneyplus"))
        assertEquals(CarSound.Kind.FILM, CarSound.kindOfName("ARD Mediathek"))
        assertEquals(CarSound.Kind.FILM, CarSound.kindOfName("RTL+"))
        // System L-154: the television's apps
        assertEquals(CarSound.Kind.FILM, CarSound.kindOfName("com.google.android.youtube.tv"))
        assertEquals(CarSound.Kind.FILM, CarSound.kindOfName("SmartTube"))
        assertEquals(CarSound.Kind.FILM, CarSound.kindOfName("com.amazon.amazonvideo.livingroom"))
        assertNull("Amazon Music is no film app", CarSound.kindOfName("com.amazon.mp3"))
        assertEquals(CarSound.Kind.FILM, CarSound.autoKindOf("com.google.android.youtube", "YouTube", none, cinema = false))
    }

    @Test fun youTubeMusicStaysMusic() {
        assertNull(CarSound.kindOfName("com.google.android.apps.youtube.music"))
        assertNull(CarSound.kindOfName("YouTube Music"))
        assertEquals(CarSound.Kind.MUSIC,
            CarSound.autoKindOf("com.google.android.apps.youtube.music", "YouTube Music", ApplicationInfo.CATEGORY_AUDIO, cinema = false))
        assertEquals("music even as a video or cinema app", CarSound.Kind.MUSIC,
            CarSound.autoKindOf("com.google.android.apps.youtube.music", "YouTube Music", ApplicationInfo.CATEGORY_VIDEO, cinema = true))
        assertEquals(CarSound.Kind.MUSIC, CarSound.autoKindOf("com.spotify.music", "Spotify", none, cinema = false))
    }

    @Test fun podcastsAndAudioBooksUnchanged() {
        assertEquals(CarSound.Kind.PODCAST, CarSound.kindOfName("au.com.shiftyjelly.pocketcasts"))
        assertEquals(CarSound.Kind.PODCAST, CarSound.autoKindOf("de.danoeh.antennapod", "AntennaPod", none, cinema = false))
        assertEquals(CarSound.Kind.BOOK, CarSound.autoKindOf("com.audible.application", "Audible", none, cinema = false))
        assertNull("the ARD's audio app is no film app", CarSound.kindOfName("ARD Audiothek"))
    }

    @Test fun videoCategoryAndCinemaApps() {
        assertEquals(CarSound.Kind.FILM, CarSound.autoKindOf("org.example.player", "Player", ApplicationInfo.CATEGORY_VIDEO, cinema = false))
        assertEquals(CarSound.Kind.FILM, CarSound.autoKindOf("org.schabi.newpipe", "NewPipe", none, cinema = true))
        assertEquals(CarSound.Kind.MUSIC, CarSound.autoKindOf("org.schabi.newpipe", "NewPipe", none, cinema = false))
        assertEquals(CarSound.Kind.NAVI, CarSound.autoKindOf("com.example.maps", "Maps", ApplicationInfo.CATEGORY_MAPS, cinema = false))
    }

    @Test fun filmIsFlatAndLoweredUnderPrompts() {
        val c = RuntimeEnvironment.getApplication()
        assertEquals("flat", CarSound.presetKey(c, CarSound.Kind.FILM))
        assertFalse(net.prototux.aare.Settings(c).promptPauses(CarSound.Kind.FILM))
    }

    @Test fun audioBookOrPodcastByHandGoesOnceForAFilmApp() {
        val c = RuntimeEnvironment.getApplication()
        c.getSharedPreferences("mate_sound", Context.MODE_PRIVATE).edit()
            .putString("kind:com.google.android.youtube", "book")
            .putString("kind:com.disney.disneyplus", "podcast")
            .putString("kind:com.netflix.mediaclient", "music")
            .putString("kind:com.example.reader", "book").commit()
        assertEquals(CarSound.Kind.FILM, CarSound.kind(c, "com.google.android.youtube"))
        assertEquals(CarSound.Kind.FILM, CarSound.kind(c, "com.disney.disneyplus"))
        assertEquals("music by hand stays", CarSound.Kind.MUSIC, CarSound.kind(c, "com.netflix.mediaclient"))
        assertEquals("no film app: as chosen", CarSound.Kind.BOOK, CarSound.kind(c, "com.example.reader"))
        // once only: a choice made afterwards holds
        CarSound.setKind(c, "com.google.android.youtube", CarSound.Kind.BOOK)
        assertEquals(CarSound.Kind.BOOK, CarSound.kind(c, "com.google.android.youtube"))
    }
}
