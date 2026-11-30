// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.core

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** System L-126: every class the manifest names (activities, services, receivers, providers) exists under that name. */
class ManifestClassesTest {
    @Test fun everyComponentIsThere() {
        val xml = File("src/main/AndroidManifest.xml").readText()
        val namespace = "net.prototux.aare"
        val names = Regex("""<(activity|activity-alias|service|receiver|provider|application)\b[^>]*?android:name="([^"]+)"""", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml).map { it.groupValues[2] }.toList()
        assertTrue("manifest not read", names.size > 20)
        val missing = names.map { if (it.startsWith(".")) namespace + it else it }
            .filter { runCatching { Class.forName(it, false, javaClass.classLoader) }.isFailure }
        assertTrue("classes named in the manifest but not there: $missing", missing.isEmpty())
    }
}
