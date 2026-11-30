// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * System L-126: the folder tells the part (the apps planned in System L-121) and the licence. This test keeps it so:
 * Mate's own code lies in app/idmate/mate and is AGPL, AARE's and mixed files lie in net/prototux/aare; a part uses
 * only the parts below it. The car screen (shell) and the tablet app (phone) sit on top and may use every part.
 */
class BoundaryTest {
    private val src = File("src/main/java")
    private val own = File(src, "app/idmate/mate")

    /** Which other parts each part may use. Base: core (settings, storage, language…), kit (colours), debug (log). */
    private val allowed = mapOf(
        "core" to setOf("kit", "debug"),
        "kit" to setOf("core", "debug"),
        "debug" to setOf("core", "kit"),
        "sound" to BASE,
        "speech" to BASE + "sound",
        "music" to BASE + setOf("sound", "speech"),
        "link" to BASE,
        "navi" to BASE + setOf("sound", "speech", "link", "carlink", "trips"),
        "carlink" to BASE + setOf("sound", "navi"),
        "trips" to BASE + setOf("link", "navi"),
        "dash" to BASE + setOf("link", "navi"),
    )

    /**
     * Known crossings, each to go when the parts become apps of their own (System L-121) - no new ones.
     * File (below app/idmate/mate) → the parts it may use besides [allowed].
     */
    private val known = mapOf(
        "core/Storage.kt" to setOf("music"),                  // settles the music's place once (L-086): are lists subscribed?
        "speech/VoiceAssistant.kt" to setOf("music", "navi"), // the assistant plays music and starts the guidance on request
        "link/IdmatePlan.kt" to setOf("navi"),                // a route planned in IDmate, handed to Mate Navi
        "link/ServerLogbookUi.kt" to setOf("trips"),          // the server's logbook beside the own trips
        "link/DashData.java" to setOf("dash"),                // IDmate Auto: the car app behind the dashboard area
        "link/IdmateCarService.java" to setOf("dash"),
        "link/VehicleHub.java" to setOf("dash"),
    )

    private fun part(f: File) = f.relativeTo(own).path.substringBefore('/')

    private fun imports(f: File): Set<String> = Regex("""^import app\.idmate\.mate\.([a-z]+)""", RegexOption.MULTILINE)
        .findAll(f.readText()).map { it.groupValues[1] }.toSet()

    @Test fun partsUseOnlyTheirPartsBelow() {
        assertTrue("run from the app module: $own not found", own.isDirectory && own.walkTopDown().count { it.isFile } > 150)
        val wrong = own.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.flatMap { f ->
            val p = part(f)
            val may = allowed[p] ?: return@flatMap emptySequence()          // shell, phone: on top
            val rel = f.relativeTo(own).path
            val ok = known[rel].orEmpty()
            imports(f).filter { it != p && it !in may && it !in ok }.map { "$rel uses $it" }.asSequence()
        }.toList()
        assertTrue("parts used across the boundaries (see BoundaryTest.allowed):\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun noPartUsesTheScreens() {
        val wrong = own.walkTopDown().filter { it.isFile && part(it) !in setOf("shell", "phone") }
            .filter { f -> imports(f).any { it == "shell" || it == "phone" } }.map { it.relativeTo(own).path }.toList()
        assertTrue("only shell and phone are on top: $wrong", wrong.isEmpty())
    }

    @Test fun theFolderIsTheLicence() {
        val files = src.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.toList()
        assertTrue("found only ${files.size} sources", files.size > 300)
        val ownNotAgpl = files.filter { it.startsWith(own) && !it.readText().contains("SPDX-License-Identifier: AGPL-3.0-or-later") }
        val agplOutside = files.filter { !it.startsWith(own) && it.readText().contains("SPDX-License-Identifier: AGPL-3.0-or-later") }
        assertTrue("own files without AGPL: $ownNotAgpl", ownNotAgpl.isEmpty())
        assertTrue("AGPL files outside app/idmate/mate (move them there): $agplOutside", agplOutside.isEmpty())
    }

    private companion object {
        val BASE = setOf("core", "kit", "debug")
    }
}
