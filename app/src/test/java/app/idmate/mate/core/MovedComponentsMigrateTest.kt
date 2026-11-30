// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** System L-126: what 2.5.37 saved under the old class names, after the first start of 2.5.38. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [36])
class MovedComponentsMigrateTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val pkg get() = ctx.packageName

    @Test fun savedValuesTakeTheNewNamesOnce() {
        // the app's own start (AareApp) has run it already, on nothing saved: as at the first start after the update
        Thread.sleep(300)
        ctx.getSharedPreferences("moved_components", Context.MODE_PRIVATE).edit().clear().commit()
        val views = ctx.getSharedPreferences("mate_views", Context.MODE_PRIVATE)
        views.edit()
            .putString("front", "car:$pkg/net.prototux.aare.dash.IdmateCarService")
            .putStringSet("music", setOf("$pkg/net.prototux.aare.music.MusicService", "com.spotify.music/.Service"))
            .putString("car:$pkg/net.prototux.aare.host.CarDataService", "kept")
            .putString("other", "app.idmate.mate/net.prototux.aare.notify.CarNotificationListener")
            .putInt("count", 3)
            .commit()
        MovedComponents.migrate(ctx)
        val short = { cls: String -> if (cls.startsWith("$pkg.")) cls.substring(pkg.length) else cls }
        assertEquals("car:$pkg/" + short("app.idmate.mate.link.IdmateCarService"), views.getString("front", null))
        assertEquals(setOf("$pkg/" + short("app.idmate.mate.music.MusicService"), "com.spotify.music/.Service"), views.getStringSet("music", null))
        // a key with an old name moves to the new one, with its value
        assertEquals("kept", views.getString("car:$pkg/" + short("app.idmate.mate.navi.vehicle.CarDataService"), null))
        assertFalse(views.contains("car:$pkg/net.prototux.aare.host.CarDataService"))
        // what stays (AARE's classes) and what is no name stays as it was
        assertEquals("app.idmate.mate/net.prototux.aare.notify.CarNotificationListener", views.getString("other", null))
        assertEquals(3, views.getInt("count", 0))
        // once: a value written later under an old name (a restore goes through MateTransfer) is left to that
        views.edit().putString("front", "car:$pkg/net.prototux.aare.dash.IdmateCarService").commit()
        MovedComponents.migrate(ctx)
        assertTrue(views.getString("front", null)!!.contains("net.prototux.aare.dash"))
        MovedComponents.migrate(ctx, force = true)
        assertFalse(views.getString("front", null)!!.contains("net.prototux.aare.dash"))
    }
}
