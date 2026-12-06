// SPDX-FileCopyrightText: 2026 Ingo Fredersdorf
// SPDX-License-Identifier: AGPL-3.0-or-later
package app.idmate.mate.navi.charge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** System I-180: the network of an operator's name, remembered - the same answer the first and every later time. */
class ChargeNetworksTest {
    @Test fun theAnswerStaysTheSame() {
        repeat(2) {
            assertEquals("enbw", ChargeNetworks.of("EnBW mobility+ AG und Co.KG"))
            assertEquals("tesla", ChargeNetworks.of("Tesla Germany GmbH"))
            assertEquals("aral", ChargeNetworks.of("Aral pulse"))
            assertNull(ChargeNetworks.of("Stadtwerke Irgendwo"))
            assertNull(ChargeNetworks.of(" "))
        }
    }
}
