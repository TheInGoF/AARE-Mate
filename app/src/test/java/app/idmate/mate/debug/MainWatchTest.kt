// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.debug

import org.junit.Assert.assertEquals
import org.junit.Test

/** System I-153, I-196: where the screen's thread stands, as the log names it - the top of the stack, then Mate's own lines. */
class MainWatchTest {
    private fun f(cls: String, m: String, line: Int) = StackTraceElement(cls, m, "X.kt", line)

    @Test fun topThenMatesOwnLines() {
        val stack = arrayOf(
            f("java.lang.Object", "wait", -2), f("java.lang.Object", "wait", 405), f("java.lang.Thread", "join", 2220),
            f("net.prototux.aare.audio.CarAudioOut", "stop", 257),
            f("android.os.Handler", "handleCallback", 991),
            f("net.prototux.aare.car.CarSessionLifecycleKt", "teardown", 111),
            f("app.idmate.mate.shell.Something", "run", 7),
            f("android.os.Looper", "loop", 317))
        assertEquals("Object.wait:-2 < Object.wait:405 < Thread.join:2220 < CarAudioOut.stop:257 << CarSessionLifecycleKt.teardown:111 < Something.run:7",
            MainWatch.where(stack))
    }

    @Test fun aStackWithoutMatesLinesBelow() {
        assertEquals("MessageQueue.nativePollOnce:-2 < Looper.loop:317",
            MainWatch.where(arrayOf(f("android.os.MessageQueue", "nativePollOnce", -2), f("android.os.Looper", "loop", 317))))
    }
}
