// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.preview

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.idmate.mate.navi.route.LocalNaviShare
import app.idmate.mate.navi.route.NaviRouteStrip
import app.idmate.mate.navi.route.NaviTripPlan

/*
 * What the panes of the split show in the pictures (SplitPreview, ScreenMatrixPreview): a template navigation app while
 * guiding, something playing, and Mate Navi as far as it can be drawn without its map.
 */

private val icon = androidx.car.app.model.CarIcon.ALERT

/** A navigation app with templates (ABRP and the like) while guiding: turn card, trip estimate, both action strips. */
internal fun navTemplate(): androidx.car.app.navigation.model.NavigationTemplate {
    val step = androidx.car.app.navigation.model.Step.Builder("Dr.-Friedrichs-Ring")
        .setManeuver(androidx.car.app.navigation.model.Maneuver.Builder(androidx.car.app.navigation.model.Maneuver.TYPE_TURN_NORMAL_LEFT).setIcon(icon).build())
        .setRoad("Dr.-Friedrichs-Ring").build()
    val info = androidx.car.app.navigation.model.RoutingInfo.Builder()
        .setCurrentStep(step, androidx.car.app.model.Distance.create(60.0, androidx.car.app.model.Distance.UNIT_METERS)).build()
    val est = androidx.car.app.navigation.model.TravelEstimate.Builder(androidx.car.app.model.Distance.create(11.6, androidx.car.app.model.Distance.UNIT_KILOMETERS),
        androidx.car.app.model.DateTimeWithZone.create(System.currentTimeMillis() + 19 * 60_000, java.util.TimeZone.getDefault()))
        .setRemainingTimeSeconds(1140).build()
    val strip = androidx.car.app.model.ActionStrip.Builder()
        .addAction(androidx.car.app.model.Action.Builder().setTitle("Ziel ändern").setOnClickListener {}.build())
        .addAction(androidx.car.app.model.Action.Builder().setIcon(icon).setOnClickListener {}.build()).build()
    val mapStrip = androidx.car.app.model.ActionStrip.Builder().addAction(androidx.car.app.model.Action.PAN)
        .addAction(androidx.car.app.model.Action.Builder().setIcon(icon).setOnClickListener {}.build())
        .addAction(androidx.car.app.model.Action.Builder().setIcon(icon).setOnClickListener {}.build()).build()
    return androidx.car.app.navigation.model.NavigationTemplate.Builder().setNavigationInfo(info)
        .setDestinationTravelEstimate(est).setActionStrip(strip).setMapActionStrip(mapStrip).build()
}

internal fun fakeHost(driving: Boolean = true) = object : net.prototux.aare.host.templates.TemplateHost {
    override val driving = driving
    override val night = true
    override val appLabel = "ABRP"
    override fun contentLimit(type: Int) = 6
    override val done = object : androidx.car.app.OnDoneCallback {}
    override fun back() {}
    override fun loadIcon(icon: androidx.car.app.model.CarIcon, sizePx: Int): androidx.compose.ui.graphics.ImageBitmap? = null
    override fun showParkedOnlyMessage() {}
    @Composable override fun MapSurface(modifier: Modifier) = FakeMap(modifier)
    override fun setVisibleArea(left: Int, top: Int, right: Int, bottom: Int) {}
    override fun setStableArea(left: Int, top: Int, right: Int, bottom: Int) {}
    override fun mapScroll(dx: Float, dy: Float) {}
    override fun mapFling(vx: Float, vy: Float) {}
    override fun mapScale(focusX: Float, focusY: Float, factor: Float) {}
    override fun mapClick(x: Float, y: Float) {}
}

/** Something playing, with two buttons of the app's own and a queue - as Spotify or Mate Musik. */
internal class FakeSource : net.prototux.aare.media.PlaybackSource {
    override val key = "fake"
    override val packageName = "com.spotify.music"
    override val isConnection = true
    override val state = kotlinx.coroutines.flow.MutableStateFlow(net.prototux.aare.media.SourceState(
        info = net.prototux.aare.media.PlaybackInfo("com.spotify.music", "Should I Stay or Should I Go (Remastered)", "The Clash", "Combat Rock",
            null, true, 60_000, 190_000, android.os.SystemClock.elapsedRealtime()),
        showPause = true, canPrevious = true, canNext = true, canSeek = true,
        actions = listOf(net.prototux.aare.media.CustomAction("shuffle", "Mischen", null) {}, net.prototux.aare.media.CustomAction("repeat", "Wiederholen", null) {}),
        queue = listOf(net.prototux.aare.media.QueueEntry(1, "London Calling", "The Clash", false)), halfStars = 8))
    override fun playPause() {}
    override fun pause() {}
    override fun next() {}
    override fun previous() {}
    override fun seekTo(positionMs: Long) {}
    override fun skipTo(entry: net.prototux.aare.media.QueueEntry) {}
}

/** A guided trip for Mate Navi's strips: a stop, a charging stop, jams, the destination. */
internal fun tripRows(): List<NaviTripPlan.Row> {
    val now = System.currentTimeMillis()
    return listOf(
        NaviTripPlan.Row(NaviTripPlan.Kind.OWN, "Zwischenziel", now + 25 * 60_000L, 38_000.0),
        NaviTripPlan.Row(NaviTripPlan.Kind.CHARGE, "Ionity · 350 kW", now + 95 * 60_000L, 160_000.0, 14.0, 70.0, 22.0),
        NaviTripPlan.Row(NaviTripPlan.Kind.DESTINATION, "Ziel", now + 210 * 60_000L, 290_000.0, arrivePercent = 21.0))
}
private val tripJams = listOf(Triple(9_000.0, 14_000.0, 0), Triple(60_000.0, 64_000.0, 2), Triple(200_000.0, 203_000.0, 3))

/**
 * Mate Navi as far as it can be drawn here (its map needs real graphics): a magenta map, the car's arrow where the camera
 * holds it (the middle of the width, the middle of what lies below FOCUS_TOP - NaviCameraEffects), the turn card at the
 * top left, the real speed and trip tiles at the bottom left above what the controls cover (P-038, Navi I-114), and the
 * route strips as the screen places them.
 */
@Composable internal fun MateNaviStandIn(m: Modifier) {
    val share = LocalNaviShare.current
    val inset = net.prototux.aare.host.templates.LocalCarBottomInset.current
    androidx.compose.foundation.layout.BoxWithConstraints(m) {
        FakeMap(Modifier.fillMaxSize())
        val arrow = app.idmate.mate.navi.map.ARROW
        // how far the tiles reach, as NaviTripTiles measures it; the car where NaviFocus then holds it (Navi I-114)
        var reach by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(androidx.compose.ui.unit.DpSize.Zero) }
        val pad = app.idmate.mate.navi.map.NaviFocus.pad(maxWidth.value, maxHeight.value, reach.width.value, maxHeight.value - reach.height.value)
        val (ax, ay) = app.idmate.mate.navi.map.NaviFocus.at(maxWidth.value, maxHeight.value, pad)
        app.idmate.mate.navi.map.NaviArrow(app.idmate.mate.navi.map.DRIVE_TILT, { 0f }, Modifier.align(Alignment.TopStart)
            .offset(ax.dp - arrow / 2, ay.dp - arrow / 2).size(arrow))
        Box(Modifier.align(Alignment.TopStart).padding(16.dp).size(width = 480.dp, height = 200.dp).background(Color(0xFF0E3B36)),
            contentAlignment = Alignment.Center) { Text("Abbiegen (Mate Navi)", color = Color.White) }
        val density = LocalDensity.current
        androidx.compose.foundation.layout.Column(Modifier.align(Alignment.BottomStart)
            .padding(start = app.idmate.mate.navi.map.TILES_START, bottom = inset + app.idmate.mate.navi.map.TILES_BOTTOM)
            .onSizeChanged { s -> reach = with(density) { androidx.compose.ui.unit.DpSize(app.idmate.mate.navi.map.TILES_START + s.width.toDp(),
                inset + app.idmate.mate.navi.map.TILES_BOTTOM + s.height.toDp()) } },
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp)) {
            app.idmate.mate.navi.guide.NaviSpeed(52.0, 50, Modifier)
            app.idmate.mate.navi.guide.NaviEta(11_600.0, 19 * 60.0, Modifier,
                charge = app.idmate.mate.navi.charge.NaviCharge.Arrival(46.0, needsCharge = false), planKey = true)
        }
        if (share >= 0.6f) NaviRouteStrip(tripRows(), tripJams, 290_000.0, 0.0,
            Modifier.align(Alignment.TopEnd).padding(top = 20.dp, end = 10.dp, bottom = inset + 40.dp).fillMaxHeight(), labels = false,
            totalM = 400_000.0, incidents = listOf(Triple(30_000.0, 48_000.0, 9), Triple(150_000.0, 151_000.0, 8)))
        if (share < 0.3f) NaviRouteStrip(tripRows(), tripJams, 290_000.0, 210 * 60.0)
    }
}

internal val mateNavi = net.prototux.aare.ui.car.CarAppEntry("matenavi", "net.prototux.aare", "Mate Navi", null, net.prototux.aare.ui.car.CarAppKind.MATE_NAVI)

/** An area's content as CarRuntime draws it: in the car's measure (the shell's taken back by 1.3), with what the controls cover. */
@Composable internal fun PreviewPane(m: Modifier, content: @Composable () -> Unit) {
    val shell = LocalDensity.current
    val inset = net.prototux.aare.host.templates.LocalCarBottomInset.current
    Box(m) {
        CompositionLocalProvider(LocalDensity provides androidx.compose.ui.unit.Density(shell.density / 1.3f, shell.fontScale),
            net.prototux.aare.host.templates.LocalCarBottomInset provides inset * 1.3f, content = content)
    }
}

/** Mate's player with [FakeSource]. */
@Composable internal fun PreviewPlayer(hub: net.prototux.aare.media.DefaultMediaHub, source: FakeSource) =
    Box(Modifier.fillMaxSize().background(Color(0xFF101418))) { net.prototux.aare.media.NowPlayingView(hub, source, source.state.collectAsState().value) {} }
