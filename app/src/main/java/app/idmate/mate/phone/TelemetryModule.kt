// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.phone

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.idmate.mate.link.StickLink
import app.idmate.mate.link.VehicleHub
import app.idmate.mate.link.obd.NoElm
import app.idmate.mate.link.obd.ObdLink
import app.idmate.mate.link.obd.ObdModule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.prototux.aare.R
import net.prototux.aare.ui.DataRow
import net.prototux.aare.ui.Section

/** System L-163: the ELM module Mate asks the car through - choose it, try it, see whether it is used. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TelemetryModule(hub: VehicleHub, now: Long) {
    val ctx = LocalContext.current
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    var changes by remember { mutableLongStateOf(0) }
    val module = remember(changes) { ObdModule.load(ctx) }
    var searching by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    val found = remember { mutableStateListOf<ObdModule>() }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (StickLink.permitted(ctx)) searching = true else result = res.getString(R.string.stick_no_permission) }
    fun search() { result = ""; found.clear(); if (StickLink.permitted(ctx)) searching = true else ask.launch(StickLink.permissions()) }
    if (searching) Search(found) { searching = false; if (found.isEmpty()) result = res.getString(R.string.obd_none_found) }

    Section(stringResource(R.string.obd_title)) {
        Hint(stringResource(R.string.obd_hint))
        if (module != null) {
            val link = remember(now, changes) { hub.obd() }
            DataRow(stringResource(R.string.obd_module), module.name)
            DataRow(stringResource(R.string.send_state), stringResource(link?.state.text()))
            if (link != null) DataRow(stringResource(R.string.obd_answers), link.answers.toString())
            if (module.address == StickLink.saved(ctx)) Hint(stringResource(R.string.obd_own_stick))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (module == null) Button(onClick = ::search, enabled = !searching) { Text(stringResource(if (searching) R.string.obd_searching else R.string.obd_search)) }
            else {
                // while Mate asks the car the line is taken: its state says more than a try
                if (hub.obd() == null) Button(onClick = {
                    result = res.getString(R.string.send_testing)
                    scope.launch {
                        result = withContext(Dispatchers.IO) { runCatching { module.test(ctx) } }.fold(
                            { (name, _) -> res.getString(R.string.obd_test_ok, name) },
                            { res.getString(if (it is NoElm) R.string.obd_s_no_elm else R.string.obd_s_no_module) })
                    }
                }) { Text(stringResource(R.string.obd_test)) }
                FilledTonalButton(onClick = ::search, enabled = !searching) { Text(stringResource(if (searching) R.string.obd_searching else R.string.obd_other)) }
                TextButton(onClick = { ObdModule.forget(ctx); hub.obdChanged(); result = ""; changes++ }) { Text(stringResource(R.string.obd_forget)) }
            }
        }
        if (found.isNotEmpty()) {
            Text(stringResource(R.string.obd_choose), style = MaterialTheme.typography.bodyMedium)
            found.forEach { m ->
                TextButton(onClick = { m.save(ctx); hub.obdChanged(); found.clear(); searching = false; result = ""; changes++ }) { Text(m.name) }
            }
            TextButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) { Text(stringResource(R.string.obd_pair_first)) }
        }
        if (result.isNotEmpty()) Text(result, style = MaterialTheme.typography.bodyMedium)
    }
}

/** What is paired, and for 12 s what is near over Low Energy and has a name. */
@SuppressLint("MissingPermission")
@Composable
private fun Search(found: MutableList<ObdModule>, done: () -> Unit) {
    val ctx = LocalContext.current
    DisposableEffect(Unit) {
        found += ObdModule.paired(ctx)
        val scanner = ctx.getSystemService(Context.BLUETOOTH_SERVICE).let { it as? BluetoothManager }?.adapter?.bluetoothLeScanner
        val seen = object : ScanCallback() {
            override fun onScanResult(type: Int, r: ScanResult) {
                val name = r.device.name ?: r.scanRecord?.deviceName ?: return
                if (found.none { it.address == r.device.address }) found += ObdModule(r.device.address, name, true)
            }
        }
        runCatching { scanner?.startScan(seen) }
        onDispose { runCatching { scanner?.stopScan(seen) } }
    }
    LaunchedEffect(Unit) { delay(12_000); done() }
}

private fun ObdLink.State?.text(): Int = when (this) {
    null -> R.string.obd_s_no_car
    ObdLink.State.CONNECTING -> R.string.obd_s_connecting
    ObdLink.State.ASKING -> R.string.obd_s_asking
    ObdLink.State.STICK -> R.string.obd_s_stick
    ObdLink.State.STICK_MISSING -> R.string.obd_s_stick_missing
    ObdLink.State.SILENT -> R.string.obd_s_silent
    ObdLink.State.NO_MODULE -> R.string.obd_s_no_module
    ObdLink.State.NO_ELM -> R.string.obd_s_no_elm
}
