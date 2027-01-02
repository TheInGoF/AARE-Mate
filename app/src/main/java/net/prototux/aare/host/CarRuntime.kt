// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.host

import app.idmate.mate.theme.Mate
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.location.Location
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.telephony.PhoneNumberUtils
import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.navigation.model.Trip
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import app.idmate.mate.carlink.SelfAdb
import app.idmate.mate.dash.DashView
import app.idmate.mate.navi.route.NaviRequests
import app.idmate.mate.navi.route.NaviResume
import app.idmate.mate.shell.DrivingApps
import app.idmate.mate.sound.CarEq
import app.idmate.mate.trips.TripWatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import net.prototux.aare.DiagLog
import net.prototux.aare.R
import net.prototux.aare.Settings
import net.prototux.aare.car.Calls
import net.prototux.aare.media.MediaHub
import net.prototux.aare.notify.CarNotificationListener
import net.prototux.aare.notify.PhoneGuidance
import net.prototux.aare.ui.car.CarAppEntry
import net.prototux.aare.ui.car.CarAppKind
import net.prototux.aare.ui.car.CarNotice
import net.prototux.aare.ui.car.CarScreen
import net.prototux.aare.ui.car.CarUiState
import net.prototux.aare.ui.car.NowPlaying

/**
 * Everything on the car screen that doesn't depend on how it reaches the car: the app list,
 * hosted car apps, media, notices and the root composable. A projection session (real head unit)
 * and the on-phone preview both drive one of these.
 *
 * Main thread only, except the properties documented as thread-safe for [HostEnvironment].
 */
class CarRuntime(
    val context: Context,
    internal val scope: CoroutineScope,
    val settings: Settings,
    val media: MediaHub,
    /** Release [media] in [stop]: true when this runtime created it (the preview), false when shared. */
    private val ownsMedia: Boolean = true,
    /** The car session's runtime (false for the on-phone preview): it takes [active] over a preview. */
    private val primary: Boolean = true,
    /** Offer the "Phone screen" entry at all (off for sessions from the developer TCP server unless opted in). */
    internal val phoneScreenAllowed: Boolean = true,
) : HostEnvironment {

    val ui = CarUiState()
    val icons = IconLoader(context, this)
    internal val main = Handler(Looper.getMainLooper())

    /** Hosted car app connections by entry id. */
    private val connections = mutableStateMapOf<String, CarAppConnection>()
    /** Apps that finished themselves: only an explicit open ([connection]) starts them again, not the composition. */
    internal val finished = HashSet<String>()
    internal val carApps = HashMap<String, CarAppInfo>()
    private val visibleCount = HashMap<CarAppConnection, Int>()

    /** Hooks the projection session sets: navigation status to the cluster, microphone, etc. */
    var onTrip: ((CarAppConnection, Trip?) -> Unit)? = null
    var microphone: ((sink: (ByteArray, Int, Int) -> Unit, onStopped: () -> Unit) -> MicHandle?)? = null
    /** The screen-capture consent (car audio), which also lets the phone screen be mirrored. */
    var projection: () -> MediaProjection? = { null }
    /** Guidance from a navigation app on the phone (Google Maps, Waze…) changed, or ended (null). */
    var onPhoneGuidance: ((PhoneGuidance?) -> Unit)? = null
    /** Hands the screen back to the car's own UI; null (no "Exit to car" entry) without a head unit. Set before [start]. */
    var exitToCar: (() -> Unit)? = null

    /** Debug builds: a tap on the car screen at these pixels, as if from the car's touch screen (see CarTools "debug_tap"). */
    var debugTap: ((Float, Float, Long) -> Unit)? = null
    /** Debug builds: a finger drawn from one point to another over the given time. */
    var debugSwipe: ((Float, Float, Float, Float, Long) -> Unit)? = null
    /** Debug builds: two fingers spread (or pinched) around a point, their distance going from one value to another. */
    var debugPinch: ((Float, Float, Float, Float, Long) -> Unit)? = null

    // ------------------------------------------------------------------ HostEnvironment

    override val night: Boolean get() = ui.night
    override var screenWidthDp by mutableIntStateOf(1280)
    override var screenHeightDp by mutableIntStateOf(720)
    override var densityDpi by mutableIntStateOf(160)
    @Volatile override var carLocation: Location? = null
    @Volatile override var carHeading: Float? = null

    override fun contentLimit(type: Int): Int = when (type) {
        // Android Auto's usual limits: generous when parked, shorter lists while driving.
        ConstraintManager.CONTENT_LIMIT_TYPE_LIST -> if (ui.drivingRestricted) 6 else 100
        ConstraintManager.CONTENT_LIMIT_TYPE_GRID -> if (ui.drivingRestricted) 6 else 100
        ConstraintManager.CONTENT_LIMIT_TYPE_PLACE_LIST -> 6
        ConstraintManager.CONTENT_LIMIT_TYPE_ROUTE_LIST -> 3
        ConstraintManager.CONTENT_LIMIT_TYPE_PANE -> 4
        else -> 6
    }

    override fun toast(app: CarAppConnection, text: CharSequence, long: Boolean) {
        notice(app.info.label, text.toString(), app.info.icon, if (long) 6_000 else 3_500)
    }

    override fun startCarApp(from: CarAppConnection, intent: Intent) {
        val action = intent.action
        // CarContext.startCarApp's documented phone call. Like Android Auto, the host places it for any car app
        // (they use ACTION_DIAL precisely because they don't hold CALL_PHONE). Vanity letters (1-800-FLOWERS) become
        // digits, then only ASCII digits and '+' are kept, so spacing doesn't count toward the length cap. A '*' or
        // '#' makes it a USSD/MMI code ("**21*...#" call forwarding), not a number: refused, as stripping them would
        // dial a different number.
        if ((action == Intent.ACTION_DIAL || action == Intent.ACTION_CALL) && intent.data?.scheme == "tel") {
            val raw = PhoneNumberUtils.convertKeypadLettersToDigits(
                intent.data?.schemeSpecificPart.orEmpty().substringBefore(',').substringBefore(';'),
            )
            // An unescaped '#' starts the URI's fragment, so it isn't in the scheme-specific part: check that too.
            val code = raw.any { it == '*' || it == '#' } || intent.data?.encodedFragment != null
            val number = if (code) "" else raw.filter { it in '0'..'9' || it == '+' }.take(20)
            val id = idOf(from)
            // Car apps stay connected in the background, and AARE hosts any car app (not only Play-approved
            // ones): only the app on screen, or in the assistant bar, calls straight away; any other is asked.
            val onScreen = id != null && ((ui.screen as? CarScreen.App)?.appId == id || ui.assistantAppId == id)
            when {
                code -> {
                    notice(context.getString(R.string.notif_not_calling_title), context.getString(R.string.notif_not_calling_text, from.info.label))
                    if (onScreen) ui.screen = CarScreen.App(PHONE_ID)
                }
                number.isBlank() -> if (onScreen) ui.screen = CarScreen.App(PHONE_ID)
                onScreen -> {
                    if (Calls.place(context, number)) notice(context.getString(R.string.notif_calling_title, number), context.getString(R.string.notif_asked_by, from.info.label))
                    ui.screen = CarScreen.App(PHONE_ID)
                }
                else -> notice(context.getString(R.string.notif_call_confirm_title, number), context.getString(R.string.notif_asked_by, from.info.label), durationMs = 10_000, actions = listOf(context.getString(R.string.common_call) to {
                    Calls.place(context, number)
                    ui.screen = CarScreen.App(PHONE_ID)
                }))
            }
            return
        }
        val isNavigate = action == CarContext.ACTION_NAVIGATE || intent.data?.scheme == "geo" || intent.data?.scheme == "google.navigation"
        // As in CarContext.startCarApp's contract, an explicit component may only start the calling app itself:
        // otherwise any app could hand another a crafted intent and take over the screen. A navigation intent
        // naming another app goes to the driver's navigation app instead.
        val own = intent.component?.takeIf { it.packageName == from.info.packageName }
        // a destination for the driver's navigation app: Mate Navi takes it itself when it is chosen or on the screen
        if (isNavigate && own == null && mateNaviFirst()) {
            val r = NaviRequests.fromUri(intent.data?.toString())
            if (r != null) { toMateNavi(r); return }
        }
        val target = when {
            own != null -> connections.values.firstOrNull { it.info.service == own }
                ?: carApps.entries.firstOrNull { it.value.service == own && it.value.packageName !in settings.hiddenApps }?.let { connection(it.key) }
            isNavigate -> navConnection()
            else -> null
        }
        if (target == null) {
            notice(from.info.label, if (isNavigate) context.getString(R.string.notif_no_nav_app) else context.getString(R.string.notif_cant_open))
            return
        }
        val navIntent = if (isNavigate && intent.action != CarContext.ACTION_NAVIGATE) Intent(CarContext.ACTION_NAVIGATE, intent.data) else intent
        target.connect(navIntent)
        show(target)
    }

    override fun finish(app: CarAppConnection) {
        val id = idOf(app) ?: return
        if ((ui.screen as? CarScreen.App)?.appId == id) ui.screen = CarScreen.Dashboard
        if (ui.assistantAppId == id) ui.assistantAppId = null
        // The dashboard's map card would start it again at once. Don't start another one in its
        // place either: two apps that both finish on start would take turns forever.
        if (ui.activeNavAppId == id) ui.activeNavAppId = null
        if (navigatingApp === app) navigationEnded(app)
        visibleCount.remove(app)
        app.release()
        // Before the removal: the screen fading out recomposes on it and would otherwise bind the app again.
        finished += id
        connections.remove(id)
    }

    /** The app whose trip the dashboard and the cluster show. */
    private var navigatingApp: CarAppConnection? = null
    private var lastPhoneGuidance: net.prototux.aare.notify.PhoneGuidance? = null

    override fun navigationStarted(app: CarAppConnection) {
        if (app.cluster) return
        // One navigation at a time, as in Android Auto: the other app is told to stop.
        connections.values.filter { it !== app && it.navigating }.forEach { it.stopNavigation() }
        navigatingApp = app
        idOf(app)?.let { ui.activeNavAppId = it; settings.lastNavApp = app.info.packageName }
    }

    override fun navigationEnded(app: CarAppConnection) {
        // An app we stopped may end after the new one started: keep the new one's trip.
        if (app.cluster || navigatingApp !== app) return
        navigatingApp = null
        ui.trip = null
        ui.tripPackage = null
        onTrip?.invoke(app, null)
    }

    override fun tripUpdated(app: CarAppConnection, trip: Trip) {
        if (app.cluster) return // the main session reports the same trip
        if (navigatingApp != null && navigatingApp !== app) return
        ui.trip = trip
        ui.tripPackage = app.info.packageName
        onTrip?.invoke(app, trip)
    }

    /** The instrument cluster's session of [nav], if the app has one (FEATURE_CLUSTER). */
    private val clusterConnections = HashMap<String, CarAppConnection>()

    fun clusterConnection(nav: CarAppEntry): CarAppConnection? {
        clusterConnections[nav.id]?.let { return it }
        val info = carApps[nav.id]?.takeIf { CarAppInfo.CATEGORY_CLUSTER in it.categories } ?: return null
        return CarAppConnection(context, info, this, cluster = true).also { clusterConnections[nav.id] = it }
    }

    override fun openMicrophone(app: CarAppConnection, sink: (ByteArray, Int, Int) -> Unit, onStopped: () -> Unit): MicHandle? {
        // Binder thread. Car apps stay bound in the background: only one the driver sees (on screen, on the
        // dashboard's map card, in the assistant bar) or the assistant just asked to listen may open the mic.
        if (!app.shown && ui.assistantAppId?.let { connections[it] } !== app) {
            Log.w(TAG, "${app.info.packageName}: microphone refused, not on screen")
            return null
        }
        // The rail's mic and the assistant bar show when an app listens.
        val handle = microphone?.invoke(sink) { main.post { ui.listening = false }; onStopped() } ?: return null
        main.post { ui.listening = true }
        return MicHandle { handle.close(); main.post { ui.listening = false } }
    }

    // ------------------------------------------------------------------ car screen settings

    /** The car's own day/night signal, if it sent one. */
    internal var carNight: Boolean? = null
    /** What the tablet's own design was last set to (System L-140); null: not yet in this run. */
    internal var tabletNight: Boolean? = null
    internal var tabletNightWanted = false
    internal val tabletNightRun = Runnable {
        if (settings.tabletFollowsNight && tabletNight != tabletNightWanted) {
            tabletNight = tabletNightWanted; app.idmate.mate.carlink.SelfAdb.tabletNight(context, tabletNightWanted) }
    }
    internal val TABLET_NIGHT_MS = 60_000L
    /** The head unit's driver position. */
    var rightHandDrive = false
        set(v) { field = v; applyScreenSettings() }

    /** The one size of this car's screen, in percent, and foreign apps against Mate in steps (settings kept per car). */
    var size by mutableIntStateOf(100)
        internal set
    var appTrim by mutableIntStateOf(0)
        internal set
    private val trim: Float get() = Settings.TRIMS[(appTrim + 2).coerceIn(0, Settings.TRIMS.size - 1)]

    /** How much larger than the car's density Mate's own screen is drawn. */
    val shellScale: Float get() = size / 100f * Settings.SHELL_BASE
    /** The cards and lists Mate draws for a foreign app, against the car's own measure: they belong to the app (O146). */
    val templateScale: Float get() = trim

    /** The density Mate's own surfaces (the dashboard) are drawn with. */
    val mateDensityDpi: Int get() = (densityDpi * shellScale).toInt().coerceAtLeast(80)
    /** The density an app that draws itself (Google Maps, an app on its own display) is given. */
    val appDensityDpi: Int get() = (densityDpi * size / 100f * trim * Settings.APP_BASE).toInt().coerceAtLeast(80)
    /**
     * The density of a foreign app's map under Mate's cards: more than the car's own ([Settings.MAP_BASE]), not a
     * lowered one - what the app paints on its map (battery, speed) was tiny beside the cards (test drive U2, O152).
     */
    val mapDensityDpi: Int get() = (densityDpi * size / 100f * trim * Settings.MAP_BASE).toInt().coerceAtLeast(80)
    /** The density for [packageName]'s map surface. */
    fun surfaceDensityDpi(packageName: String): Int = if (packageName == context.packageName) mateDensityDpi else mapDensityDpi

    /** The car's driving signal (parked or not), before the passenger-mode setting. */
    internal var carDriving = false

    /** The car says it's moving (true) or parked. */
    fun carDriving(driving: Boolean) {
        carDriving = driving
        main.post { ui.carDriving = driving }
        CarEq.carDriving = driving
        applyScreenSettings()
    }

    internal var nightWhy: String? = null
    internal var sunCheckedAt = 0L

    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            "car_theme", "ignore_driving", "tablet_follows_night" -> main.post { applyScreenSettings() }
            "size", "app_trim", "eq_on", "eq_gains" -> main.post { applyScreenSettings() }
            // Apps shown or hidden from the phone: update the car's app list now - from the last scan where nothing new is to be read.
            "hidden_apps", "phone_screen", "assistant_pkg", "app_order",
            "standalone_apps", "browser", "car_data_app", "debug_app" -> main.post { rebuildApps() }
            // the contrast colour, from the car's settings or the tablet's (System L-147 V7): Mate's logos in it
            "mate_accent" -> main.post { Mate.pick(settings.mateAccent); rebuildApps() }
            "standalone_app_pkgs" -> main.post { refreshApps() }
        }
    }

    // ------------------------------------------------------------------ apps

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshApps()
    }

    fun start() {
        running += this
        // what belongs to the car as a whole, not to a preview on the phone: those services count no runtimes, and
        // closing the preview during a drive would end the trip, the dashboard's data and the kept app
        if (primary) {
            // the version again with each car connection, so it stands near every trip in the log (System L-075)
            net.prototux.aare.DiagLog.add("car connected: Mate ${net.prototux.aare.AareApp.versionLine()}")
            // IDmate's values (the level for the navigation's arrival) fetched the whole connection long, not only while the
            // dashboard is on the screen (19.11.2026)
            DashView.carStart(context)
            // the region packages read ahead of the first map (System I-153)
            app.idmate.mate.navi.map.RegionPacks.warm(context)
            // the trip log and the charge log from the car's gear, GPS and the stick (System L-076/L-077)
            TripWatch.start(context)
            // the speeds really driven, for the map server's collecting point when the driver wants it (Navi L-083)
            app.idmate.mate.navi.traffic.DrivenPace.start(context)
            // Shizuku started by Mate itself when it is not running (System L-063)
            SelfAdb.ensureShizuku(context, "car connected")
        }
        // Messages, directions and now playing all need the listener bound: make sure it is.
        CarNotificationListener.rebind(context)
        applyScreenSettings()
        settings.registerListener(settingsListener)
        resumeLooked = false
        refreshApps()   // then resumeTrip
        context.registerReceiver(packageReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED); addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        })
        scope.launch { media.apps.collectLatest { refreshApps() } }
        scope.launch { watchCalls() }
        scope.launch { watchDashboardInfo() }
        scope.launch { watchCharge() }
        scope.launch { watchParked() }
        if (primary) scope.launch { watchCarValues() }
        scope.launch {
            CarNotificationListener.guidance.collect { g ->
                // A navigation app hosted on the car screen shows its own guidance - but only while it really guides
                // there. System I-009 ("Bei der Google-Navigation bekommt das Fahrzeug keine Navigationsanweisungen fürs
                // Head-up-Display"): an app merely listed with a car screen (Google Maps announces one that lets only
                // Google's host in) silenced its phone guidance for the cluster and the head-up display for good.
                val shown = g?.takeUnless { p -> navigatingApp?.info?.packageName == p.packageName }
                ui.phoneGuidance = shown
                onPhoneGuidance?.invoke(shown)
                if ((g != null) != (lastPhoneGuidance != null)) Log.i(TAG, "phone guidance ${if (g == null) "ended" else "from ${g.packageName}" + if (shown == null) " (hosted app guides itself)" else ""}")
                lastPhoneGuidance = g
            }
        }
        scope.launch {
            media.playback.collectLatest { p ->
                ui.nowPlaying = p?.let {
                    NowPlaying(mediaId(it.packageName), it.title, listOf(it.artist, it.album).filter { s -> s.isNotBlank() }.joinToString(" · "),
                        it.art, it.playing, it.positionMs, it.durationMs, it.sampledAtMs, it.artist, it.album)
                }
                if (p != null && ui.activeMediaAppId == null) ui.activeMediaAppId = mediaId(p.packageName)
            }
        }
    }

    /** [resumeTrip] has looked at the trip of this connection. Main thread. */
    private var resumeLooked = false

    /**
     * A trip lost with the connection (switched off at a charging stop): Mate Navi comes to the front and goes on with it.
     * Once per connection, after the first look at the apps (I-189: looked at before it, the list was still empty and
     * Mate Navi never came). Main thread.
     */
    internal fun resumeTrip() {
        if (resumeLooked) return
        resumeLooked = true
        NaviResume.load(context)?.takeIf { System.currentTimeMillis() - it.atMillis < 3 * 60 * 60_000L &&
            ui.apps.any { a -> a.kind == CarAppKind.MATE_NAVI } }?.let {
            ui.activeNavAppId = MATE_NAVI_ID
            ui.screen = CarScreen.App(MATE_NAVI_ID)
            DiagLog.add("navigation: a trip of ${(System.currentTimeMillis() - it.atMillis) / 60_000} min ago goes on - Mate Navi in front", area = "NAVI")
        }
    }

    fun stop() {
        running.remove(this)
        if (primary) {
            // the projected app kept behind another area (I-081) ends with the car's connection
            net.prototux.aare.host.projected.ProjectedKeep.releaseAll("the car's connection ended")
            net.prototux.aare.host.projected.ProjectedHost.dropWaiting()
            TripWatch.stop(context)
            app.idmate.mate.navi.traffic.DrivenPace.stop()
            DashView.carStop(context)
        }
        runCatching { context.unregisterReceiver(packageReceiver) }
        settings.unregisterListener(settingsListener)
        connections.values.forEach { it.release() }
        connections.clear()
        finished.clear()
        clusterConnections.values.forEach { it.release() }
        clusterConnections.clear()
        if (ownsMedia) media.release()
    }

    /**
     * What [refreshApps] reads from the package manager off the main thread: car apps, messengers, projected and phone apps.
     * [cinema]: whether the phone apps were read (only when the cinema could show them).
     */
    internal data class AppScan(val found: List<CarAppInfo>, val messaging: List<PhoneApp>,
        val projected: List<net.prototux.aare.host.projected.ProjectedAppInfo>, val standalone: List<CarAppEntry>, val cinema: Boolean,
        /** System L-114: phone apps allowed while driving (DrivingApps), installed and showable. */
        val driving: List<CarAppEntry> = emptyList())

    /** The last scan, so a changed setting rebuilds the list without asking the package manager again. Main thread. */
    internal var lastScan: AppScan? = null

    /** The projected apps of the last scan by package, for their screen. */
    internal var projectedApps: Map<String, net.prototux.aare.host.projected.ProjectedAppInfo> = emptyMap()

    internal var lastCinemaWhy: String? = "-"

    /** Packages of the navigation apps hosted on the car screen. */
    fun navigationPackages(): Set<String> = carApps.values.filter { it.isNavigation }.mapTo(HashSet()) { it.packageName }

    /** The connection for a car app entry, created on first use. */
    fun connection(id: String): CarAppConnection? {
        finished.remove(id)
        connections[id]?.let { return it }
        val info = carApps[id] ?: return null
        return CarAppConnection(context, info, this).also { connections[id] = it }
    }

    /** The connection the car screen draws: like [connection], but doesn't start an app that finished itself again. */
    internal fun shownConnection(id: String): CarAppConnection? = if (id in finished) connections[id] else connection(id)

    private fun navConnection(): CarAppConnection? {
        val id = ui.activeNavAppId ?: ui.apps.firstOrNull { it.kind == CarAppKind.NAVIGATION }?.id ?: return null
        ui.activeNavAppId = id
        return connection(id)
    }

    private fun idOf(conn: CarAppConnection): String? = connections.entries.firstOrNull { it.value === conn }?.key

    private fun show(conn: CarAppConnection) {
        idOf(conn)?.let { ui.screen = CarScreen.App(it) }
    }

    fun acquireVisible(conn: CarAppConnection) {
        val n = (visibleCount[conn] ?: 0) + 1
        visibleCount[conn] = n
        if (n == 1) conn.setVisible(true)
    }

    fun releaseVisible(conn: CarAppConnection) {
        val n = (visibleCount[conn] ?: 1) - 1
        if (n <= 0) {
            visibleCount.remove(conn)
            // Let the other copy (dashboard card ↔ full screen) take over before stopping the app.
            main.postDelayed({ if ((visibleCount[conn] ?: 0) == 0) conn.setVisible(false) }, 500)
        } else visibleCount[conn] = n
    }

    /** Pushes car GPS/compass to subscribed apps. Any thread. */
    fun carSensorsChanged() = main.post { sunTick(); connections.values.forEach { it.carSensorsChanged() } }

    /** Night mode or screen size changed: tell running apps. */
    fun configurationChanged() {
        connections.values.forEach { it.configurationChanged() }
        clusterConnections.values.forEach { it.configurationChanged() }
    }

    // ------------------------------------------------------------------ notices

    /** Notice keys (LazyColumn keys): two notices in the same millisecond must not collide. */
    private var noticeSeq = 0L

    /** Keeps a notification (a message) for the notification centre. */
    fun remember(title: String, text: String, icon: Bitmap?, actions: List<Pair<String, () -> Unit>>, reply: ((String) -> Boolean)? = null) {
        ui.history.add(0, CarNotice("h${++noticeSeq}", title, text, icon, actions, reply = reply))
        while (ui.history.size > 30) ui.history.removeAt(ui.history.lastIndex)
        if ((ui.screen as? CarScreen.App)?.appId != NOTIFICATIONS_ID) ui.unseen++
    }

    fun notice(title: String, text: String, icon: Bitmap? = null, durationMs: Long = 4_000, actions: List<Pair<String, () -> Unit>> = emptyList(), message: Boolean = false) {
        val n = CarNotice("n${++noticeSeq}", title, text, icon, actions, message = message)
        ui.notices.add(n)
        main.postDelayed({ ui.notices.remove(n) }, durationMs)
    }

    // ------------------------------------------------------------------ actions from the car UI

    val actions = carActions()

    /** Set by a screen with its own back stack (a conversation in a messaging app): true if it handled back. */
    var screenBack: (() -> Boolean)? = null

    /** Back key from the car. */
    fun back() {
        if (ui.assistantAppId != null) { ui.assistantAppId = null; return }
        if (screenBack?.invoke() == true) return
        when (val s = ui.screen) {
            is CarScreen.App -> {
                val conn = connections[s.appId]
                // An app still connecting or that failed has no screen to go back in: leave it.
                if (conn != null && conn.status == CarAppConnection.Status.READY) conn.back() else ui.screen = CarScreen.Dashboard
            }
            CarScreen.Launcher -> ui.screen = CarScreen.Dashboard
            CarScreen.Dashboard -> Unit
        }
    }

    // ------------------------------------------------------------------ UI

    companion object {
        internal const val TAG = "AareRuntime"
        /** How a place is handed to Google Maps on the car screen. */
        internal const val PROJECTED_PLACE = "geo:0,0?q="
        fun carId(app: CarAppInfo) = "car:${app.service.flattenToShortString()}"
        fun mediaId(pkg: String) = "media:$pkg"
        fun messagingId(pkg: String) = "messages:$pkg"
        fun standaloneId(pkg: String) = "standalone:$pkg"
        fun projectedId(pkg: String) = "projected:$pkg"
        const val PHONE_SCREEN_ID = "phone-screen"
        const val BROWSER_ID = "browser"
        const val CAR_DATA_ID = "car-data"
        const val MATE_NAVI_ID = "mate-navi"
        const val MATE_EQ_ID = "mate-eq"
        const val MATE_TRACK_ID = "mate-track"
        const val PHONE_ID = "phone"
        const val SETTINGS_ID = "car-settings"
        const val NOTIFICATIONS_ID = "notifications"
        const val DEBUG_ID = "mate-debug"
        const val EXIT_ID = "exit-to-car"

        /** Started runtimes, oldest first. Main thread. */
        private val running = ArrayList<CarRuntime>()

        /**
         * The car screen being driven now, for the voice assistant's car tools: the car session's
         * runtime, or the preview's when no car is connected (opening or closing the preview
         * during a drive doesn't take the car away). Main thread.
         */
        val active: CarRuntime? get() = running.lastOrNull { it.primary } ?: running.lastOrNull()
    }
}
