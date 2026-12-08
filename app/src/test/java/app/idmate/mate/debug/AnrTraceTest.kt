// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnrTraceTest {
    /** Shaped like Android's report of a not responding Mate (head as in the log of 08.12.2026, then the threads). */
    private val report = """
        Subject: Broadcast of Intent { act=android.intent.action.SCREEN_OFF flg=0x50200010 }
        Timeout: 10001
        TimeoutStart: 71545727
        RssHwmKb: 790356
        RssKb: 633192
        VmSwapKb: 32928

        --- CriticalEventLog ---
        capacity: 20
        events <
        >

        ----- pid 4711 at 2026-12-07 18:08:50.123+0100 -----
        Cmd line: app.idmate.mate

        "main" prio=5 tid=1 Blocked
          | group="main" sCount=1 ucsCount=0 flags=1 obj=0x72c0a1b8 self=0xb4000071
          | held mutexes=
          at net.prototux.aare.audio.MicRouter.shutdown(MicRouter.kt:92)
          - waiting to lock <0x0a1b2c3d> (a net.prototux.aare.audio.MicRouter) held by thread 23
          at net.prototux.aare.car.CarSessionLifecycleKt.teardown(CarSessionLifecycle.kt:121)
          at net.prototux.aare.car.CarSession${'$'}${'$'}ExternalSyntheticLambda5.run(D8${'$'}${'$'}SyntheticClass:0)
          at android.os.Handler.handleCallback(Handler.java:991)
          at android.os.Handler.dispatchMessage(Handler.java:102)
          at android.os.Looper.loopOnce(Looper.java:232)
          at android.os.Looper.loop(Looper.java:317)
          at net.prototux.aare.SomethingOwn.never(SomethingOwn.kt:1)
          at android.app.ActivityThread.main(ActivityThread.java:8705)

        "aare-phone-mic" prio=10 tid=23 Native
          | group="main" sCount=1
          at android.media.AudioRecord.native_read_in_byte_array(Native method)
          at net.prototux.aare.audio.MicRouter.startPhoneMic${'$'}lambda${'$'}0(MicRouter.kt:122)
    """.trimIndent()

    @Test
    fun saysWhereTheScreensThreadStood() {
        val s = AnrTrace.summary(report.lineSequence())
        // the head up to its event list, as before
        assertTrue(s, s.startsWith("Subject: Broadcast of Intent"))
        assertTrue(s, "VmSwapKb: 32928" in s)
        assertFalse(s, "CriticalEventLog" in s)
        assertTrue(s, " - screen's thread Blocked at MicRouter.shutdown:92 < CarSessionLifecycleKt.teardown:121" in s)
        // Mate's own frames below the top four
        assertTrue(s, "<< SomethingOwn.never:1" in s)
        assertTrue(s, s.endsWith("its lock held by thread 23 \"aare-phone-mic\""))
        // nothing of the other threads' stacks
        assertFalse(s, "native_read" in s)
    }

    @Test
    fun aReportWithoutThreadsKeepsItsHead() {
        assertEquals("Subject: x | Timeout: 10001", AnrTrace.summary("Subject: x\nTimeout: 10001\n--- CriticalEventLog ---\ncapacity: 20".lineSequence()))
    }

    @Test
    fun shortFrames() {
        assertEquals("CarSession.teardown:117", AnrTrace.short("net.prototux.aare.car.CarSession.teardown(CarSessionLifecycle.kt:117)"))
        assertEquals("Object.wait", AnrTrace.short("java.lang.Object.wait(Native method)"))
    }
}
