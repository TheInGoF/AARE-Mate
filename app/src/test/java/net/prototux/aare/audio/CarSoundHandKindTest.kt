// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package net.prototux.aare.audio

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * System L-118, E-056 ("wenn man von Hand die Art umgeschaltet hat, gilt das bis zur nächsten erkannten Quelle"): Mate EQ
 * switches the kind for what plays now; the next app that plays ends it; the app's own kind stays as detected.
 */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [36])
class CarSoundHandKindTest {
    private val ctx: Context = RuntimeEnvironment.getApplication()

    @Test fun byHandUntilTheNextApp() {
        CarSound.follow(ctx, "com.example.musicplayer")
        assertEquals(CarSound.Kind.MUSIC, CarSound.kindNow(ctx))
        CarSound.setHandKind(ctx, CarSound.Kind.BOOK)
        assertEquals(CarSound.Kind.BOOK, CarSound.kindNow(ctx))
        assertEquals("the detection unchanged", CarSound.Kind.MUSIC, CarSound.kind(ctx, "com.example.musicplayer"))
        CarSound.follow(ctx, "de.example.podcastapp")
        assertNull(CarSound.handKind)
        assertEquals(CarSound.Kind.PODCAST, CarSound.kindNow(ctx))
    }

    @Test fun shapedBandsAreHeardAndDropped() {
        CarSound.tryGains(ctx, floatArrayOf(3f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f))
        assertEquals(3f, CarSound.trial!![0], 0f)
        CarSound.setHandKind(ctx, CarSound.Kind.MUSIC)
        assertNull("a kind switched drops the shaping", CarSound.trial)
        CarSound.tryGains(ctx, null)
        assertNull(CarSound.trial)
    }
}
