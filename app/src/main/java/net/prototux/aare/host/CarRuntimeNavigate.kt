// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.host

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.car.app.CarContext
import app.idmate.mate.navi.route.NaviRequests
import app.idmate.mate.shell.isDash
import net.prototux.aare.R
import net.prototux.aare.host.CarRuntime.Companion.MATE_NAVI_ID
import net.prototux.aare.host.CarRuntime.Companion.PROJECTED_PLACE
import net.prototux.aare.ui.car.CarAppKind
import net.prototux.aare.ui.car.CarScreen

/**
 * Whether a destination goes to Mate Navi: it is on the screen, or no other navigation app is and Mate Navi is the
 * one chosen for the navigation area (16.11.2026: chosen, it never got a spoken destination).
 */
internal fun CarRuntime.mateNaviFirst(): Boolean {
    val front = (ui.screen as? CarScreen.App)?.appId
    val frontApp = front?.let { id -> ui.apps.firstOrNull { it.id == id } }
    if (frontApp?.kind == CarAppKind.MATE_NAVI) return true
    if (frontApp != null && (frontApp.kind == CarAppKind.NAVIGATION || frontApp.kind == CarAppKind.PROJECTED) && !isDash(frontApp)) return false
    val chosen = context.getSharedPreferences("idmate_choice", Context.MODE_PRIVATE).getString("navi", null)
    return chosen == context.packageName && ui.apps.any { it.kind == CarAppKind.MATE_NAVI }
}

internal fun CarRuntime.toMateNavi(r: NaviRequests.Request) {
    NaviRequests.ask(r)
    ui.activeNavAppId = MATE_NAVI_ID
    ui.screen = CarScreen.App(MATE_NAVI_ID)
    android.util.Log.i("MateNavi", "destination handed over: " + if (r.at != null) "a place" else "a search")
}

/** Navigates to [place] in the car's navigation app (geo: query), or false without one. */
internal fun CarRuntime.navigateTo(place: String): Boolean {
    if (mateNaviFirst()) { toMateNavi(NaviRequests.fromUri("geo:0,0?q=" + android.net.Uri.encode(place))
        ?: NaviRequests.Request(place, null)); return true }
    // The app chosen for the navigation area comes first (the dashboard is a navigation app to the car too, and
    // was taken for the place whenever it had been on the screen last).
    val chosen = context.getSharedPreferences("idmate_choice", Context.MODE_PRIVATE).getString("navi", null)
    val navis = ui.apps.filter { (it.kind == CarAppKind.NAVIGATION || it.kind == CarAppKind.PROJECTED) && !isDash(it) }
    // the navigation app on screen first (O103: a destination said while ABRP is in front belongs to ABRP)
    val front = (ui.screen as? CarScreen.App)?.let { s -> navis.firstOrNull { it.id == s.appId } }
    val nav = front ?: navis.firstOrNull { it.packageName == chosen } ?: navis.firstOrNull { it.id == ui.activeNavAppId }
        ?: navis.firstOrNull { it.kind == CarAppKind.NAVIGATION } ?: navis.firstOrNull() ?: return false
    if (nav.kind == CarAppKind.PROJECTED) {
        // Google Maps' own car screen takes the place as an ordinary view intent
        net.prototux.aare.host.projected.ProjectedHost.deliver(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(PROJECTED_PLACE + android.net.Uri.encode(place))))
        ui.activeNavAppId = nav.id
        ui.screen = CarScreen.App(nav.id)
        return true
    }
    val conn = connection(nav.id) ?: return false
    conn.connect(Intent(CarContext.ACTION_NAVIGATE).setData(android.net.Uri.parse("geo:0,0?q=" + android.net.Uri.encode(place))))
    ui.activeNavAppId = nav.id
    ui.screen = CarScreen.App(nav.id)
    return true
}

/** The chosen assistant's package, or the phone's default assistant. */
internal fun CarRuntime.assistantPackage(): String? = settings.assistantPackage ?: Assistants.phoneDefault(context)

/**
 * Steering-wheel voice button or the rail's mic. An assistant with a car app (Lapin, for example)
 * opens on the car screen and is asked to listen with ACTION_VOICE_COMMAND; any other assistant
 * opens on the phone.
 */
internal fun CarRuntime.assistant() {
    val pkg = assistantPackage()
    if (pkg == null) {
        notice(context.getString(R.string.notif_assistant_title), context.getString(R.string.notif_assistant_choose_text))
        return
    }
    val entry = ui.apps.firstOrNull { it.packageName == pkg && it.kind != CarAppKind.MEDIA && it.kind != CarAppKind.NAVIGATION }
    val conn = entry?.let { connection(it.id) }
    if (entry != null && conn != null) {
        // Like Android Auto's assistant: a bar over whatever is on screen, not the app full screen. Set before
        // the intent goes out: the app may open the microphone before the bar is drawn (see openMicrophone).
        if ((ui.screen as? CarScreen.App)?.appId != entry.id) ui.assistantAppId = entry.id
        conn.connect(Intent(Intent.ACTION_VOICE_COMMAND).setComponent(conn.info.service))
        return
    }
    val label = Assistants.label(context, pkg) ?: pkg
    if (Assistants.startOnPhone(context, pkg)) {
        notice(context.getString(R.string.notif_assistant_title), context.getString(R.string.notif_assistant_no_car_screen, label))
    } else {
        notice(context.getString(R.string.notif_assistant_title), context.getString(R.string.notif_assistant_cant_open, label))
    }
}
