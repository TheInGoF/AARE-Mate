// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.link

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** System L-087: the car's live values (stick) ahead of the server's, IDmate's range kept apart, the consumption of now. */
@RunWith(RobolectricTestRunner::class)
class TelemetryLiveTest {
    private fun t(src: String, atMs: Long, data: String) =
        """{"v":1,"src":"$src","ts":"${Instant.ofEpochMilli(atMs)}","seq":1,"type":"status","data":$data}"""

    @Test fun badConsumptionCurveDoesNotInvalidateChargingData() {
        for (point in listOf("""{"v":50,"kwh100":20}""", """{"v":49,"kwh100":18}""",
            """{"v":90,"kwh100":"NaN"}""", """{"v":90,"kwh100":-1}""", "null")) {
            val tel = Telemetry()
            tel.acceptEnergyModel("""{"type":"energy_model","data":{"capacity":0,
                "consumption":[{"v":50,"kwh100":14},$point],"charging":{"curve":[null,[50,140],[10],["NaN",120]]},
                "recent":{"distance":51,"speed":0,"consumption":17},"rain":[{"level":1,"kwh100":-1}]}}""")
            val model = tel.energyModel()
            assertEquals(0, model.speeds.size)
            assertEquals(140.0, model.dcKw.single(), 0.0)
            assertEquals(0.0, model.rain[1], 0.0)
            assertNull(model.capacityKwh)
            assertNull(model.recentSpeed)
        }
    }

    @Test fun stickHoldsAgainstANewerServerValue() {
        val tel = Telemetry()
        val now = System.currentTimeMillis()
        tel.accept(t("stick", now - 5_000, """{"range":186,"soc":51}"""))
        tel.accept(t("backend", now, """{"range":176,"soc":53}"""))
        assertEquals(186.0, tel.number("range")!!, 0.0)
        assertEquals("stick", tel.get("soc").src)
        assertEquals(176.0, (tel.from("backend", "range").v as Number).toDouble(), 0.0)
    }

    @Test fun serverTakesOverWhenTheStickIsSilent() {
        val tel = Telemetry()
        val now = System.currentTimeMillis()
        tel.accept(t("stick", now - 5 * 60_000, """{"range":186}"""))
        tel.accept(t("backend", now, """{"range":176}"""))
        assertEquals(176.0, tel.number("range")!!, 0.0)
    }

    @Test fun consumptionOfNowFromPowerAndSpeed() {
        val tel = Telemetry()
        val now = System.currentTimeMillis()
        tel.accept(t("stick", now - 1_000, """{"power":20,"speed":100}"""))
        assertEquals(20.0, tel.number("consumption_now")!!, 0.01)
        tel.accept(t("stick", now, """{"power":30,"speed":100}"""))
        val c = tel.number("consumption_now")!!
        assert(c > 20.0 && c < 21.0) { "smoothed: $c" }
        tel.accept(t("stick", now + 1_000, """{"power":5,"speed":3}"""))   // standing: not counted
        assertNotNull(tel.number("consumption_now"))
        assertNull(tel.from("backend", "consumption_now"))
    }
}
