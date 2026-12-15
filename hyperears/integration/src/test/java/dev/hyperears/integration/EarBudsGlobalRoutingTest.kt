// SPDX-License-Identifier: GPL-3.0-only
package dev.hyperears.integration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class EarBudsGlobalRoutingTest {
    @Test fun registeredBudsStayWithTheLegacyDriver() {
        val buds = EarbudIdentity(
            deviceName = "REDMI Buds 8 Lite",
            standardHeadset = true,
            nativeSystemEarbud = true,
            earBudsGlobalBuds8Lite = true,
        )
        assertEquals("01013A01", EarbudAdapterRegistry.resolve(buds)?.id)
        assertNull(EarbudAdapterRegistry.forIntegration(buds))
        assertNull(EarbudAdapterRegistry.forIntegration(buds, forcedAdapterId = StandardEarbudAdapter.ID))
    }

    @Test fun anotherVendorStillUsesHyperEars() {
        val earbud = EarbudIdentity(deviceName = "OPPO Enco Free4", standardHeadset = true)
        assertNotNull(EarbudAdapterRegistry.forIntegration(earbud))
        assertEquals(OppoEncoFree4Adapter().id, EarbudAdapterRegistry.forIntegration(earbud)?.id)
    }
}
