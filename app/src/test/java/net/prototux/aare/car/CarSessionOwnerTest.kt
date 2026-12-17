// SPDX-License-Identifier: GPL-3.0-or-later
package net.prototux.aare.car

import aap_protobuf.service.control.message.ServiceDiscoveryResponseOuterClass.ServiceDiscoveryResponse
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class CarSessionOwnerTest {
    @After fun reset() = CarData.reset()

    @Test fun previousSessionCannotClaimOrEndTheReplacement() {
        val first = Any()
        val second = Any()
        val reply = ServiceDiscoveryResponse.getDefaultInstance()
        CarData.beginSession(first)
        CarData.discovered(reply, first)
        assertTrue(CarData.state.value.connected)
        CarData.beginSession(second)
        assertFalse(CarData.currentSession(first))
        CarData.discovered(reply, first)
        assertFalse(CarData.state.value.connected)
        CarData.discovered(reply, second)
        CarData.reset(first)
        assertTrue(CarData.currentSession(second))
        assertTrue(CarData.state.value.connected)
        CarData.reset(second)
        assertFalse(CarData.currentSession(second))
        assertFalse(CarData.currentSession(first))
        assertFalse(CarData.state.value.connected)
    }
}
