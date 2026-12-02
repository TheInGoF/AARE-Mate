// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.ElectricCar
import androidx.compose.material.icons.rounded.EvStation
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.KeyboardVoice
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.OfflinePin
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.idmate.mate.carlink.SelfAdb
import app.idmate.mate.core.appDetails
import app.idmate.mate.core.startSafely
import app.idmate.mate.language.Language
import app.idmate.mate.navi.charge.ChargeNetworks
import app.idmate.mate.navi.charge.ChargerVisits
import app.idmate.mate.navi.charge.NetworkLogos
import app.idmate.mate.navi.guide.NaviSpeedAlert
import app.idmate.mate.navi.map.NaviTrafficSwitch
import app.idmate.mate.navi.map.RegionsPage
import app.idmate.mate.navi.search.PlacesPage
import app.idmate.mate.navi.traffic.TomTomBudget
import app.idmate.mate.navi.vehicle.VehicleModelsPage
import app.idmate.mate.phone.MateTransfer
import app.idmate.mate.phone.PanelArt
import app.idmate.mate.phone.PanelArtwork
import app.idmate.mate.speech.LocalAsr
import app.idmate.mate.speech.ModelDownload
import app.idmate.mate.speech.Voices
import app.idmate.mate.trips.LogbookPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.prototux.aare.R
import net.prototux.aare.Settings
import net.prototux.aare.audio.CaptureMethod
import net.prototux.aare.audio.CaptureMethods
import net.prototux.aare.cert.CertificateStore
import net.prototux.aare.service.ProjectionService
import net.prototux.aare.ui.theme.PhoneTheme
/** The phone side: what's connected, what's set up, and the settings. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        applyDebugExtras(intent)
        setContent { PhoneTheme(dark = isSystemInDarkTheme()) { Surface(Modifier.fillMaxSize()) { Home() } } }
    }

    // singleTask: when AARE is already open, scripts/headunit.sh's intent arrives here.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (applyDebugExtras(intent)) {
            ProjectionService.startIdleIfEnabled(this)
            recreate() // the settings screen shows the new state
        }
    }

    /** Debug builds only: lets scripts/headunit.sh switch the head unit server on over adb. Returns true if applied. */
    private fun applyDebugExtras(intent: Intent?): Boolean {
        if (!net.prototux.aare.BuildConfig.DEBUG || intent?.hasExtra("hu_server") != true) return false
        Settings(this).headUnitServer = intent.getBooleanExtra("hu_server", false)
        return true
    }
}

/**
 * The settings under their themes (System N-039, 23.11.2026: "Startseite = Alltag, alles Einstellbare unter Einstellungen
 * in Themengruppen, gleiche Begriffe überall, jede Einstellung genau einmal"), in this order, each with its heading.
 */
private enum class Group(val titleRes: Int) {
    CAR_SCREEN(R.string.settings_group_car_screen),
    NAVIGATION(R.string.settings_group_navigation),
    AUDIO(R.string.settings_group_audio),
    SPEECH(R.string.settings_group_speech),
    MESSENGER(R.string.settings_group_messenger),
    SYSTEM(R.string.settings_group_system),
}

/**
 * The pages, Android Auto style: one per topic. Those without a [group] are panels on the home page (the everyday ones),
 * the others are tiles under Einstellungen, in their group in this order.
 */
private enum class Page(val titleRes: Int, val subtitleRes: Int, val icon: ImageVector, val group: Group?) {
    // Home page: the user's own places for the navigation (O169): categories with their addresses
    PLACES(R.string.mate_panel_places, R.string.mate_panel_places_sub, androidx.compose.material.icons.Icons.Rounded.Navigation, null),
    // trips and charges seen on the tablet (System L-076/L-077, 20.11.2026: "ein Fahrtenbuch und ein Ladebuch wie IDMate"),
    // with the chargers to rate on top (N-039: everyday, not a setting)
    LOGBOOK(R.string.logbook_title, R.string.logbook_sub, Icons.Rounded.Route, null),
    // Mate Musik straight away: the account, the offline lists, its folder, the music apps (N-039)
    MUSIC(R.string.mate_page_music, R.string.mate_page_music_sub, androidx.compose.material.icons.Icons.Rounded.MusicNote, null),
    // Car screen: the look (the old pages Autobildschirm and Bedienleiste together), views, apps, dashboard
    CAR_SCREEN(R.string.setup_page_car_screen_title, R.string.setup_page_car_screen_subtitle, Icons.Rounded.Palette, Group.CAR_SCREEN),
    VIEWS(R.string.mate_page_views, R.string.mate_page_views_sub, Icons.Rounded.Bookmarks, Group.CAR_SCREEN),
    APPS(R.string.setup_page_apps_title, R.string.setup_page_apps_subtitle, Icons.Rounded.Apps, Group.CAR_SCREEN),
    DASHBOARD(R.string.mate_page_dashboard, R.string.mate_page_dashboard_sub, Icons.Rounded.Dashboard, Group.CAR_SCREEN),
    // Navigation
    NAVI(R.string.mate_page_navi, R.string.mate_page_navi_sub, androidx.compose.material.icons.Icons.Rounded.Navigation, Group.NAVIGATION),
    // the route options (O181, O205): what is avoided, the traffic, the charge levels, the charging networks - the
    // same name as at the car (Navi I-059)
    ROUTING(R.string.mate_panel_routing, R.string.mate_panel_routing_sub, Icons.Rounded.EvStation, Group.NAVIGATION),
    // the map server for Mate Navi: its Tailscale address and the gate's token (wish of 16.11.2026)
    MAP_SERVER(R.string.mapserver_title, R.string.mapserver_sub, androidx.compose.material.icons.Icons.Rounded.Map, Group.NAVIGATION),
    // the map server's region packages for driving without the net (server handover 16.11.2026)
    REGIONS(R.string.regions_title, R.string.regions_sub, Icons.Rounded.OfflinePin, Group.NAVIGATION),
    // Audio: the phone's sound in the car (with the ring and the music under a voice), and Mate's sound
    AUDIO(R.string.audio_settings_title, R.string.audio_page_subtitle, Icons.AutoMirrored.Rounded.VolumeUp, Group.AUDIO),
    SOUND(R.string.mate_page_sound, R.string.mate_page_sound_sub, Icons.Rounded.GraphicEq, Group.AUDIO),
    // Speech: every voice in one place (17.11.2026: "Ich finde das Menü ständig nicht, weil wir drei Sprachmenüs haben und
    // dieses heißt leider nicht so"), the speech recognition, the assistant
    VOICES(R.string.mate_page_voices, R.string.mate_page_voices_sub, Icons.Rounded.RecordVoiceOver, Group.SPEECH),
    SPEECH(R.string.mate_page_speech, R.string.mate_page_speech_sub, Icons.Rounded.KeyboardVoice, Group.SPEECH),
    ASSISTANT(R.string.assistant_settings_title, R.string.assistant_page_subtitle, Icons.Rounded.Mic, Group.SPEECH),
    MESSAGES(R.string.msg_settings_title, R.string.msg_page_subtitle, Icons.Rounded.Forum, Group.MESSENGER),
    // System: the connection, the car's data, the developer things, and all settings into one file and back
    // (17.11.2026: the first release comes with a new key - Mate installed afresh)
    // System L-119: Mate's three models of the car, to look at (consumption, charging, warming the battery)
    VEHICLE(R.string.vehicle_title, R.string.vehicle_sub, Icons.Rounded.ElectricCar, Group.SYSTEM),
    CONNECTION(R.string.setup_page_connection_title, R.string.setup_page_connection_subtitle, Icons.Rounded.Bluetooth, Group.SYSTEM),
    CAR_DATA(R.string.setup_page_car_data_title, R.string.setup_page_car_data_subtitle, Icons.Rounded.DirectionsCar, Group.SYSTEM),
    ADVANCED(R.string.setup_page_advanced_title, R.string.setup_page_advanced_subtitle, Icons.Rounded.Tune, Group.SYSTEM),
    TRANSFER(R.string.transfer_title, R.string.transfer_sub, Icons.Rounded.Bookmarks, Group.SYSTEM),
}

@Composable
private fun Home() {
    val ctx = LocalContext.current
    val settings = remember { Settings(ctx) }
    val certs = remember { CertificateStore(ctx) }
    val state by ProjectionService.state.collectAsState()
    var refresh by remember { mutableIntStateOf(0) }
    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    // the settings of Mate and the system behind one panel (O169); a page opened from there goes back to that list
    var inSettings by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { SelfAdb.ensureShizuku(ctx, "phone app opened"); ProjectionService.startIdleIfEnabled(ctx); ProjectionService.probeUsb(ctx); ProjectionService.probeWireless(ctx) }
    // Re-check permissions and capture methods whenever the user comes back to the app.
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) refresh++ }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    // no back arrows on the pages (18.11.2026): the system's back goes up one level - a page to the home page or the list
    BackHandler(enabled = page != null || inSettings) { if (page != null) page = null else inSettings = false }

    AnimatedContent(page, label = "page", transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(100)) }) { p ->
        if (p == null) {
            LazyColumn(
                Modifier.fillMaxSize().systemBarsPadding(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item { Header() }
                item { FirstStartCard() }
                item { RecorderCard() }
                // connected (or a car to trust): the card at the top; not connected only a pill at the bottom (18.11.2026)
                if (state.connected || state.pendingTrust != null) item { StatusCard(state) }
                item { Setup(state, refresh, { refresh++ }) { page = it } }
                if (!inSettings) {
                    // the home page: panels for what the user makes their own, one panel for all settings (O169)
                    item { HomePanels(connected = state.connected, open = { page = it }, openSettings = { inSettings = true }) }
                } else {
                    item { Text(stringResource(R.string.mate_panel_settings), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 8.dp)) }
                    // the themes, each under its heading (N-039)
                    Group.entries.forEach { group ->
                        item {
                            Text(stringResource(group.titleRes), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 8.dp, bottom = 0.dp))
                        }
                        // smaller tiles than the home page's (18.11.2026: "Einstellungen wird auch in Kacheln dargestellt, aber kleinere")
                        item { SettingsTiles(Page.entries.filter { it.group == group }) { page = it } }
                    }
                }
                // the sound to the car with the screen off (19.11.2026, crackle in standby): Mate out of the battery optimisation
                item { BatteryOptimisationCard() }
                if (!state.connected && state.pendingTrust == null) item { NotConnectedPill(state) }
                item { About() }
            }
        } else {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 28.dp, end = 8.dp, top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(p.titleRes), style = MaterialTheme.typography.titleLarge)
                }
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    when (p) {
                        Page.CAR_SCREEN -> item { CarScreenSettings(settings) }
                        Page.PLACES -> item { PlacesPage() }
                        Page.ROUTING -> {
                            // O181: what Mate Navi's routes avoid (Valhalla's costing options), read when a route is planned
                            item { Section(stringResource(R.string.navi_avoid_title)) {
                                var ferries by remember { mutableStateOf(settings.avoidFerries) }
                                var motorways by remember { mutableStateOf(settings.avoidMotorways) }
                                var tolls by remember { mutableStateOf(settings.avoidTolls) }
                                var borders by remember { mutableStateOf(settings.avoidBorders) }
                                Toggle(stringResource(R.string.navi_avoid_ferries), stringResource(R.string.navi_avoid_ferries_sub), ferries) { ferries = it; settings.avoidFerries = it }
                                Toggle(stringResource(R.string.navi_avoid_motorways), stringResource(R.string.navi_avoid_motorways_sub), motorways) { motorways = it; settings.avoidMotorways = it }
                                Toggle(stringResource(R.string.navi_avoid_tolls), stringResource(R.string.navi_avoid_tolls_sub), tolls) { tolls = it; settings.avoidTolls = it }
                                Toggle(stringResource(R.string.navi_avoid_borders), stringResource(R.string.navi_avoid_borders_sub), borders) { borders = it; settings.avoidBorders = it }
                            } }
                            // F2 at the phone too (Navi I-059): the traffic on Mate Navi's map, the same switch as in the car's
                            // route options, with the day's TomTom calls under it
                            item { Section(stringResource(R.string.routing_traffic_title)) {
                                var traffic by remember { mutableStateOf(settings.trafficShown) }
                                val budget = TomTomBudget
                                Toggle(stringResource(R.string.navi_traffic_shown), stringResource(if (budget.exhausted(ctx)) R.string.navi_traffic_budget_out
                                    else R.string.navi_traffic_budget, budget.usedToday(ctx), TomTomBudget.LIMIT), traffic) {
                                    traffic = it; settings.trafficShown = it; NaviTrafficSwitch.on.value = it }
                            } }
                            // O205: the charge levels of the charging plan
                            item { Section(stringResource(R.string.routing_charge_title)) {
                                val offLabel = stringResource(R.string.routing_min_minutes_off)
                                var atCharger by remember { mutableStateOf(settings.chargeMinAtCharger.toString()) }
                                var atDest by remember { mutableStateOf(settings.chargeMinAtDestination.toString()) }
                                var atHome by remember { mutableStateOf(settings.chargeMinAtHome.toString()) }
                                var max by remember { mutableStateOf(settings.chargeMaxLevel.toString()) }
                                val low = listOf(5, 10, 15, 20).map { "$it" to "$it %" }
                                Choices(stringResource(R.string.routing_min_charger), low, atCharger) { atCharger = it; settings.chargeMinAtCharger = it.toInt() }
                                Spacer(Modifier.height(12.dp))
                                Choices(stringResource(R.string.routing_min_destination), listOf(5, 10, 15, 20, 30).map { "$it" to "$it %" }, atDest) { atDest = it; settings.chargeMinAtDestination = it.toInt() }
                                Spacer(Modifier.height(12.dp))
                                Choices(stringResource(R.string.routing_min_home), low, atHome) { atHome = it; settings.chargeMinAtHome = it.toInt() }
                                Text(stringResource(R.string.routing_min_home_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(12.dp))
                                Choices(stringResource(R.string.routing_max_level), listOf(70, 80, 90, 100).map { "$it" to "$it %" }, max) { max = it; settings.chargeMaxLevel = it.toInt() }
                                Text(stringResource(R.string.routing_max_level_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(12.dp))
                                var minMin by remember { mutableStateOf(settings.chargeMinMinutes.toString()) }
                                Choices(stringResource(R.string.routing_min_minutes), listOf(0, 5, 10, 15, 20).map { "$it" to if (it == 0) offLabel else "$it min" }, minMin) { minMin = it; settings.chargeMinMinutes = it.toInt() }
                                Text(stringResource(R.string.routing_min_minutes_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(12.dp))
                                var extra by remember { mutableStateOf(settings.chargeStopExtraMin.toString()) }
                                Choices(stringResource(R.string.routing_stop_extra), listOf(0, 2, 3, 5, 8).map { "$it" to "+$it min" }, extra) { extra = it; settings.chargeStopExtraMin = it.toInt() }
                                Text(stringResource(R.string.routing_stop_extra_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } }
                            // O205/O213: the networks to charge at - only these (others only where they do not reach) or preferred
                            item { Section(stringResource(R.string.routing_networks_title)) {
                                var chosen by remember { mutableStateOf(settings.chargeNetworks) }
                                Text(stringResource(R.string.routing_networks_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.height(10.dp))
                                @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ChargeNetworks.ALL.forEach { n ->
                                        val on = n.id in chosen
                                        // O210: the network's logo in the chip, on its light plate
                                        val logo = NetworkLogos.of(n.id)
                                        androidx.compose.material3.FilterChip(selected = on, label = { Text(n.name) },
                                            leadingIcon = if (logo == null) null else { { androidx.compose.foundation.Image(
                                                androidx.compose.ui.res.painterResource(logo), null,
                                                Modifier.height(20.dp).width(36.dp).clip(RoundedCornerShape(4.dp))
                                                    .background(androidx.compose.ui.res.colorResource(R.color.mate_logo_plate)).padding(2.dp)) } },
                                            // chosen ones keep a tick: the logo took the place of the chip's own (16.11.2026)
                                            trailingIcon = if (on) { { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Check, null,
                                                Modifier.size(18.dp)) } } else null,
                                            onClick = {
                                            chosen = if (on) chosen - n.id else chosen + n.id; settings.chargeNetworks = chosen })
                                    }
                                }
                                // O213: only these, or preferred
                                var only by remember { mutableStateOf(settings.chargeNetworksOnly) }
                                Spacer(Modifier.height(12.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                                        Text(stringResource(R.string.routing_networks_only), style = MaterialTheme.typography.bodyLarge)
                                        Text(stringResource(R.string.routing_networks_only_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    androidx.compose.material3.Switch(only, { only = it; settings.chargeNetworksOnly = it }, enabled = chosen.isNotEmpty())
                                }
                            } }
                        }
                        Page.MAP_SERVER -> item { MapServerPage(settings) }
                        Page.REGIONS -> item { RegionsPage() }
                        Page.TRANSFER -> item { TransferPage() }
                        // System L-113: trips, charges (with the chargers to rate, where the count on the panel leads, N-039)
                        // and the chargers rated, as tabs of the page
                        Page.LOGBOOK -> item { LogbookPage() }
                        Page.DASHBOARD -> {
                            item { DashboardCard(settings, refresh) }
                            item { VehicleKindCard(settings) }
                        }
                        Page.NAVI -> {
                            item { NaviChoiceCard() }
                            // O194: the optional speed limit warning - off by default, how far over, how often, tone, volume
                            item { Section(stringResource(R.string.speed_warn_title)) {
                                var on by remember { mutableStateOf(settings.speedWarn) }
                                Toggle(stringResource(R.string.speed_warn_on), stringResource(R.string.speed_warn_on_sub), on) { on = it; settings.speedWarn = it }
                                if (on) {
                                    var over by remember { mutableStateOf(settings.speedWarnOver.toString()) }
                                    var times by remember { mutableStateOf(settings.speedWarnTimes.toString()) }
                                    var tone by remember { mutableStateOf(settings.speedWarnTone) }
                                    var vol by remember { mutableStateOf(settings.speedWarnVolume.toString()) }
                                    fun sample() = NaviSpeedAlert.play(NaviSpeedAlert.tone(tone), vol.toInt() / 100f, times.toInt())
                                    Spacer(Modifier.height(12.dp))
                                    Choices(stringResource(R.string.speed_warn_over), listOf(3, 5, 10, 15, 20).map { "$it" to "+$it" }, over) { over = it; settings.speedWarnOver = it.toInt() }
                                    Spacer(Modifier.height(12.dp))
                                    Choices(stringResource(R.string.speed_warn_times), listOf("1", "2", "3").map { it to it + "×" }, times) { times = it; settings.speedWarnTimes = it.toInt(); sample() }
                                    Spacer(Modifier.height(12.dp))
                                    Choices(stringResource(R.string.speed_warn_tone), listOf("gong" to stringResource(R.string.speed_warn_tone_gong), "beep" to stringResource(R.string.speed_warn_tone_beep),
                                        "double" to stringResource(R.string.speed_warn_tone_double), "bell" to stringResource(R.string.speed_warn_tone_bell)), tone) { tone = it; settings.speedWarnTone = it; sample() }
                                    Spacer(Modifier.height(12.dp))
                                    Choices(stringResource(R.string.speed_warn_volume), listOf("25", "50", "70", "100").map { it to "$it %" }, vol) { vol = it; settings.speedWarnVolume = it.toInt(); sample() }
                                    Spacer(Modifier.height(6.dp))
                                    Text(stringResource(R.string.speed_warn_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            } }
                            // O107: charging stops in Google Maps - not for a combustion car (Fahrzeugart on the page Dashboard)
                            if (!settings.combustion) item { Section(stringResource(R.string.setup_section_ev_route)) { EvRouteChoice(settings) } }
                            // O174: Mate Navi's frame rate, an even 30 by default, the video's rate for tests
                            item { Section(stringResource(R.string.navi_fps_title)) {
                                var fps by remember { mutableStateOf(settings.naviFps) }
                                Choices("", listOf("30" to stringResource(R.string.navi_fps_30), "video" to stringResource(R.string.navi_fps_video)), fps) {
                                    fps = it; settings.naviFps = it }
                                Text(stringResource(R.string.navi_fps_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } }
                        }
                        Page.MUSIC -> {
                            item { MusicCard(refresh) }
                            item { MusicOfflineCard(refresh) }
                            // its own place for the downloads (23.11.2026: "ein extra Speicherort … damit man die getrennt verlinken kann")
                            // its own folder on the card (System L-100, 23.11.2026: "ich möchte auf der SD-Karte wirklich einen
                            // Ordner anlegen können für Mate Music") instead of choosing between device and card
                            item { MusicFolderCard() }
                            item { MusicChoiceCard() }
                        }
                        Page.SOUND -> {
                            item { SoundCard(settings) }
                            item { LevelCard(settings) }
                        }
                        Page.VIEWS -> item { ViewsCard() }
                        Page.SPEECH -> item { SpeechCard() }
                        Page.APPS -> item { AppsCard(settings, refresh) }
                        Page.ASSISTANT -> item { AssistantCard(settings) }
                        Page.MESSAGES -> item { MessageSettings(settings, refresh) }
                        Page.VOICES -> item { VoiceCard(settings) }
                        Page.AUDIO -> {
                            item { AudioSettings(settings, state, refresh) { refresh++ } }
                            // the ring in the car while a call comes in (18.11.2026: "verschiedene Klingeltöne, die wir in der App einstellen können")
                            item { RingtoneSection(settings) }
                            // System I-157, O-043: the tablet without the car - a donor device stays silent
                            item { WithoutCarSection(settings) }
                            item { PromptDuckSection(settings) }
                            item { DuckSection(settings) }
                        }
                        Page.CONNECTION -> item { ConnectionSettings(settings, refresh) }
                        Page.CAR_DATA -> item { CarDataCard() }
                        Page.VEHICLE -> {
                            item { VehicleModelsPage() }
                            item { ModelDataCard() }       // System L-128: the models' data as a file
                        }
                        Page.ADVANCED -> {
                            item { HeadUnitServerSettings(settings) }
                            item { CertificatesCard(certs, state) }
                            item { VehicleOverridesCard() }
                            // before the log, which grows long
                            item { TestingCard(settings) }
                            item { LogCard() }
                        }
                    }
                }
            }
        }
    }
}

private class HomePanel(val art: PanelArt, val title: Int, val subtitle: Int, val accent: Boolean = false,
    /** A count shown at the corner (Navi L-005: charges to look at); 0 = none. */
    val badge: Int = 0, val onClick: () -> Unit)

/** The home page's panels: a plain line drawing, a title and a line under it; two or three in a row. */
@Composable
private fun HomePanels(connected: Boolean, open: (Page) -> Unit, openSettings: () -> Unit) {
    val ctx = LocalContext.current
    val visits = ChargerVisits
    val fresh = remember(visits.changes.intValue) { runCatching { visits.freshCount(ctx) }.getOrDefault(0) }
    // a panel that opens one of the pages, with the page's own title and line
    fun page(art: PanelArt, pg: Page, badge: Int = 0) = HomePanel(art, pg.titleRes, pg.subtitleRes, badge = badge) { open(pg) }
    val panels = listOfNotNull(
        // the car screen on the phone, while no car is connected: first, in Mate's colour (18.11.2026: "Autobildschirm-
        // Vorschau wird zu Dashboard-starten-Kachel, in Türkis, negativ zu den anderen, oben links die erste Kachel")
        if (!connected) HomePanel(PanelArt.DASH, R.string.mate_panel_dash_start, R.string.mate_panel_dash_start_sub, accent = true) {
            ctx.startActivity(Intent(ctx, CarPreviewActivity::class.java)) } else null,
        page(PanelArt.PLACES, Page.PLACES),
        // N-039: the logbook with the charges to rate counted (the count was on Routenplanung before, Navi L-005)
        page(PanelArt.LOGBOOK, Page.LOGBOOK, badge = fresh),
        page(PanelArt.MUSIC, Page.MUSIC),
        HomePanel(PanelArt.SETTINGS, R.string.mate_panel_settings, R.string.mate_panel_settings_sub, onClick = openSettings),
    )
    TileGrid(panels, narrow = 2, wide = 3, gap = 16.dp) { p, m -> PanelCard(p, m, p.onClick) }
}

/** Tiles in rows of [narrow] or, on a wide screen, [wide]; each row as high as its highest tile, a short row left open. */
@Composable
private fun <T> TileGrid(items: List<T>, narrow: Int, wide: Int, gap: androidx.compose.ui.unit.Dp, cell: @Composable (T, Modifier) -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth > 840.dp) wide else narrow
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            items.chunked(columns).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(gap), modifier = Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Max)) {
                    row.forEach { cell(it, Modifier.weight(1f).then(Modifier.fillMaxSize())) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun PanelCard(p: HomePanel, modifier: Modifier, onClick: () -> Unit) {
    // the accent tile the other way round: Mate's colour as its ground, the drawing and words dark on it
    val line = if (p.accent) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary
    val ground = if (p.accent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer
    val text = if (p.accent) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    val sub = if (p.accent) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.75f) else MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier.clip(RoundedCornerShape(24.dp)).background(ground).clickable(onClick = onClick)
        .padding(20.dp)) {
        Box(Modifier.fillMaxWidth()) {
            PanelArtwork(p.art, line, line.copy(alpha = 0.38f), Modifier.fillMaxWidth().height(96.dp))
            // Navi L-005: a small count, out of the way, that does not urge
            if (p.badge > 0) Text(p.badge.toString(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.align(Alignment.TopEnd).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primary)
                    .padding(horizontal = 8.dp, vertical = 2.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text(stringResource(p.title), style = MaterialTheme.typography.titleMedium, color = text)
        Text(stringResource(p.subtitle), style = MaterialTheme.typography.bodySmall, color = sub, maxLines = 2)
    }
}

/**
 * The first start (18.11.2026: "Beim Einrichten der App, wenn sie vorher nicht installiert war, erfragen, ob eine alte App-
 * Datenbank wiederhergestellt werden soll ... alles andere wie Stimmen und Spracherkennung müsste er beim Erststart nachladen,
 * und das angezeigt wird: es werden noch Pakete heruntergeladen, damit die App in ihren Grundfunktionen funktioniert"):
 * on a fresh install first the question for a backup (the ZIP of "Einstellungen übertragen"), then the base packages - the
 * speech recognition and the voice - loaded with their progress. The base packages card also shows when one is missing later.
 */
@Composable
private fun FirstStartCard() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("mate_first_start", android.content.Context.MODE_PRIVATE) }
    val fresh = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).let { it.firstInstallTime == it.lastUpdateTime } }.getOrDefault(false)
    }
    var restoreAsked by remember { mutableStateOf(prefs.getBoolean("restore_asked", !fresh)) }
    var busy by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    // restored: the settings are read when the app starts - the way to start again (System I-100d)
    var restored by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = ""
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { MateTransfer.import(ctx, uri, {}) { w -> scope.launch { busy = w } } } }
            busy = null
            restored = r.isSuccess
            note = r.fold({ ctx.getString(R.string.transfer_loaded, it) }, { ctx.getString(R.string.first_restore_failed, it.message ?: it.javaClass.simpleName) })
            restoreAsked = true; prefs.edit().putBoolean("restore_asked", true).apply()
        }
    }
    // which car (18.11.2026: "beim Einrichten gleich fragen, ob man ein EV oder einen Verbrenner fährt - vielleicht Spaceship
    // oder Dinosaurier - mit dem Hinweis, dass sich Dashboard und Navigation daraufhin anpassen"), then the note on the
    // car's connection (an OBD2 adapter that lets the car sleep)
    var carAsked by remember { mutableStateOf(prefs.getBoolean("car_asked", !fresh)) }
    var obdShown by remember { mutableStateOf(prefs.getBoolean("obd_shown", !fresh)) }
    if (restoreAsked && !carAsked) {
        val st = remember { Settings(ctx) }
        Section(stringResource(R.string.first_car_title)) {
            Text(stringResource(R.string.first_car_hint), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf(false to stringResource(R.string.first_car_ev), true to stringResource(R.string.first_car_ice)).forEach { (ice, label) ->
                    androidx.compose.material3.OutlinedButton(onClick = {
                        st.combustion = ice  // Settings.evModelSource follows it
                        carAsked = true; prefs.edit().putBoolean("car_asked", true).apply()
                    }, modifier = Modifier.weight(1f).height(72.dp)) { Text(label, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.first_car_later), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    if (restoreAsked && carAsked && !obdShown) {
        Section(stringResource(R.string.first_obd_title)) {
            Text(stringResource(R.string.first_obd_hint), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.first_obd_warning), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(12.dp))
            androidx.compose.material3.Button(onClick = { obdShown = true; prefs.edit().putBoolean("obd_shown", true).apply() }) {
                Text(stringResource(R.string.first_obd_ok))
            }
        }
        return
    }
    if (!restoreAsked) {
        Section(stringResource(R.string.first_restore_title)) {
            Text(stringResource(R.string.first_restore_hint), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            val b = busy
            if (b != null) {
                Text(stringResource(R.string.transfer_now, b), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.Button(onClick = { load.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text(stringResource(R.string.first_restore_pick)) }
                androidx.compose.material3.OutlinedButton(onClick = { restoreAsked = true; prefs.edit().putBoolean("restore_asked", true).apply() }) {
                    Text(stringResource(R.string.first_restore_new))
                }
            }
        }
        return
    }
    // the base packages: Whisper base and the voice Thorsten. 18.11.2026 (asked: "nur im WLAN oder nach Rückfrage?" -
    // "Nach Rückfrage"): Mate asks before it loads them - it loaded them by itself at every start, over mobile data too,
    // and a voice deleted on purpose came back. "Nicht laden" is kept: no more asking, they can be loaded under Sprache.
    val progress = ModelDownload.progress
    val asrKey = LocalAsr.STANDARD
    // the device language's first voice (Thorsten in German, Lessac in English)
    val firstVoice = Voices.standard()
    val voiceKey = if (firstVoice.id == "piper") ModelDownload.VOICE else firstVoice.id
    val asrThere = asrKey in LocalAsr.installed(ctx) || progress[asrKey] == 1f
    val voice = firstVoice
    // any voice of the device will do, not only Thorsten (18.11.2026: "ich habe eine Sprache installiert, das reicht mir
    // vollkommen aus")
    val voiceThere = Voices.ALL.filter { it.lang == Language.code }.any { runCatching { Voices.available(ctx, it) }.getOrDefault(false) } ||
        Voices.available(ctx, voice) || progress[voiceKey] == 1f
    var declined by remember { mutableStateOf(prefs.getStringSet("packages_declined", emptySet())?.toSet() ?: emptySet()) }
    fun load(key: String) {
        when {
            key != voiceKey -> ModelDownload.start(ctx, key)
            firstVoice.id == "piper" -> ModelDownload.startVoice(ctx)
            else -> ModelDownload.startKokoro(ctx, firstVoice)
        }
    }
    val packages = listOf(Triple(stringResource(R.string.first_packages_asr), asrKey, asrThere), Triple(stringResource(R.string.first_packages_voice), voiceKey, voiceThere))
    val missing = packages.filter { !it.third }
    // to ask for: missing, not refused, not loading (or failed) in this run
    // asked only while setting up a fresh install (18.11.2026: "das soll er eigentlich nur beim Einrichten anzeigen und
    // nicht dauerhaft darauf hinweisen"); later the packages are loaded under Sprache
    val toAsk = if (!fresh) emptyList() else missing.filter { it.second !in declined && progress[it.second] == null }
    val running = missing.filter { progress[it.second].let { p -> p != null && (p in 0f..1f || p == -1f) } }
    if (toAsk.isEmpty() && running.isEmpty() && note == null) return
    Section(stringResource(if (running.isNotEmpty()) R.string.first_packages_title else if (toAsk.isNotEmpty()) R.string.first_packages_ask_title else R.string.first_restore_done_title)) {
        note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary); Spacer(Modifier.height(8.dp)) }
        // not while packages load: starting again would break them off
        if (note != null && restored && running.isEmpty()) {
            androidx.compose.material3.Button(onClick = { restartMate(ctx) }) { Text(stringResource(R.string.transfer_restart)) }
            Spacer(Modifier.height(8.dp))
        }
        if (toAsk.isNotEmpty()) {
            Text(stringResource(R.string.first_packages_ask), style = MaterialTheme.typography.bodyMedium)
            toAsk.forEach { (label, _, _) -> Text("• $label", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 6.dp)) }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.Button(onClick = { toAsk.forEach { load(it.second) } }) { Text(stringResource(R.string.first_packages_load)) }
                androidx.compose.material3.OutlinedButton(onClick = {
                    declined = declined + toAsk.map { it.second }
                    prefs.edit().putStringSet("packages_declined", declined).apply()
                }) { Text(stringResource(R.string.first_packages_skip)) }
            }
        }
        running.forEach { (label, key, _) ->
            val p = progress[key]
            Spacer(Modifier.height(10.dp))
            Text(label + " – " + when { p == -1f -> stringResource(R.string.speech_model_failed); p != null -> "${(p * 100).toInt()} %"; else -> stringResource(R.string.first_packages_waiting) },
                style = MaterialTheme.typography.bodyLarge)
            if (p != null && p >= 0f) androidx.compose.material3.LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
            if (p == -1f) androidx.compose.material3.TextButton(onClick = { load(key) }) { Text(stringResource(R.string.first_packages_retry)) }
        }
        if (toAsk.isEmpty() && running.isEmpty()) androidx.compose.material3.TextButton(onClick = { note = null }) { Text(stringResource(R.string.first_packages_ok)) }
    }
}

/** The settings as small tiles: the page's sign, its name and one line; three or four in a row. */
@Composable
private fun SettingsTiles(pages: List<Page>, open: (Page) -> Unit) {
    TileGrid(pages, narrow = 3, wide = 4, gap = 12.dp) { pg, m ->
        Column(m.clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable { open(pg) }.padding(14.dp)) {
            Icon(pg.icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(10.dp))
            Text(stringResource(pg.titleRes), style = MaterialTheme.typography.titleSmall, maxLines = 2)
            Text(stringResource(pg.subtitleRes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
        }
    }
}

/** Not connected: one wide pill at the bottom of the page, the hint and an error if there was one (18.11.2026). */
@Composable
private fun NotConnectedPill(state: ProjectionService.State) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(32.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .padding(horizontal = 24.dp, vertical = 14.dp)) {
        Text(stringResource(R.string.notif_status_not_connected), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.setup_status_disconnected_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        state.lastError?.let { Text(stringResource(R.string.setup_status_last_error, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun StatusCard(state: ProjectionService.State) {
    val ctx = LocalContext.current
    val bg = if (state.connected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(bg).padding(24.dp)) {
        Text(if (state.connected) state.status else stringResource(R.string.notif_status_not_connected), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(6.dp))
        val certLabel = stringResource(R.string.setup_status_certificate, state.certificate)
        val disconnectedHint = stringResource(R.string.setup_status_disconnected_hint)
        val detail = when {
            state.connected -> listOf(state.transport, state.video, certLabel).filter { it.isNotBlank() }.joinToString("\n")
            else -> disconnectedHint
        }
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        state.lastError?.let {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.setup_status_last_error, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        // The same Trust as the notification's, for when notifications are off.
        state.pendingTrust?.let { p ->
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.notif_trust_reconnect_suffix, stringResource(R.string.notif_trust_warning)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            val trustLabel = stringResource(if (p.changed) R.string.setup_trust_new_cert else R.string.setup_trust_head_unit)
            Pill(stringResource(R.string.setup_trust_fingerprint_suffix, trustLabel, p.fingerprint.take(16)), null) { ProjectionService.trust(ctx, p.peerKey, p.fingerprint) }
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.connected) Pill(stringResource(R.string.setup_disconnect), null) { ProjectionService.stop(ctx) }
        }
    }
}

@Composable
private fun Setup(state: ProjectionService.State, refresh: Int, recheck: () -> Unit, open: (Page) -> Unit) {
    val ctx = LocalContext.current
    fun granted(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    val activity = ctx as? android.app.Activity
    val settings = remember { Settings(ctx) }
    fun rationale(p: String) = activity != null && ActivityCompat.shouldShowRequestPermissionRationale(activity, p)
    // The rationale of each permission just before the request, and the ones asked for in an earlier one.
    var rationaleBefore by remember { mutableStateOf(emptySet<String>()) }
    var askedBefore by remember { mutableStateOf(emptySet<String>()) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        recheck()
        // Denied twice, a permission is no longer asked for: the request answers at once and the row
        // would seem dead, so open AARE's system settings to grant it there.
        val blocked = activity != null && result.filterValues { !it }.keys.any {
            permissionBlocked(it in rationaleBefore, rationale(it), it in askedBefore)
        }
        if (blocked) ctx.startSafely(appDetails(ctx))
    }
    // Only the permissions this Android version has: a newer one reads as denied on older releases and
    // can't be requested, so setup would never finish. Before 12, Bluetooth and Wi-Fi scans need location.
    // Android 12+ ignores a request for fine location without coarse; precise stays required (wireless
    // before 13, car apps' location).
    val runtimePerms = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        add(Manifest.permission.ACCESS_COARSE_LOCATION); add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) { add(Manifest.permission.BLUETOOTH_CONNECT); add(Manifest.permission.BLUETOOTH_SCAN) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) { add(Manifest.permission.POST_NOTIFICATIONS); add(Manifest.permission.NEARBY_WIFI_DEVICES) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) add(Manifest.permission.ACCESS_LOCAL_NETWORK)
        addAll(listOf(Manifest.permission.CALL_PHONE, Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_CONTACTS, Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALENDAR))
    }
    @Suppress("UNUSED_EXPRESSION") refresh
    val perms = runtimePerms.all(::granted)
    val notificationAccess = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
    val audio = CaptureMethods.audioPolicyAvailable(ctx) || CaptureMethods.shizukuAvailable() || state.audioCapture
    if (perms && notificationAccess && audio) return

    Section(stringResource(R.string.setup_finish_title)) {
        Check(stringResource(R.string.setup_check_permissions_title), stringResource(R.string.setup_check_permissions_subtitle), perms) {
            rationaleBefore = runtimePerms.filter(::rationale).toSet()
            askedBefore = settings.requestedPermissions
            settings.requestedPermissions = askedBefore + runtimePerms
            permissions.launch(runtimePerms.toTypedArray())
        }
        Check(stringResource(R.string.setup_check_notification_access_title), stringResource(R.string.setup_check_notification_access_subtitle), notificationAccess) {
            ctx.startSafely(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS), appDetails(ctx))
        }
        Check(stringResource(R.string.audio_settings_title), stringResource(R.string.setup_check_audio_subtitle), audio) { open(Page.AUDIO) }
    }
}

@Composable
internal fun Check(title: String, subtitle: String, done: Boolean, changeLabel: String? = null, onClick: () -> Unit) {
    // a done row stays tappable when it can be changed (changeLabel)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(enabled = !done || changeLabel != null, onClick = onClick).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(if (done) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null,
            tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!done) Text(stringResource(R.string.setup_action_set_up), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        else if (changeLabel != null) Text(changeLabel, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * Whether a permission the request just denied can no longer be asked for (main setup row). Since Android 11,
 * backing out of the dialog also denies with no rationale, as before any request: so it counts as refused for
 * good only if the rationale went from shown to gone (refused a second time), or it was asked for in an earlier
 * request and still has none (blocked back then).
 */
internal fun permissionBlocked(rationaleBefore: Boolean, rationaleAfter: Boolean, askedBefore: Boolean): Boolean =
    !rationaleAfter && (rationaleBefore || askedBefore)

internal const val SHIZUKU_REQUEST = 42

/** The name of a way to bring the phone's sound to the car, in the phone's language. */
@Composable
internal fun methodLabel(m: CaptureMethod): String = stringResource(when (m) {
    CaptureMethod.AUDIO_POLICY -> R.string.audio_method_policy
    CaptureMethod.SHIZUKU_POLICY -> R.string.audio_method_shizuku_policy
    CaptureMethod.SHIZUKU -> R.string.audio_method_shizuku
    CaptureMethod.PLAYBACK_CAPTURE -> R.string.audio_method_playback
})

/** Starts Mate again: the settings are read when the app starts (after a restore). */
internal fun restartMate(ctx: Context) {
    ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.let { i -> ctx.startActivity(android.content.Intent.makeRestartActivityTask(i.component)) }
    Runtime.getRuntime().exit(0)
}
