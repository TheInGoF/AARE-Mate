// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.phone

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.idmate.mate.link.ScanActivity
import app.idmate.mate.link.SetupActivity
import app.idmate.mate.link.Telemetry
import app.idmate.mate.link.VehicleHub
import app.idmate.mate.link.send.SendConfig
import app.idmate.mate.link.send.SendLoop
import app.idmate.mate.link.send.SendService
import app.idmate.mate.link.send.SendSource
import app.idmate.mate.link.send.SendValue
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.prototux.aare.R
import net.prototux.aare.ui.DataRow
import net.prototux.aare.ui.Section
import net.prototux.aare.ui.Toggle

/** System L-162: what Mate passes on to IDmate - set the connection up and check it, see the sources, choose the values. */
@Composable
internal fun TelemetryPage() {
    val ctx = LocalContext.current
    val hub = remember { VehicleHub.get(ctx) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    // the sources run while the page is open, also before anything is set up
    DisposableEffect(hub) { hub.acquire(); onDispose { hub.release() } }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Connection(now)
        Sources(hub, now)
        TelemetryModule(hub, now)
        Values(hub.telemetry, now)
        Section(stringResource(R.string.send_help_title)) { Hint(stringResource(R.string.send_help)) }
    }
}

@Composable
internal fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Connection(now: Long) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var changes by remember { mutableLongStateOf(0) }
    val config = remember(changes) { SendConfig.load(ctx) }
    val on = remember(changes) { SendConfig.on(ctx) }
    val status = remember(now, changes) { SendService.status() }
    var result by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }

    fun test() {
        result = res.getString(R.string.send_testing)
        scope.launch { result = res.getString(testText(withContext(Dispatchers.IO) { SendService.test(ctx) })) }
    }
    fun take(text: String) {
        val got = SendConfig.parse(text) { result = res.getString(badText(it)) } ?: return
        got.save(ctx)
        code = ""; changes++
        SendService.apply(ctx, renew = true)
        test()
    }
    val scan = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.let(::take) }

    Section(stringResource(R.string.send_connection)) {
        if (config == null) Hint(stringResource(R.string.send_none))
        else {
            Toggle(stringResource(R.string.send_on), stringResource(R.string.send_on_sub), on) {
                SendConfig.setOn(ctx, it); changes++; SendService.apply(ctx) }
            DataRow(stringResource(R.string.send_server), "${config.host}:${config.port}")
            DataRow(stringResource(R.string.send_account), config.user)
            DataRow(stringResource(R.string.send_certificate), stringResource(if (config.caPin != null) R.string.send_cert_own else R.string.send_cert_public))
            if (on && status != null) {
                DataRow(stringResource(R.string.send_state), stringResource(stateText(status.state)))
                DataRow(stringResource(R.string.send_waiting), status.waiting.toString())
                DataRow(stringResource(R.string.send_confirmed), status.sent.toString())
                DataRow(stringResource(R.string.send_last), if (status.lastAt == 0L) "–" else DateFormat.getTimeInstance().format(Date(status.lastAt)))
            }
        }
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val scanNow = { scan.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt(res.getString(R.string.send_scan_prompt))
                .setBeepEnabled(false).setOrientationLocked(false).setCaptureActivity(ScanActivity::class.java)) }
            if (config == null) Button(onClick = scanNow) { Text(stringResource(R.string.setup_scan)) }
            else {
                Button(onClick = ::test) { Text(stringResource(R.string.send_test)) }
                FilledTonalButton(onClick = scanNow) { Text(stringResource(R.string.setup_scan)) }
                TextButton(onClick = { SendService.forget(ctx); result = ""; changes++ }) { Text(stringResource(R.string.setup_clear)) }
            }
        }
        if (config == null) {
            // the code's text holds secrets: shown as dots
            OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.setup_hint)) },
                singleLine = true, visualTransformation = PasswordVisualTransformation())
            if (code.isNotBlank()) FilledTonalButton(onClick = { take(code) }) { Text(stringResource(R.string.setup_save)) }
        }
        if (result.isNotEmpty()) Text(result, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Sources(hub: VehicleHub, now: Long) {
    val ctx = LocalContext.current
    val sources = remember(now) { hub.telemetry.sources() }
    @Composable fun age(src: String): String {
        val at = sources[src]?.lastOkMs ?: 0
        return if (at == 0L) stringResource(R.string.send_source_none) else stringResource(R.string.send_source_age, ((now - at) / 1000).coerceAtLeast(0))
    }
    Section(stringResource(R.string.send_sources)) {
        DataRow(stringResource(R.string.send_source_stick), if (hub.stickEnabled()) age(SendSource.STICK) else stringResource(R.string.stick_state_off))
        DataRow(stringResource(R.string.send_source_obd), if (app.idmate.mate.link.obd.ObdModule.load(ctx) != null) age(SendSource.OBD) else stringResource(R.string.stick_state_off))
        DataRow(stringResource(R.string.send_source_car), age(SendSource.CAR))
        Hint(stringResource(R.string.send_sources_hint))
        TextButton(onClick = { ctx.startActivity(Intent(ctx, SetupActivity::class.java)) }) { Text(stringResource(R.string.send_stick_setup)) }
    }
}

@Composable
private fun Values(telemetry: Telemetry, now: Long) {
    val ctx = LocalContext.current
    var chosen by remember { mutableStateOf(SendConfig.optional(ctx)) }
    fun current(v: SendValue): Telemetry.Value? = listOf(SendSource.STICK, SendSource.OBD, SendSource.CAR).mapNotNull { telemetry.from(it, v.field) }
        .filter { now - it.tsMs < 120_000 || v == SendValue.ODOMETER && now - it.tsMs < 900_000 }.maxByOrNull { it.tsMs }
    Section(stringResource(R.string.send_values_required)) {
        Hint(stringResource(R.string.send_values_required_hint))
        SendValue.entries.filter { it.required }.forEach { v ->
            val value = remember(now) { current(v) }
            // the place itself is nobody's business on a page one shows around
            DataRow(stringResource(v.label()), when {
                value == null -> "–"
                v == SendValue.POSITION -> stringResource(R.string.send_value_there)
                value.v is Boolean -> stringResource(if (value.v as Boolean) R.string.send_yes else R.string.send_no)
                else -> "${value.v} ${v.unit()}".trim()
            })
        }
    }
    Section(stringResource(R.string.send_values_optional)) {
        Hint(stringResource(R.string.send_values_optional_hint))
        SendValue.entries.filter { !it.required }.forEach { v ->
            val value = remember(now) { current(v) }
            Toggle(stringResource(v.label()), if (value == null) stringResource(R.string.send_value_missing) else "${value.v} ${v.unit()}".trim(), v in chosen) { on ->
                chosen = if (on) chosen + v else chosen - v
                SendConfig.optional(ctx, chosen)
            }
        }
    }
}

private fun SendValue.label(): Int = when (this) {
    SendValue.SOC -> R.string.send_v_soc
    SendValue.SPEED -> R.string.send_v_speed
    SendValue.POSITION -> R.string.send_v_position
    SendValue.ODOMETER -> R.string.send_v_odometer
    SendValue.POWER -> R.string.send_v_power
    SendValue.CHARGING -> R.string.send_v_charging
    SendValue.BATTERY_TEMP -> R.string.send_v_battery_temp
    SendValue.OUTSIDE -> R.string.send_v_outside
    SendValue.RANGE -> R.string.send_v_range
    SendValue.VOLTAGE -> R.string.send_v_voltage
    SendValue.CURRENT -> R.string.send_v_current
    SendValue.ENERGY_LEFT -> R.string.send_v_energy_left
    SendValue.CAPACITY -> R.string.send_v_capacity
    SendValue.COUNTER -> R.string.send_v_counter
    SendValue.HVAC -> R.string.send_v_hvac
    SendValue.CABIN -> R.string.send_v_cabin
}

private fun SendValue.unit(): String = when (this) {
    SendValue.SOC -> "%"
    SendValue.SPEED -> "km/h"
    SendValue.ODOMETER, SendValue.RANGE -> "km"
    SendValue.POWER, SendValue.HVAC -> "kW"
    SendValue.BATTERY_TEMP, SendValue.OUTSIDE, SendValue.CABIN -> "°C"
    SendValue.VOLTAGE -> "V"
    SendValue.CURRENT -> "A"
    SendValue.ENERGY_LEFT, SendValue.CAPACITY, SendValue.COUNTER -> "kWh"
    SendValue.POSITION, SendValue.CHARGING -> ""
}

private fun stateText(state: String): Int = when (SendLoop.State.valueOf(state)) {
    SendLoop.State.SENDING -> R.string.send_s_sending
    SendLoop.State.REFUSED -> R.string.send_s_refused
    SendLoop.State.CERTIFICATE -> R.string.send_s_certificate
    SendLoop.State.NO_NET -> R.string.send_s_no_net
    SendLoop.State.NO_RECEIPT -> R.string.send_s_no_receipt
    SendLoop.State.WAITING, SendLoop.State.OFF -> R.string.send_s_waiting
}

private fun testText(state: String): Int = if (state == SendLoop.State.SENDING.name) R.string.send_test_ok else stateText(state)

private fun badText(bad: SendConfig.Bad): Int = when (bad) {
    SendConfig.Bad.NOT_OURS -> R.string.send_bad
    SendConfig.Bad.VERSION -> R.string.setup_bad_version
    SendConfig.Bad.ADDRESS -> R.string.send_bad_address
    SendConfig.Bad.ACCOUNT -> R.string.send_bad_account
    SendConfig.Bad.KEY -> R.string.send_bad_key
}
