// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.debug

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** System L-128: what the models see is kept in small files - the newest of each kind, and a broken line costs only itself. */
@RunWith(RobolectricTestRunner::class)
class ModelBookTest {
    private lateinit var dir: File

    @Before fun fresh() {
        dir = File(System.getProperty("java.io.tmpdir"), "modelbook-" + System.nanoTime())
        ModelBook.flush()
        ModelBook.init(dir)
    }

    @Test fun theNewestAreKept() {
        val keep = ModelBook.KEEP.getValue(ModelBook.CHARGES)
        repeat(keep * 2) { ModelBook.add(ModelBook.CHARGES, JSONObject().put("n", it)) }
        ModelBook.flush()
        val read = ModelBook.read(ModelBook.CHARGES)
        assertEquals(keep, read.size)
        assertEquals(keep * 2 - 1, read.last().getInt("n"))
        // the file itself stays small (cut back once it grew a quarter over)
        assertTrue(File(dir, "charges.jsonl").readLines().size <= keep * 5 / 4 + 1)
        assertEquals(keep, ModelBook.counts().getValue(ModelBook.CHARGES))
    }

    @Test fun aBrokenLineCostsOnlyItself() {
        ModelBook.add(ModelBook.STRETCHES, JSONObject().put("km", 41.5))
        ModelBook.flush()
        File(dir, "stretches.jsonl").appendText("{broken\n")
        ModelBook.add(ModelBook.STRETCHES, JSONObject().put("km", 80.0))
        ModelBook.flush()
        assertEquals(listOf(41.5, 80.0), ModelBook.read(ModelBook.STRETCHES).map { it.getDouble("km") })
    }

    @Test fun theModelServedIsKeptAndItsHistoryOnlyWhenWhatLastsChanged() {
        fun telegram(capacity: Double, firstKwh100: Double) = """{"v":1,"type":"energy_model","data":{"capacity":$capacity,"t_ext":4.0,
            "consumption":[{"v":30,"kwh100":$firstKwh100},{"v":40,"kwh100":15.0}],"basis":{"trips":120,"distance":5400}}}"""
        assertNull(ModelBook.telegramKept())
        ModelBook.telegram(telegram(84.2, 14.1))
        ModelBook.telegram(telegram(84.2, 14.9))       // the curve moved with the outside temperature: the same model
        ModelBook.telegram("""{"type":"status","data":{"soc":50}}""")     // not a model
        ModelBook.flush()
        val kept = ModelBook.telegramKept()!!
        assertEquals(14.9, kept.getJSONObject("data").getJSONArray("consumption").getJSONObject(0).getDouble("kwh100"), 1e-9)
        assertTrue(kept.getString("received_utc").endsWith("Z") && kept.getLong("received_ms") > 0)
        assertEquals(1, ModelBook.read(ModelBook.MODELS).size)
        ModelBook.telegram(telegram(83.9, 14.9))       // the capacity changed: a new line
        ModelBook.flush()
        assertEquals(listOf(84.2, 83.9), ModelBook.read(ModelBook.MODELS).map { it.getJSONObject("data").getDouble("capacity") })
    }

    @Test fun timesAreUtcToTheMinute() {
        assertEquals("2026-12-02T07:41Z", ModelBook.utc(1_796_197_260_000L + 30_000L))
    }
}
