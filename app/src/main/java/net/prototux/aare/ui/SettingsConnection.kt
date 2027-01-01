// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-FileCopyrightText: prototux and the AARE contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.ui

import androidx.compose.ui.platform.LocalResources
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.idmate.mate.carlink.CarInternet
import app.idmate.mate.core.appDetails
import app.idmate.mate.core.startSafely
import app.idmate.mate.debug.PowerState
import app.idmate.mate.link.ScanActivity
import app.idmate.mate.navi.route.NaviServer
import java.text.DateFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.prototux.aare.R
import net.prototux.aare.Settings
import net.prototux.aare.audio.CaptureMethods
import net.prototux.aare.car.PhoneLocationFeed
import net.prototux.aare.cert.CertificateDownload
import net.prototux.aare.cert.CertificateStore
import net.prototux.aare.forgetCar
import net.prototux.aare.knownCars
import net.prototux.aare.service.ProjectionService

// Tablet app: the connection to the car, the head unit server, certificates, the map server, battery optimisation.

/** The map server: Tailscale address and token, and a check that tries a tile through the gate. */
@Composable
internal fun MapServerPage(settings: Settings) {
    val ctx = LocalContext.current
    val resources = LocalResources.current
    var address by remember { mutableStateOf(settings.mapServer) }
    var token by remember { mutableStateOf(settings.mapToken) }
    var result by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(stringResource(R.string.mapserver_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        androidx.compose.material3.OutlinedTextField(address, { address = it; settings.mapServer = it; result = null }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.mapserver_address)) }, placeholder = { Text("http://nas.tailnet.ts.net:8090") }, singleLine = true)
        val rejected by NaviServer.rejected
        androidx.compose.material3.OutlinedTextField(token, { token = it; settings.mapToken = it; result = null
                NaviServer.rejected.value = false }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.mapserver_token)) }, singleLine = true, isError = rejected,
            supportingText = if (rejected) {{ Text(stringResource(R.string.mapserver_rejected)) }} else null,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
        // pairing (handover v0.2): a one-time code from the gate's QR code or typed, traded for this device's own token
        var device by remember { mutableStateOf(settings.mapDevice) }
        var code by remember { mutableStateOf("") }
        fun pairWith(base: String, c: String) {
            result = resources.getString(R.string.mapserver_pairing)
            scope.launch {
                when (val r = NaviServer.pair(ctx, base, c)) {
                    is NaviServer.PairResult.Paired -> {
                        address = settings.mapServer; token = settings.mapToken; device = r.device; code = ""
                        result = resources.getString(R.string.mapserver_paired, r.device)
                    }
                    is NaviServer.PairResult.Failed -> result = resources.getString(r.message)
                }
            }
        }
        if (device.isNotBlank()) Text(stringResource(R.string.mapserver_device, device), style = MaterialTheme.typography.titleSmall)
        // the QR code: pairing ({"v":1,"u","c"}), or address and token as before (O173)
        val scan = androidx.activity.compose.rememberLauncherForActivityResult(com.journeyapps.barcodescanner.ScanContract()) { r ->
            val text = r.contents ?: return@rememberLauncherForActivityResult
            NaviServer.pairingFromQr(text)?.let { (base, c) ->
                address = base; settings.mapServer = base; pairWith(base, c); return@rememberLauncherForActivityResult }
            val got = NaviServer.fromQr(text)
            if (got == null) { result = resources.getString(R.string.mapserver_qr_unknown); return@rememberLauncherForActivityResult }
            got.first?.let { address = it; settings.mapServer = it }
            got.second?.let { token = it; settings.mapToken = it; NaviServer.rejected.value = false }
            result = resources.getString(R.string.mapserver_qr_taken)
        }
        androidx.compose.material3.Button(onClick = {
            scan.launch(com.journeyapps.barcodescanner.ScanOptions().setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.QR_CODE)
                .setPrompt(resources.getString(R.string.mapserver_qr_prompt)).setBeepEnabled(false).setOrientationLocked(false)
                .setCaptureActivity(ScanActivity::class.java))
        }) { Text(stringResource(R.string.mapserver_qr)) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.material3.OutlinedTextField(code, { code = it.uppercase() }, Modifier.weight(1f),
                label = { Text(stringResource(R.string.mapserver_code)) }, placeholder = { Text("XXXX-XXXX-XXXX") }, singleLine = true)
            Spacer(Modifier.width(12.dp))
            val c = NaviServer.normaliseCode(code)
            androidx.compose.material3.FilledTonalButton(enabled = c != null && address.isNotBlank(), onClick = { pairWith(address.trim().trimEnd('/'), c!!) }) {
                Text(stringResource(R.string.mapserver_pair)) }
        }
        androidx.compose.material3.FilledTonalButton(enabled = address.isNotBlank(), onClick = {
            result = resources.getString(R.string.mapserver_checking)
            scope.launch {
                result = withContext(Dispatchers.IO) {
                    val url = NaviServer.tiles(ctx).replace("{z}", "0").replace("{x}", "0").replace("{y}", "0")
                    runCatching {
                        NaviServer.client(ctx).newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r ->
                            if (r.isSuccessful) resources.getString(R.string.mapserver_ok, (r.body?.contentLength() ?: -1L).coerceAtLeast(0))
                            else if (r.code == 401) resources.getString(R.string.mapserver_rejected) else resources.getString(R.string.mapserver_http, r.code)
                        }
                    }.getOrElse { resources.getString(R.string.mapserver_failed, it.message ?: it.javaClass.simpleName) }
                }
            }
        }) { Text(stringResource(R.string.mapserver_check)) }
        result?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        // Navi L-083: what the collecting point on that server may learn from the drives
        var pace by remember { mutableStateOf(settings.sharePace) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.mapserver_pace), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.mapserver_pace_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            androidx.compose.material3.Switch(pace, { pace = it; settings.sharePace = it })
        }
    }
}
/** AARE's page in the system settings, where every permission and access can be granted by hand. */
/**
 * Says whether Google's Android Auto can take the car from Mate (test drive B11: both answered the
 * car, a red error screen, Android Auto to be pushed away twice). With a system that lets one choose
 * the app for the car (the Panel ROM: settings, "Android Auto") the row reads the choice; elsewhere it
 * can only say what to do, since Android tells no app who gets a USB accessory. Nothing without Android Auto.
 */
@Composable
private fun AutoRivalCheck() {
    val ctx = LocalContext.current
    val auto = "com.google.android.projection.gearhead"
    val installed = remember { runCatching { ctx.packageManager.getApplicationInfo(auto, 0).enabled }.getOrDefault(false) }
    if (!installed) return
    // Such a system also gives a head unit app the sound routing right; nothing else tells it apart.
    val chooser = CaptureMethods.audioPolicyAvailable(ctx)
    val chosen = remember { runCatching { android.provider.Settings.Global.getString(ctx.contentResolver, "panel_auto_default") }.getOrNull().orEmpty() }
    when {
        chooser && (chosen.isEmpty() || chosen == ctx.packageName) ->
            Check(stringResource(R.string.setup_check_rival_ok_title), stringResource(R.string.setup_check_rival_ok_subtitle), true) {}
        chooser ->
            Check(stringResource(R.string.setup_check_rival_title), stringResource(R.string.setup_check_rival_chosen_subtitle), false) {
                ctx.startSafely(Intent(AndroidSettings.ACTION_SETTINGS), appDetails(ctx))
            }
        else ->
            Check(stringResource(R.string.setup_check_rival_title), stringResource(R.string.setup_check_rival_subtitle), false) {
                ctx.startSafely(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", auto, null)), appDetails(ctx))
            }
    }
}

// ---------------------------------------------------------------- settings
@Composable
internal fun ConnectionSettings(settings: Settings, refresh: Int) {
    var wireless by remember { mutableStateOf(settings.wireless) }
    var fps60 by remember { mutableStateOf(settings.prefer60fps) }
    var maxH by remember { mutableIntStateOf(settings.maxVideoHeight) }
    var forceH264 by remember { mutableStateOf(settings.forceH264) }
    var resume by remember { mutableStateOf(settings.resumeMedia) }
    var cars by remember { mutableStateOf(settings.knownCars) }
    var carGps by remember { mutableStateOf(settings.carGpsForPhone) }
    var btAddr by remember { mutableStateOf(settings.phoneBluetoothAddress) }
    val ctx = LocalContext.current
    val pinned = remember { net.prototux.aare.PinnedHeadUnits(ctx) }
    var pins by remember { mutableStateOf(pinned.all) }
    // A head unit trusted from the notification while this screen is open shows up right away.
    DisposableEffect(pinned) { onDispose(pinned.listen { pins = pinned.all }) }
    // Read here, not in the Section's lambda, so coming back from Developer options re-checks it.
    @Suppress("UNUSED_EXPRESSION") refresh
    val mockAllowed = PhoneLocationFeed.allowed(ctx)
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Section(stringResource(R.string.setup_section_connecting)) {
            AutoRivalCheck()
            Toggle(stringResource(R.string.setup_toggle_wireless_title), stringResource(R.string.setup_toggle_wireless_subtitle), wireless) { wireless = it; settings.wireless = it; if (it) ProjectionService.probeWireless(ctx) }
            // the car's internet over its Wi-Fi (18.11.2026: "dass er die Fahrzeug-Internet-Verbindung nutzt")
            if (wireless) {
                var carNet by remember { mutableStateOf(settings.carInternet) }
                Toggle(stringResource(R.string.car_internet_title), stringResource(R.string.car_internet_sub), carNet) {
                    carNet = it; settings.carInternet = it
                    if (!it) CarInternet.withdraw(ctx)
                }
            }
            // System I-158: the car's Wi-Fi without internet forgotten (it kept the other apps offline) - the driver's choice
            if (!wireless) {
                var forget by remember { mutableStateOf(settings.forgetCarWifi) }
                Toggle(stringResource(R.string.forget_car_wifi_title), stringResource(R.string.forget_car_wifi_sub), forget) { forget = it; settings.forgetCarWifi = it }
            }
            Toggle(stringResource(R.string.setup_toggle_resume_music_title), stringResource(R.string.setup_toggle_resume_music_subtitle), resume) { resume = it; settings.resumeMedia = it }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(btAddr, { btAddr = it; settings.phoneBluetoothAddress = it.trim() }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.setup_bt_address_label)) },
                supportingText = { Text(stringResource(R.string.setup_bt_address_hint)) },
                singleLine = true)
        }
        // no update check of AARE's own: Mate's updates come through the Panel-Store (O223, 17.11.2026)
        Section(stringResource(R.string.setup_section_location)) {
            Toggle(stringResource(R.string.setup_toggle_car_gps_title), stringResource(R.string.setup_toggle_car_gps_subtitle), carGps) {
                carGps = it; settings.carGpsForPhone = it
            }
            if (carGps) Check(stringResource(R.string.setup_check_mock_location_title), stringResource(R.string.setup_check_mock_location_subtitle), mockAllowed) {
                ctx.startSafely(Intent(AndroidSettings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), appDetails(ctx))
            }
        }
        Section(stringResource(R.string.setup_section_video)) {
            Toggle(stringResource(R.string.setup_toggle_60fps_title), stringResource(R.string.setup_toggle_60fps_subtitle), fps60) { fps60 = it; settings.prefer60fps = it }
            Choices(stringResource(R.string.setup_choice_max_resolution), listOf(480, 720, 1080, 1440).map { "$it" to "${it}p" }, "$maxH") {
                maxH = it.toInt(); settings.maxVideoHeight = maxH
            }
            Text(stringResource(R.string.setup_hint_lower_resolution), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Toggle(stringResource(R.string.setup_toggle_force_h264_title), stringResource(R.string.setup_toggle_force_h264_subtitle), forceH264) { forceH264 = it; settings.forceH264 = it }
        }
        Section(stringResource(R.string.setup_section_your_cars)) {
            if (cars.isEmpty()) Text(stringResource(R.string.setup_cars_empty), style = MaterialTheme.typography.bodyMedium)
            cars.entries.sortedByDescending { it.value }.forEach { (name, time) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.DirectionsCar, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name, style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(R.string.setup_car_last_connected, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(time)),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { settings.forgetCar(name); app.idmate.mate.sound.CarSound.forget(ctx, name); cars = settings.knownCars }) { Text(stringResource(R.string.setup_action_forget)) }
                }
            }
        }
        Section(stringResource(R.string.setup_section_trusted_head_units)) {
            Text(stringResource(R.string.setup_trusted_head_units_hint),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (pins.isEmpty()) Text(stringResource(R.string.setup_trusted_head_units_empty), style = MaterialTheme.typography.bodyMedium)
            pins.entries.sortedBy { it.key }.forEach { (key, shas) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(headUnitLabel(ctx, key), style = MaterialTheme.typography.bodyLarge)
                        // stringResource can't run inside joinToString's lambda: get the template once, format each.
                        val fpTemplate = stringResource(R.string.setup_sha256_fingerprint)
                        Text(shas.joinToString { fpTemplate.format(it.take(16)) }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { pinned.forget(key); pins = pinned.all }) { Text(stringResource(R.string.setup_action_forget)) }
                }
            }
        }
    }
}
/** A trusted head unit's key as the user knows it: the paired car's name, the USB accessory, or the developer server. */
@android.annotation.SuppressLint("MissingPermission") // wrapped: without BLUETOOTH_CONNECT the address is shown
private fun headUnitLabel(ctx: android.content.Context, key: String): String = when {
    key == "tcp" -> ctx.getString(R.string.huserver_label)
    key.startsWith("usb:") -> key.removePrefix("usb:").replace('|', ' ').trim().ifBlank { key }
    else -> runCatching { ctx.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.getRemoteDevice(key)?.name }.getOrNull() ?: key
}
/** Android Auto's developer "head unit server": for the desktop head unit and other test tools. */
@Composable
internal fun HeadUnitServerSettings(settings: Settings) {
    val ctx = LocalContext.current
    var huServer by remember { mutableStateOf(settings.headUnitServer) }
    var lan by remember { mutableStateOf(settings.headUnitServerLan) }
    // The service switches the LAN option off when a session ends: pick that up.
    val connected = ProjectionService.state.collectAsState().value.connected
    LaunchedEffect(connected) { lan = settings.headUnitServerLan }
    var lanOnce by remember { mutableStateOf(settings.headUnitServerLanOnce) }
    var mirror by remember { mutableStateOf(settings.headUnitServerMirror) }
    var localhost by remember { mutableStateOf(settings.headUnitServerLocalhost) }
    Section(stringResource(R.string.huserver_label)) {
        Toggle(stringResource(R.string.huserver_label), stringResource(R.string.huserver_toggle_subtitle), huServer) {
            huServer = it; settings.headUnitServer = it
            // Off only closes the listener: the service stays for a session, a wireless attempt or the
            // audio consent, and goes away by itself when it has nothing left.
            ProjectionService.startIdleIfEnabled(ctx)
        }
        if (huServer) Toggle(stringResource(R.string.huserver_toggle_network_title), stringResource(R.string.huserver_toggle_network_subtitle), lan) {
            lan = it; settings.headUnitServerLan = it
            ProjectionService.startIdleIfEnabled(ctx)
        }
        if (huServer) Toggle(stringResource(R.string.huserver_toggle_lanonce_title), stringResource(R.string.huserver_toggle_lanonce_subtitle), lanOnce) {
            lanOnce = it; settings.headUnitServerLanOnce = it
        }
        if (huServer) Toggle(stringResource(R.string.huserver_toggle_mirror_title), stringResource(R.string.huserver_toggle_mirror_subtitle), mirror) {
            mirror = it; settings.headUnitServerMirror = it
        }
        if (huServer) Toggle(stringResource(R.string.huserver_toggle_localhost_title), stringResource(R.string.huserver_toggle_localhost_subtitle), localhost) {
            localhost = it; settings.headUnitServerLocalhost = it
            ProjectionService.startIdleIfEnabled(ctx)
        }
    }
}
@Composable
internal fun CertificatesCard(certs: CertificateStore, state: ProjectionService.State) {
    val ctx = LocalContext.current
    var entries by remember { mutableStateOf(certs.entries()) }
    // Saveable: the system picker can outlive the activity, and the key picker's result needs the certificate.
    var pickCert by rememberSaveable { mutableStateOf<Uri?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var p12 by rememberSaveable { mutableStateOf<Uri?>(null) }
    var downloading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val keyPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { keyUri ->
        val certUri = pickCert ?: return@rememberLauncherForActivityResult
        if (keyUri == null) return@rememberLauncherForActivityResult
        error = runCatching {
            val cert = ctx.contentResolver.openInputStream(certUri)!!.use { it.readBytes().decodeToString() }
            val key = ctx.contentResolver.openInputStream(keyUri)!!.use { it.readBytes().decodeToString() }
            certs.importPem(displayName(ctx, certUri), cert, key)
            entries = certs.entries()
        }.exceptionOrNull()?.message
    }
    val certPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Document URIs (msf:1234) carry no extension: ask the provider for the file name and type.
        val name = displayName(ctx, uri)
        val type = ctx.contentResolver.getType(uri)
        if (name.endsWith(".p12", true) || name.endsWith(".pfx", true) || type == "application/x-pkcs12") p12 = uri
        else { pickCert = uri; keyPicker.launch(arrayOf("*/*")) }
    }
    Section(stringResource(R.string.cert_section_title)) {
        Text(stringResource(R.string.cert_hint),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        entries.forEach { e ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(e.name, style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.cert_entry_subtitle, e.subject.take(60), DateFormat.getDateInstance().format(e.notAfter)), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (e.removable) TextButton(onClick = { certs.remove(e); entries = certs.entries() }) { Text(stringResource(R.string.cert_action_remove)) }
            }
        }
        Row {
            TextButton(onClick = { certPicker.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.cert_action_import)) }
            TextButton(enabled = !downloading, onClick = {
                downloading = true
                error = null
                scope.launch {
                    error = runCatching {
                        val d = withContext(Dispatchers.IO) { CertificateDownload.fetch() }
                        certs.importDownloaded(d)
                        entries = certs.entries()
                    }.exceptionOrNull()?.let { downloadError(ctx, it) }
                    downloading = false
                }
            }) { Text(stringResource(if (downloading) R.string.cert_action_downloading else R.string.cert_action_download)) }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
    p12?.let { uri ->
        var password by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { p12 = null },
            title = { Text(stringResource(R.string.cert_p12_dialog_title)) },
            text = { OutlinedTextField(password, { password = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    error = runCatching { certs.importPkcs12(displayName(ctx, uri), uri, password.toCharArray()); entries = certs.entries() }
                        .exceptionOrNull()?.message
                    p12 = null
                }) { Text(stringResource(R.string.cert_action_import_confirm)) }
            },
            dismissButton = { TextButton(onClick = { p12 = null }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
}
/** What to tell the user when Download certificate fails. */
private fun downloadError(ctx: Context, e: Throwable): String = when (e) {
    is CertificateDownload.Unavailable -> ctx.getString(R.string.cert_download_unavailable, CertificateDownload.SOURCE)
    is CertificateDownload.Invalid -> ctx.getString(R.string.cert_download_invalid, e.message)
    is java.io.IOException -> ctx.getString(R.string.cert_download_network, e.message ?: e.toString())
    else -> e.message ?: e.toString()
}
/** The picked file's name as the provider shows it, for naming an imported certificate. */
private fun displayName(ctx: Context, uri: Uri): String =
    runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: ctx.getString(R.string.cert_imported_fallback)
/**
 * Asks once to keep Mate out of Android's battery optimisation, shown only while it is in it: with the screen off
 * Android may slow an optimised app down, and the sound to the car crackles (19.11.2026: "dass wenn die Mate-App im
 * Hintergrund läuft und das Gerät in Standby geht, dass das Telefon dann nicht einfach drosseln darf").
 */
@Composable
internal fun BatteryOptimisationCard() {
    val ctx = LocalContext.current
    var ignoring by remember { mutableStateOf(PowerState.ignoringOptimisation(ctx)) }
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(owner) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) ignoring = PowerState.ignoringOptimisation(ctx) }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }
    if (ignoring) return
    androidx.compose.material3.Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.power_opt_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.power_opt_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            androidx.compose.material3.FilledTonalButton(onClick = {
                runCatching {
                    @android.annotation.SuppressLint("BatteryLife")
                    val i = Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:" + ctx.packageName))
                    ctx.startActivity(i)
                }.onFailure { runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } }
            }) { Text(stringResource(R.string.power_opt_button)) }
        }
    }
}
