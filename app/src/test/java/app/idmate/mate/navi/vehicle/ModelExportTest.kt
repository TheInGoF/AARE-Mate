// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.vehicle

import app.idmate.mate.debug.ModelBook
import app.idmate.mate.link.DashData
import app.idmate.mate.navi.charge.ChargePlanner
import app.idmate.mate.navi.charge.ChargeRolling
import app.idmate.mate.navi.charge.ChargeTestWorld
import java.io.ByteArrayOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * System L-128 (02.12.2026: "die Modelldaten downloadbar machen ... die Datenanalyse nachvollziehen"): the file's own
 * part - what the models say, what was learned and from what - and the stretch record behind the hit list.
 */
@RunWith(RobolectricTestRunner::class)
class ModelExportTest {
    private val car = EnergyModel.Car(capacityWh = 86_000, socPercent = 62.0, consumptionKwh100 = 18.5, outsideCelsius = 4f,
        curve = listOf(30.0 to 14.0, 60.0 to 15.0, 100.0 to 18.0, 130.0 to 23.0, 160.0 to 30.0), recentFactor = 1.05)
    private val now = 1_796_197_260_000L

    private fun input(served: JSONObject? = null) = ModelExport.Input(now, "2.5.41", car, levelKnown = true, variant = "pros", useIdmateCurve = true,
        rates = NaviPreheat.Rates.decode("0:0.31,0.35,0.28;5:0.40"), hits = listOf(ChargeBuffer.Sample(1.2, 80.0), ChargeBuffer.Sample(-0.4, 120.0),
            ChargeBuffer.Sample(0.9, 45.0), ChargeBuffer.Sample(3.0, 12.0)), cruiseKmh = 128.0, townSurcharge = 0.14, served = served,
        records = mapOf(ModelBook.STRETCHES to listOf(JSONObject().put("km", 80.0).put("missed_pct", 1.2)), ModelBook.HEATINGS to emptyList(),
            ModelBook.MODELS to emptyList()),
        log = listOf("02/12 07:41:10CHARGE charging: stretch of 80 km driven"), batteryC = 9.0,
        trips = listOf(app.idmate.mate.trips.TripStore.TripRow(7, now - 3 * 3600_000L, now - 2 * 3600_000L, 52.5, 13.4, 52.6, 13.5, "Zuhause", "Büro",
            64.2, 80.0, 62.0, 15.3, 23.8, 131.0, 240)),
        charges = listOf(
            app.idmate.mate.trips.TripStore.ChargeRow(3, now - 30 * 86_400_000L, now - 30 * 86_400_000L + 25 * 60_000L, 52.5, 13.4, "Ladepark Geheim", true, 12.0, 80.0, 58.5, 199.7,
                app.idmate.mate.trips.TripDetector.ChargeSource.STICK, false),
            app.idmate.mate.trips.TripStore.ChargeRow(2, now - 40 * 86_400_000L, now - 40 * 86_400_000L + 600 * 60_000L, 52.5, 13.4, "Zuhause", null, 40.0, 80.0, null, null,
                app.idmate.mate.trips.TripDetector.ChargeSource.LEVEL, false)))

    private fun table(o: JSONObject) = o.getJSONArray("columns").let { c -> (0 until c.length()).map { c.getString(it) } } to
        o.getJSONArray("rows").let { r -> (0 until r.length()).map { r.getJSONArray(it) } }

    @Test fun parkedCarKeepsLearnedChargingAndRecentConsumptionWithoutInventingALiveLevel() {
        val app = RuntimeEnvironment.getApplication()
        DashData.debugEnergyModel(app, """{"type":"energy_model","data":{
            "capacity":84.2,"consumption":[{"v":50,"kwh100":14},{"v":100,"kwh100":18}],
            "recent":{"speed":100,"consumption":19.8,"distance":65},
            "charging":{"curve":[[50,140]],"share":[[13,0.5]]}}}""")
        assertNull(CarDataService.car(app))
        val parked = VehicleModels.carOf(app)
        assertEquals(84_200, parked.capacityWh)
        assertEquals(1.1, parked.recentFactor, 1e-8)
        assertEquals(70.0, VehicleModels.chargeKw(parked, 300, 50.0, 13.0), 1e-8)
        assertTrue(DashData.debugTelemetry(app, JSONObject().put("soc", 63.0)))
        val live = CarDataService.car(app)!!
        assertEquals(63.0, live.socPercent, 0.0)
        assertEquals(parked.copy(socPercent = 63.0), live)
    }

    @Test fun whatTheModelsSayAndWhatWasLearned() {
        val o = ModelExport.build(input())
        assertEquals(ModelExport.FORMAT, o.getString("format")); assertEquals("2026-12-02T07:41Z", o.getString("made_utc"))
        assertEquals("curve of IDmate", o.getJSONObject("car").getString("model")); assertEquals(1.05, o.getJSONObject("car").getDouble("recent_factor"), 1e-9)
        // the page's curves with the planning's own functions
        val (cols, rows) = table(o.getJSONObject("tables").getJSONObject("consumption"))
        assertEquals(VehicleModels.SPEEDS.size, rows.size)
        val at100 = rows.first { it.getDouble(0) == 100.0 }
        assertEquals(VehicleModels.kwh100(car, 100.0), at100.getDouble(cols.indexOf("kwh100_now")), 0.006)
        assertEquals(VehicleModels.kwh100(car, 100.0, -10.0), at100.getDouble(cols.indexOf("kwh100_at_-10c")), 0.006)
        val (ccols, crows) = table(o.getJSONObject("tables").getJSONObject("charging"))
        assertEquals(VehicleModels.chargeKw(car, VehicleModels.CHARGER_KW, 50.0, 25.0), crows.first { it.getDouble(0) == 50.0 }.getDouble(ccols.indexOf("kw_battery_25c")), 0.06)
        assertTrue(o.getJSONObject("tables").getJSONObject("preheating").getJSONArray("examples").length() >= 4)
        // the hit list one by one, its mean with its sign and the root mean square of the stretches that count (30 km and more)
        val hit = o.getJSONObject("learned").getJSONObject("hit_list")
        assertEquals(4, hit.getJSONObject("samples").getJSONArray("rows").length()); assertEquals(3, hit.getInt("counted"))
        assertEquals((1.5 - 0.3333 + 2.0) / 3, hit.getDouble("mean_missed_pct_per_100km"), 0.01)
        val bands = o.getJSONObject("learned").getJSONObject("heating_rates").getJSONArray("bands")
        assertEquals(2, bands.length()); assertEquals(0.31, bands.getJSONObject(0).getDouble("median_k_per_min"), 1e-9)
        assertEquals(0.14, o.getJSONObject("learned").getJSONObject("town_surcharge").getDouble("share"), 1e-9)
        assertEquals(1, o.getJSONObject("records").getJSONArray(ModelBook.STRETCHES).length())
        assertEquals(1, o.getJSONObject("log").getJSONArray("lines").length())
        assertTrue(o.getJSONObject("about").getJSONArray("checks").length() >= 5)
        assertTrue(o.getJSONObject("model_served").has("note"))
    }

    /** System I-160 (02.12.2026: "Keine Ladungen sagt er. Dabei gibt es vergangene vor dem Update"). */
    @Test fun theTabletsOwnBookWithTheChargesOfBefore() {
        val o = ModelExport.build(input())
        val (cols, rows) = table(o.getJSONObject("book").getJSONObject("charges"))
        assertEquals(2, rows.size)
        assertEquals(58.5, rows[0].getDouble(cols.indexOf("kwh")), 1e-9); assertEquals(199.7, rows[0].getDouble(cols.indexOf("max_kw")), 1e-9)
        assertEquals("STICK", rows[0].getString(cols.indexOf("source"))); assertEquals(25.0, rows[0].getDouble(cols.indexOf("min")), 1e-9)
        assertTrue(rows[1].isNull(cols.indexOf("kwh")) && rows[1].isNull(cols.indexOf("dc")))          // found from the level alone
        val (tcols, trips) = table(o.getJSONObject("book").getJSONObject("trips"))
        assertEquals(64.2, trips.single().getDouble(tcols.indexOf("km")), 1e-9); assertEquals(60.0, trips.single().getDouble(tcols.indexOf("min")), 1e-9)
        // the top says where the charges are, and no kind of record claims "0 charges"
        val summary = o.getJSONObject("summary")
        assertEquals(2, summary.getInt("book_charges")); assertFalse(summary.getJSONObject("records").has(ModelBook.CHARGES))
        assertFalse(o.getJSONObject("records").has(ModelBook.CHARGES))
        // nothing of where: no place's name, no position
        val text = o.toString()
        for (word in listOf("Geheim", "Zuhause", "Büro", "52.5", "13.4")) assertFalse(word, text.contains(word))
    }

    @Test fun theModelServedWithItsAge() {
        val served = JSONObject().put("received_utc", "2026-12-02T07:11Z").put("received_ms", now - 30 * 60_000L).put("data", JSONObject().put("capacity", 84.2))
        val m = ModelExport.build(input(served)).getJSONObject("model_served")
        assertEquals(30.0, m.getDouble("age_min"), 1e-9); assertEquals(84.2, m.getJSONObject("data").getDouble("capacity"), 1e-9)
        assertFalse(m.has("received_ms"))
    }

    /** Nothing in the file may say where the car was or how to reach the server. */
    private fun keys(v: Any?, out: MutableList<String>) {
        when (v) {
            is JSONObject -> v.keys().forEach { k -> out += k; keys(v.get(k), out) }
            is JSONArray -> (0 until v.length()).forEach { keys(v.get(it), out) }
        }
    }

    @Test fun noKeyTellsAPlaceOrAnAccess() {
        val all = ArrayList<String>().also { keys(ModelExport.build(input()), it) }
        val bad = Regex("(^|_)(lat|lon|latitude|longitude|address|token|url|server_address|plate)($|_)")
        assertNull(all.firstOrNull { bad.containsMatchIn(it.lowercase()) })
    }

    @Test fun theFileWithAndWithoutTheServersPart() {
        val mate = ModelExport.build(input())
        val with = ByteArrayOutputStream().also { ModelExport.write(it, mate, """ {"v":1,"type":"model_data","data":{"format":"idmate-model-data/1"}} """, "from IDmate") }
        val a = JSONObject(with.toString("UTF-8"))
        assertEquals("idmate-model-data/1", a.getJSONObject("server").getJSONObject("data").getString("format"))
        // the server's own summary stands at the top too
        val top = ByteArrayOutputStream().also { ModelExport.write(it, mate, """{"data":{"summary":{"charges_in_the_book":118,"dc_charges_with_curve":10}}}""", "from IDmate") }
        assertEquals(118, JSONObject(top.toString("UTF-8")).getJSONObject("summary").getJSONObject("server").getInt("charges_in_the_book"))
        assertEquals(ModelExport.FORMAT, a.getString("format")); assertFalse(a.has("server_missing"))
        val without = ByteArrayOutputStream().also { ModelExport.write(it, mate, null, "IDmate could not be reached: SocketTimeoutException") }
        val b = JSONObject(without.toString("UTF-8"))
        assertFalse(b.has("server")); assertTrue(b.getString("server_missing").startsWith("IDmate could not be reached"))
        assertFalse("the part built once is not changed by writing it", mate.has("server_missing"))
    }

    @Test fun aStretchWithWhatStandsBehindTheFigure() {
        val w = ChargeTestWorld
        val small = EnergyModel.Car(capacityWh = 77_000, socPercent = 70.0)
        var noted = Double.NaN to 0.0
        var seen: ChargeRolling.Stretch? = null
        val roll = ChargeRolling(w.track(100), small, ChargePlanner.Rules(), w.near(emptyList()), 60.0, emptyList(), detail = { seen = it }) { p, km -> noted = p to km }
        val end = 60.0 - 100 * 180 * 1.1 / 770
        roll.arrived(100_000.0, end)
        val s = seen!!
        // the same figure the hit list gets, with its parts
        assertEquals(noted.first, s.takenPercent - s.modelPercent, 1e-9); assertEquals(noted.second, s.km, 1e-9)
        assertEquals(60.0, s.fromPercent, 1e-9); assertEquals(end, s.toPercent, 1e-9); assertFalse(s.charged)
        assertEquals(100 * 180 / 770.0, s.modelPercent, 0.01)
        assertTrue(s.scale > 1.0)
        // a receiver that throws does not reach the drive, and the hit list still gets its figure
        var again = 0
        val rough = ChargeRolling(w.track(100), small, ChargePlanner.Rules(), w.near(emptyList()), 60.0, emptyList(), detail = { error("no") }) { _, _ -> again++ }
        rough.arrived(100_000.0, end)
        assertEquals(1, again)
        assertNotNull(ModelRecords.car(car).getJSONArray("curve_kmh_kwh100"))
    }

    @Test fun theWatchTellsTheRiseItsRateCameFrom() {
        val watch = NaviPreheat.Watch()
        assertNull(watch.reading(5.0, 0L, "stick")); assertNull(watch.last)
        val rate = watch.reading(8.0, 10 * 60_000L, "stick")!!
        assertEquals(0.3, rate, 1e-9)
        val rise = watch.last!!
        assertEquals(5.0, rise.fromC, 1e-9); assertEquals(8.0, rise.toC, 1e-9); assertEquals(10.0, rise.minutes, 1e-9)
    }
}
