// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.ui

import androidx.compose.ui.platform.LocalResources
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import app.idmate.mate.dash.DashStatus
import app.idmate.mate.link.SetupActivity
import app.idmate.mate.navi.vehicle.CarDataService
import app.idmate.mate.navi.vehicle.EnergyModel
import app.idmate.mate.shell.IDMATE_PACKAGE
import app.idmate.mate.shell.MateViews
import java.text.DateFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.prototux.aare.R
import net.prototux.aare.Settings
import net.prototux.aare.appTrim
import net.prototux.aare.car.CarData
import net.prototux.aare.host.CarAppCatalog
import net.prototux.aare.knownCars
import net.prototux.aare.service.ProjectionService
import net.prototux.aare.setAppTrim
import net.prototux.aare.setSize
import net.prototux.aare.size

// Tablet app: the car (kind, data, overrides), the car screen, saved views, the dashboard, the navigation and music apps.

/**
 * The kind of car (O99, System I-117a): electric or combustion, set as the first start sets it - a combustion car loses
 * the dashboard's battery data and the charging stops in Google Maps, Mate keeps its basic areas. It was three switches
 * (first start, Dashboard, Navi) that ran apart.
 */
@Composable
internal fun VehicleKindCard(settings: Settings) {
    var ice by remember { mutableStateOf(settings.combustion) }
    Section(stringResource(R.string.vehicle_kind_title)) {
        Choices("", listOf("ev" to stringResource(R.string.vehicle_kind_ev), "ice" to stringResource(R.string.vehicle_kind_ice)), if (ice) "ice" else "ev") {
            ice = it == "ice"
            settings.combustion = ice
        }
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.vehicle_kind_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
private const val CHOICE_PREFS = "idmate_choice"   // the car screen reads the same (ui/car/IdmateShell.kt, AreaChoice)
private val NO_MUSIC = setOf("com.google.android.projection.gearhead", "com.android.bluetooth", "com.google.android.googlequicksearchbox")
private class PickApp(val pkg: String, val label: String, val icon: android.graphics.Bitmap?)
/** One app of a choice: a tap makes it the default; [pinned], where given, keeps it shown beside the default. */
@Composable
private fun PickRow(app: PickApp, selected: Boolean, pinned: Boolean?, onPin: (Boolean) -> Unit, onPick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onPick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.RadioButton(selected = selected, onClick = onPick)
        if (app.icon != null) Image(app.icon.asImageBitmap(), null, Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)))
        else Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
            Text(app.label.take(1), color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Spacer(Modifier.width(12.dp))
        Text(app.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (pinned != null) androidx.compose.material3.Checkbox(checked = pinned, onCheckedChange = onPin)
    }
}
/** The apps that can fill the navigation area, Mate Navi first (the navigation page and the saved views). */
private fun naviPicks(ctx: android.content.Context): List<PickApp> =
            net.prototux.aare.host.CarAppCatalog.query(ctx)
                .filter { it.isNavigation && it.packageName != ctx.packageName && it.packageName !in NO_MUSIC && it.packageName != IDMATE_PACKAGE }
                .distinctBy { it.packageName }
                .map { PickApp(it.packageName, runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(it.packageName, 0)).toString() }.getOrDefault(it.label), it.icon) }
                // and the apps with a private car screen of their own (Google Maps), which the car's navigation area takes too
                .plus(net.prototux.aare.host.projected.ProjectedAppCatalog.query(ctx).map { PickApp(it.packageName, it.label, it.icon) })
                .distinctBy { it.pkg }
                .sortedBy { it.label.lowercase() }
                // Mate's own navigation first (bauplan: "in der Tablet-App als Navi wählbar") - it was left out with
                // Mate's own package, so a chosen Mate Navi showed no choice at all
                .let { listOf(PickApp(ctx.packageName, ctx.getString(R.string.mate_navi_label),
                    runCatching<android.graphics.Bitmap?> { ctx.packageManager.getApplicationIcon(ctx.packageName).let { d ->
                        android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888).also { b ->
                            val c = android.graphics.Canvas(b); d.setBounds(0, 0, 96, 96); d.draw(c) } } }.getOrNull())) + it }
/** The music apps, Mate Musik first (the music page and the saved views). */
private fun musicPicks(ctx: android.content.Context): List<PickApp> {
            val pm = ctx.packageManager
            val pkgs = LinkedHashSet<String>()
            listOf("android.media.browse.MediaBrowserService", "androidx.media3.session.MediaLibraryService").forEach { action ->
                runCatching { pm.queryIntentServices(Intent(action), 0) }.getOrDefault(emptyList()).forEach { pkgs += it.serviceInfo.packageName }
            }
            return pkgs.filter { it !in NO_MUSIC }.map { pkg ->
                if (pkg == ctx.packageName) PickApp(pkg, ctx.getString(R.string.music_name),
                    runCatching { androidx.core.content.ContextCompat.getDrawable(ctx, R.drawable.music_ic_app)!!.toBitmap(96, 96) }.getOrNull())
                else PickApp(pkg, runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg),
                    runCatching { pm.getApplicationIcon(pkg).toBitmap(96, 96) }.getOrNull())
            }.sortedWith(compareByDescending<PickApp> { it.pkg == ctx.packageName }.thenBy { it.label.lowercase() })
}
/** Which navigation app fills the navigation area. The same choice as the long press on "Navi" in the car. */
@Composable
internal fun NaviChoiceCard() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences(CHOICE_PREFS, android.content.Context.MODE_PRIVATE) }
    var chosen by remember { mutableStateOf(prefs.getString("navi", null)) }
    val apps by produceState(emptyList<PickApp>()) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { naviPicks(ctx) } }
    Section(stringResource(R.string.mate_navi_title)) {
        Text(stringResource(R.string.mate_navi_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        if (apps.isEmpty()) Text(stringResource(R.string.mate_choice_none), style = MaterialTheme.typography.bodyMedium)
        // without a choice the car screen takes Google Maps, else ABRP, else the first that works
        val effective = chosen ?: apps.firstOrNull { it.pkg == "com.google.android.apps.maps" }?.pkg
            ?: apps.firstOrNull { it.pkg == "com.iternio.abrpapp" }?.pkg ?: apps.firstOrNull()?.pkg
        apps.forEach { app ->
            PickRow(app, app.pkg == effective, null, {}) { chosen = app.pkg; prefs.edit().putString("navi", app.pkg).apply() }
        }
    }
}
/**
 * Charging stops in Google Maps (O107): the battery's size is chosen here, and what Maps is told is shown -
 * the state of charge and the consumption come from the dashboard.
 */
@Composable
internal fun EvRouteChoice(settings: Settings) {
    val ctx = LocalContext.current
    var variant by remember { mutableStateOf(settings.evVariant) }
    var car by remember { mutableStateOf(CarDataService.car(ctx)) }
    LaunchedEffect(variant) { while (true) { car = CarDataService.car(ctx); kotlinx.coroutines.delay(5000) } }
    var source by remember { mutableStateOf(settings.evModelSource) }
    // "Kein Elektroauto" is the Fahrzeugart on the page Dashboard (N-039): shown only for an electric car
    Choices(stringResource(R.string.setup_choice_ev_source), listOf("google" to stringResource(R.string.setup_ev_source_google),
        "mate" to stringResource(R.string.setup_ev_source_mate)), source) {
        source = it; settings.evModelSource = it
    }
    val on = android.provider.Settings.Global.getInt(ctx.contentResolver, "panel_auto_ev", 0) == 1
    if (!on) Text(stringResource(R.string.setup_ev_switch_off), style = MaterialTheme.typography.bodyMedium)
    when (source) {
        "google" -> Text(stringResource(R.string.setup_ev_google_hint), style = MaterialTheme.typography.bodyMedium)
        "mate" -> {
            Choices(stringResource(R.string.setup_choice_ev_battery), Settings.EV_VARIANTS, variant) {
                variant = it; settings.evVariant = it; car = CarDataService.car(ctx)
            }
            // System I-003: with or without IDmate's consumption curve (Maps planned stops in the test without it)
            var curve by remember { mutableStateOf(settings.evUseIdmateCurve) }
            Toggle(stringResource(R.string.setup_ev_curve_title), stringResource(R.string.setup_ev_curve_sub), curve) {
                curve = it; settings.evUseIdmateCurve = it; car = CarDataService.car(ctx)
            }
            val c = car
            Text(when {
                c == null -> stringResource(R.string.setup_ev_no_soc)
                c.curve != null -> stringResource(R.string.setup_ev_state_idmate, "%.1f".format(c.capacityWh / 1000.0), c.socPercent.toInt(),
                    "%.1f".format(EnergyModel.powerW(100.0, c) / 1000), "%.1f".format(EnergyModel.powerW(130.0, c) / 1300),
                    c.outsideCelsius.toInt())
                c.consumptionKwh100 == null -> stringResource(R.string.setup_ev_state_no_trips, c.capacityWh / 1000, c.socPercent.toInt())
                else -> stringResource(R.string.setup_ev_state, c.capacityWh / 1000, c.socPercent.toInt(), "%.1f".format(c.consumptionKwh100))
            }, style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.setup_ev_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            // System I-003: what Google Maps last did with Mate's car - whether it asks at all and what it got
            val steps = remember(car) { CarDataService.steps(ctx) }
            val fmt = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT) }
            val names = mapOf("bind" to R.string.setup_ev_step_bind, "car" to R.string.setup_ev_step_car, "refused" to R.string.setup_ev_step_refused,
                "sensor" to R.string.setup_ev_step_sensor, "sent" to R.string.setup_ev_step_sent)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.setup_ev_steps), style = MaterialTheme.typography.bodyMedium)
            steps.forEach { (step, at, what) ->
                if (step == "refused" && at == 0L) return@forEach
                Text("• " + stringResource(names.getValue(step)) + ": " + (if (at == 0L) stringResource(R.string.setup_ev_step_never) else fmt.format(java.util.Date(at))) +
                    if (what.isNotEmpty()) " ($what)" else "", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
/**
 * What is there for testing (N-039): "Fehler markieren" in the areas (before alone on the page Bedienleiste) and
 * "Mate Debug" in the car's apps, both on from the start.
 */
@Composable
internal fun TestingCard(settings: Settings) {
    var mark by remember { mutableStateOf(settings.faultMarkButton) }
    var debug by remember { mutableStateOf(settings.debugApp) }
    Section(stringResource(R.string.testing_section)) {
        Toggle(stringResource(R.string.setup_toggle_fault_mark_title), stringResource(R.string.setup_toggle_fault_mark_subtitle), mark) {
            mark = it; settings.faultMarkButton = it
        }
        Toggle(stringResource(R.string.testing_debug_app_title), stringResource(R.string.testing_debug_app_subtitle), debug) {
            debug = it; settings.debugApp = it
        }
    }
}
/** The one size of the car screen (O134), for the car connected last - each car keeps its own. Shown on the page Aussehen. */
@Composable
private fun SizeChoice(settings: Settings) {
    val scaleCar = remember { settings.knownCars.maxByOrNull { it.value }?.key.orEmpty() }
    var size by remember { mutableStateOf(settings.size(scaleCar)) }
    Choices(stringResource(R.string.setup_choice_size), Settings.APP_SCALES.map { "$it" to "$it %" }, "$size") {
        size = it.toInt(); settings.setSize(scaleCar, size)
    }
    Text(if (scaleCar.isBlank()) stringResource(R.string.setup_choice_app_scale_hint_any)
        else stringResource(R.string.setup_choice_app_scale_hint, scaleCar),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
/** Foreign apps against Mate, for the same car: the fine tuning beside the one size. */
@Composable
private fun AppTrimChoice(settings: Settings) {
    val scaleCar = remember { settings.knownCars.maxByOrNull { it.value }?.key.orEmpty() }
    var trim by remember { mutableStateOf(settings.appTrim(scaleCar)) }
    val names = listOf(R.string.setup_choice_trim_smaller2, R.string.setup_choice_trim_smaller1, R.string.setup_choice_trim_same,
        R.string.setup_choice_trim_larger1, R.string.setup_choice_trim_larger2)
    Choices(stringResource(R.string.setup_choice_app_trim), (-2..2).map { "$it" to stringResource(names[it + 2]) }, "$trim") {
        trim = it.toInt(); settings.setAppTrim(scaleCar, trim)
    }
    Text(stringResource(R.string.setup_choice_app_trim_hint),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
/**
 * Saved views (O6): what the car screen starts with - the area in front and the navigation and music app - under a
 * name. Chosen here, read by the car screen when a car connects.
 */
@Composable
internal fun ViewsCard() {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val views = remember { MateViews(ctx) }
    val choicePrefs = remember { ctx.getSharedPreferences(CHOICE_PREFS, android.content.Context.MODE_PRIVATE) }
    var list by remember { mutableStateOf(views.all) }
    var active by remember { mutableStateOf(views.active?.name) }
    var editing by remember { mutableStateOf<MateViews.View?>(null) }
    fun label(pkg: String?, navi: Boolean = false): String = pkg?.let { p ->
        if (p == ctx.packageName) return@let resources.getString(if (navi) R.string.mate_navi_label else R.string.music_name)
        runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(p, 0)).toString() }.getOrDefault(p)
    } ?: resources.getString(R.string.views_app_auto)
    val startNames = mapOf(
        MateViews.START_DASHBOARD to stringResource(R.string.idmate_tab_dashboard),
        MateViews.START_NAVI to stringResource(R.string.idmate_tab_navigation),
        MateViews.START_MUSIC to stringResource(R.string.idmate_tab_music),
        MateViews.START_MESSAGES to stringResource(R.string.idmate_tab_messages),
        MateViews.START_SPLIT to stringResource(R.string.views_start_split),
    )
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Section(stringResource(R.string.views_section_active)) {
            Text(stringResource(R.string.views_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            ViewRow(stringResource(R.string.views_plain), stringResource(R.string.views_plain_sub), active == null, null) {
                active = null; views.activate(null)
            }
            list.forEach { v ->
                val shareName = listOf(0.25f to "¼", 1f / 3 to "⅓", 0.5f to "½", 2f / 3 to "⅔", 0.75f to "¾").minByOrNull { kotlin.math.abs(it.first - v.share) }!!.second
                val sub = stringResource(R.string.views_summary, startNames[v.start] ?: v.start, label(v.navi, navi = true), label(v.music)) +
                    if (v.start == MateViews.START_SPLIT)
                        " · " + stringResource(if (v.naviRight) R.string.views_side_right else R.string.views_side_left) + " " + shareName else ""
                ViewRow(v.name, sub, active == v.name, onEdit = { editing = v }, onDelete = { views.delete(v.name); list = views.all; active = views.active?.name }) {
                    active = v.name; views.activate(v.name)
                }
            }
        }
        Section(stringResource(R.string.views_section_new)) {
            var name by remember { mutableStateOf("") }
            var start by remember { mutableStateOf(MateViews.START_NAVI) }
            // 18.11.2026: the view's own apps, and for a split the navigation's side and share
            var naviPick by remember { mutableStateOf("") }
            var musicPick by remember { mutableStateOf("") }
            var right by remember { mutableStateOf(true) }
            var share by remember { mutableStateOf(0.5f) }
            val naviApps by produceState(emptyList<PickApp>()) { value = withContext(Dispatchers.IO) { naviPicks(ctx) } }
            val musicApps by produceState(emptyList<PickApp>()) { value = withContext(Dispatchers.IO) { musicPicks(ctx) } }
            editing?.let { v -> LaunchedEffect(v) { name = v.name; start = v.start; naviPick = v.navi ?: ""; musicPick = v.music ?: ""
                right = v.naviRight; share = v.share; editing = null } }
            OutlinedTextField(value = name, onValueChange = { name = it.take(30) }, label = { Text(stringResource(R.string.views_name)) },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            Choices(stringResource(R.string.views_start), MateViews.STARTS.map { it to (startNames[it] ?: it) }, start) { start = it }
            if (start == MateViews.START_SPLIT) {
                Spacer(Modifier.height(12.dp))
                Choices(stringResource(R.string.views_split_side), listOf("l" to stringResource(R.string.views_side_left), "r" to stringResource(R.string.views_side_right)),
                    if (right) "r" else "l") { right = it == "r" }
                Spacer(Modifier.height(12.dp))
                val shares = listOf(0.25f to "¼", 1f / 3 to "⅓", 0.5f to "½", 2f / 3 to "⅔", 0.75f to "¾")
                Choices(stringResource(R.string.views_split_share), shares.map { it.second to it.second },
                    shares.minByOrNull { kotlin.math.abs(it.first - share) }!!.second) { c -> share = shares.first { it.second == c }.first }
            }
            val current = PickApp("", stringResource(R.string.views_app_current), null)
            if (start != MateViews.START_MUSIC && start != MateViews.START_MESSAGES) {
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.views_navi_app), style = MaterialTheme.typography.bodyLarge)
                (listOf(current) + naviApps).forEach { app -> PickRow(app, app.pkg == naviPick, null, {}) { naviPick = app.pkg } }
            }
            if (start != MateViews.START_NAVI && start != MateViews.START_MESSAGES) {
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.views_music_app), style = MaterialTheme.typography.bodyLarge)
                (listOf(current) + musicApps).forEach { app -> PickRow(app, app.pkg == musicPick, null, {}) { musicPick = app.pkg } }
            }
            Spacer(Modifier.height(8.dp))
            val navi = naviPick.ifBlank { null } ?: choicePrefs.getString("navi", null)
            val music = musicPick.ifBlank { null } ?: choicePrefs.getString("music", null)
            androidx.compose.material3.Button(enabled = name.isNotBlank(), onClick = {
                views.save(MateViews.View(name.trim(), start, navi, music, right, share))
                list = views.all; active = views.active?.name; name = ""; naviPick = ""; musicPick = ""
            }) { Text(stringResource(R.string.views_save)) }
        }
    }
}
@Composable
private fun ViewRow(title: String, subtitle: String, selected: Boolean, onDelete: (() -> Unit)?, onEdit: (() -> Unit)? = null, onSelect: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onSelect).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.RadioButton(selected = selected, onClick = onSelect)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // into the form below, to change it and save it under the same name
        if (onEdit != null) IconButton(onClick = onEdit) {
            Icon(Icons.Rounded.Tune, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onDelete != null) IconButton(onClick = onDelete) {
            Icon(Icons.Rounded.Close, stringResource(R.string.views_delete), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
/** The default music app and the apps shown beside it. The same choice as the long press on "Musik" in the car. */
@Composable
internal fun MusicChoiceCard() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences(CHOICE_PREFS, android.content.Context.MODE_PRIVATE) }
    var chosen by remember { mutableStateOf(prefs.getString("music", null)) }
    var extras by remember { mutableStateOf(prefs.getStringSet("music_extra", emptySet())?.toSet() ?: emptySet()) }
    val apps by produceState(emptyList<PickApp>()) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { musicPicks(ctx) } }
    Section(stringResource(R.string.mate_music_title)) {
        Text(stringResource(R.string.mate_music_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.mate_music_col_default), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.mate_music_col_pinned), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val effective = chosen ?: ctx.packageName
        apps.forEach { app ->
            PickRow(app, app.pkg == effective, app.pkg in extras, { on ->
                extras = if (on) extras + app.pkg else extras - app.pkg
                prefs.edit().putStringSet("music_extra", HashSet(extras)).apply()
            }) { chosen = app.pkg; prefs.edit().putString("music", app.pkg).apply() }
        }
    }
}
/** The built-in dashboard: where its server and the stick are connected, and the next calendar event on it. */
@Composable
internal fun DashboardCard(settings: Settings, refresh: Int = 0) {
    val ctx = LocalContext.current
    // read again whenever the app comes back (after the setup page) - it was always "not connected" (17.11.2026)
    val server = remember(refresh) { DashStatus.server(ctx) }
    val stick = remember(refresh) { DashStatus.stick(ctx) }
    Section(stringResource(R.string.dashboard_card_title)) {
        Check(stringResource(R.string.dashboard_card_open),
            if (server == null) stringResource(R.string.dashboard_card_hint)
            else stringResource(if (stick) R.string.dashboard_card_connected_stick else R.string.dashboard_card_connected, server),
            server != null, changeLabel = stringResource(R.string.music_change)) {
            ctx.startActivity(Intent(ctx, SetupActivity::class.java))
        }
        // from the old page Autobildschirm (N-039): the dashboard's settings in one place
        var calendar by remember { mutableStateOf(settings.showCalendar) }
        Toggle(stringResource(R.string.setup_toggle_calendar_title), stringResource(R.string.setup_toggle_calendar_subtitle), calendar) {
            calendar = it; settings.showCalendar = it
        }
    }
}
/** Which kinds of audio the dashboard names beside the controls while they play. */
@Composable
private fun DashTitleCard(settings: Settings) {
    var music by remember { mutableStateOf(settings.dashTitleMusic) }
    var books by remember { mutableStateOf(settings.dashTitleBooks) }
    var podcasts by remember { mutableStateOf(settings.dashTitlePodcasts) }
    Section(stringResource(R.string.dash_title_section)) {
        Text(stringResource(R.string.dash_title_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Toggle(stringResource(R.string.dash_title_music), stringResource(R.string.dash_title_music_sub), music) { music = it; settings.dashTitleMusic = it }
        Toggle(stringResource(R.string.dash_title_books), stringResource(R.string.dash_title_books_sub), books) { books = it; settings.dashTitleBooks = it }
        Toggle(stringResource(R.string.dash_title_podcasts), stringResource(R.string.dash_title_podcasts_sub), podcasts) { podcasts = it; settings.dashTitlePodcasts = it }
    }
}
/**
 * Aussehen (N-039): the old pages Autobildschirm and Bedienleiste together - colours, size, foreign apps, animations,
 * the title beside the bar. The phone screen and the passenger mode are on the page Apps (beside the cinema, System
 * L-147 V7), the dashboard's settings on Dashboard. The contrast colour and the tablet following day and night are here
 * as well as in the car's settings (V7: before, only in the car).
 */
@Composable
internal fun CarScreenSettings(settings: Settings) {
    var theme by remember { mutableStateOf(settings.carTheme) }
    var accent by remember { mutableStateOf(settings.mateAccent) }
    var tabletNight by remember { mutableStateOf(settings.tabletFollowsNight) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Section(stringResource(R.string.setup_section_look)) {
            Choices(stringResource(R.string.setup_choice_colors), listOf(Settings.THEME_AUTO to stringResource(R.string.setup_choice_colors_auto), Settings.THEME_SUN to stringResource(R.string.setup_choice_colors_sun), Settings.THEME_DARK to stringResource(R.string.setup_choice_dark), Settings.THEME_LIGHT to stringResource(R.string.setup_choice_light)), theme) {
                theme = it; settings.carTheme = it
            }
            Toggle(stringResource(R.string.car_settings_tablet_night_title), stringResource(R.string.car_settings_tablet_night_subtitle), tabletNight) {
                tabletNight = it; settings.tabletFollowsNight = it }
            Spacer(Modifier.height(12.dp))
            net.prototux.aare.ui.car.AccentChoice(accent, onLive = { app.idmate.mate.theme.Mate.pick(it) }, tablet = true) {
                accent = it; settings.mateAccent = it; app.idmate.mate.theme.Mate.pick(it) }
            Spacer(Modifier.height(12.dp))
            SizeChoice(settings)
            Spacer(Modifier.height(12.dp))
            AppTrimChoice(settings)
            // the car screen's animations (18.11.2026), from "Ansichten" to the look of the screen, where they are looked for
            var anim by remember { mutableStateOf(settings.carAnimations) }
            Toggle(stringResource(R.string.views_animations), stringResource(R.string.views_animations_sub), anim) { anim = it; settings.carAnimations = it }
        }
        DashTitleCard(settings)
    }
}
/**
 * A read-only view of everything the head unit tells AARE about the car: its identity and the live
 * value of every sensor it reports (an "OBD-ish" viewer, but for the AAP sensor stream). All values
 * come from [CarData.state] and [ProjectionService.state], which update themselves.
 */
@Composable
internal fun CarDataCard() {
    val car by CarData.state.collectAsState()
    val proj by ProjectionService.state.collectAsState()
    val ctx = LocalContext.current
    Section(stringResource(R.string.setup_page_car_data_title)) {
        // shown in the car: Einstellungen > Apps (N-039)
        // the detailed log only under Erweitert, Verbindungsprotokoll (N-039: it was here twice); it is there before a
        // car is connected too
        if (!car.connected) {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.car_data_not_connected), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (!car.connected) return
    Spacer(Modifier.height(16.dp))
    val on = stringResource(R.string.car_data_on); val off = stringResource(R.string.car_data_off)
    val yes = stringResource(R.string.car_data_yes); val no = stringResource(R.string.car_data_no)
    fun onOff(b: Boolean?) = b?.let { if (it) on else off }
    fun yesNo(b: Boolean?) = b?.let { if (it) yes else no }

    Section(stringResource(R.string.car_data_section_car)) {
        val id = car.identity
        DataRow(stringResource(R.string.car_data_identity),
            id?.let { listOfNotNull(it.make.ifBlank { null }, it.model.ifBlank { null }, it.year?.toString()).joinToString(" ").ifBlank { null } })
        DataRow(stringResource(R.string.car_data_head_unit), proj.headUnit.ifBlank { null })
        DataRow(stringResource(R.string.car_data_connection), proj.transport.ifBlank { null })
        DataRow(stringResource(R.string.car_data_video), proj.video.ifBlank { null })
        if (car.advertised.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.car_data_advertised), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(car.advertised.map { it.name.removePrefix("SENSOR_") }.sorted().joinToString(", "),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Spacer(Modifier.height(16.dp))
    Section(stringResource(R.string.car_data_section_live)) {
        DataRow(stringResource(R.string.car_data_driving), car.drivingStatus?.let { if (it.value == 0) stringResource(R.string.car_data_parked) else stringResource(R.string.car_data_moving) })
        DataRow(stringResource(R.string.car_data_night), car.nightMode?.let { if (it.value) stringResource(R.string.car_data_night_on) else stringResource(R.string.car_data_night_off) })
        DataRow(stringResource(R.string.car_data_speed), car.speed?.let { "%.0f km/h".format(it.value.metersPerSecond * 3.6f) })
        DataRow(stringResource(R.string.car_data_cruise), car.speed?.value?.cruiseSetSpeed?.let { "$it" })
        DataRow(stringResource(R.string.car_data_rpm), car.rpm?.let { "%.0f".format(it.value) })
        DataRow(stringResource(R.string.car_data_gear), car.gearName)
        DataRow(stringResource(R.string.car_data_parking_brake), onOff(car.parkingBrake?.value))
        DataRow(stringResource(R.string.car_data_odometer), car.odometer?.let { o ->
            "%.0f km".format(o.value.km) + (o.value.tripKm?.let { " · " + stringResource(R.string.car_data_trip, it) } ?: "") })
        DataRow(stringResource(R.string.car_data_fuel), car.fuel?.let { f ->
            listOfNotNull(f.value.levelPercent?.let { "$it%" }, f.value.rangeKm?.let { "$it km" }, if (f.value.low == true) stringResource(R.string.car_data_low) else null)
                .joinToString(" · ").ifBlank { null } })
        DataRow(stringResource(R.string.car_data_compass), car.compass?.let { "%.0f°".format(it.value.bearingDeg) })
        DataRow(stringResource(R.string.car_data_satellites), car.satellites?.let { s -> "${s.value.inUse}" + (s.value.inView?.let { " / $it" } ?: "") })
        DataRow(stringResource(R.string.car_data_environment), car.environment?.let { e ->
            listOfNotNull(e.value.temperatureC?.let { "%.1f °C".format(it) }, e.value.pressureKpa?.let { "%.0f kPa".format(it) }, e.value.rain?.let { if (it > 0) stringResource(R.string.car_data_rain) else null })
                .joinToString(" · ").ifBlank { null } })
        DataRow(stringResource(R.string.car_data_climate), car.hvac?.let { h ->
            listOfNotNull(h.value.targetC?.let { "→ %.0f °C".format(it) }, h.value.currentC?.let { "%.0f °C".format(it) }).joinToString(" · ").ifBlank { null } })
        DataRow(stringResource(R.string.car_data_steering), car.deadReckoning?.value?.steeringAngleDeg?.let { "%.0f°".format(it) })
        DataRow(stringResource(R.string.car_data_tyres), car.tirePressuresKpa?.let { t -> t.value.joinToString(" · ") { "%.0f".format(it) } + " kPa" })
        DataRow(stringResource(R.string.car_data_doors), car.doors?.let { d ->
            val open = buildList {
                if (d.value.hoodOpen == true) add(stringResource(R.string.car_data_hood))
                if (d.value.trunkOpen == true) add(stringResource(R.string.car_data_trunk))
                repeat(d.value.doorsOpen.count { it }) { add(stringResource(R.string.car_data_door)) }
            }
            if (open.isEmpty()) stringResource(R.string.car_data_closed) else open.joinToString(", ") })
        DataRow(stringResource(R.string.car_data_lights), car.lights?.let { l ->
            listOfNotNull(
                l.value.headLights?.let { h -> stringResource(when (h) {
                    CarData.HeadLights.OFF -> R.string.car_data_off
                    CarData.HeadLights.ON -> R.string.car_data_on
                    CarData.HeadLights.HIGH -> R.string.car_data_lights_high
                }) },
                when (l.value.turn) {
                    CarData.Turn.LEFT -> stringResource(R.string.car_data_turn_left)
                    CarData.Turn.RIGHT -> stringResource(R.string.car_data_turn_right)
                    else -> null
                },
                if (l.value.hazard == true) stringResource(R.string.car_data_hazard) else null).joinToString(" · ").ifBlank { null } })
        DataRow(stringResource(R.string.car_data_passenger), yesNo(car.passengerPresent?.value))
        DataRow(stringResource(R.string.car_data_toll), yesNo(car.tollCardPresent?.value))
        DataRow(stringResource(R.string.car_data_accelerometer), car.accelerometer?.let { a -> xyz(a.value) }?.let { "$it m/s²" })
        DataRow(stringResource(R.string.car_data_gyroscope), car.gyroscope?.let { g -> xyz(g.value) }?.let { "$it rad/s" })
        DataRow(stringResource(R.string.car_data_dtc), car.diagnostics?.value?.takeIf { it.isNotEmpty() }?.joinToString(" ") { "%02x".format(it) })
    }
}
private fun xyz(v: CarData.Vector3): String? =
    listOf(v.x, v.y, v.z).let { if (it.all { c -> c == null }) null else it.joinToString(", ") { c -> c?.let { "%.2f".format(it) } ?: "–" } }
@Composable
internal fun VehicleOverridesCard() {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val file = remember { net.prototux.aare.car.VehicleOverrides.file(ctx) }
    var count by remember { mutableIntStateOf(net.prototux.aare.car.VehicleOverrides.ruleCount(ctx)) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } }
        }.onFailure { Toast.makeText(ctx, resources.getString(R.string.file_import_failed, it.message ?: it.javaClass.simpleName), Toast.LENGTH_SHORT).show() }
        count = net.prototux.aare.car.VehicleOverrides.ruleCount(ctx)
    }
    Section(stringResource(R.string.vehicles_section_title)) {
        Text(stringResource(R.string.vehicles_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.vehicles_rule_count, count), style = MaterialTheme.typography.bodyMedium)
        Text(file.absolutePath, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
        Row {
            TextButton(onClick = { import.launch(arrayOf("application/json", "text/plain", "*/*")) }) { Text(stringResource(R.string.vehicles_import)) }
            TextButton(onClick = {
                runCatching { file.parentFile?.mkdirs(); file.writeText(net.prototux.aare.car.VehicleOverrides.template()) }
                    .onFailure { Toast.makeText(ctx, resources.getString(R.string.file_save_failed, it.message ?: it.javaClass.simpleName), Toast.LENGTH_SHORT).show() }
                count = net.prototux.aare.car.VehicleOverrides.ruleCount(ctx)
                Toast.makeText(ctx, file.absolutePath, Toast.LENGTH_LONG).show()
            }) { Text(stringResource(R.string.vehicles_template)) }
        }
    }
}
/** O211 (17.11.2026): an Android Auto category as a word - the list showed "Category_projection" and "Settings". */
@Composable
internal fun carCategory(raw: String): String {
    val c = raw.substringAfterLast('.').lowercase().removePrefix("category_")
    return when (c) {
        "projection" -> stringResource(R.string.car_category_projection)
        "settings" -> stringResource(R.string.car_category_settings)
        "poi" -> stringResource(R.string.car_category_poi)
        "charging" -> stringResource(R.string.car_category_charging)
        "parking" -> stringResource(R.string.car_category_parking)
        "iot" -> stringResource(R.string.car_category_iot)
        "weather" -> stringResource(R.string.car_category_weather)
        "calling" -> stringResource(R.string.car_category_calling)
        "messaging" -> stringResource(R.string.car_category_messaging)
        "video" -> stringResource(R.string.car_category_video)
        "feature_cluster" -> stringResource(R.string.car_category_feature_cluster)
        "navigation" -> stringResource(R.string.setup_app_kind_navigation)
        "media", "audio" -> stringResource(R.string.car_category_media)
        else -> c.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }
}
