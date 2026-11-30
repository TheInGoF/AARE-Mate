// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.debug

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** For tests (CarTools "debug_ui"): what this shell decided to show, where a picture of the screen may not be taken. */
internal object ShellDebug {
    @Volatile var onDashboard = false
    @Volatile var title: String? = null
    /** The title strip runs along the bottom of the screen: pages keep their own bottom corner clear of it (O191). */
    var titleShown by androidx.compose.runtime.mutableStateOf(false)
}
