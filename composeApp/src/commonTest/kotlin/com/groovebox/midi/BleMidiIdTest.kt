package com.groovebox.midi

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BleMidiIdTest {
    @Test
    fun bleDeviceIdsAreStableAndDistinctFromUsbIds() {
        val address = "AA:BB:CC:DD:EE:FF"
        val id = bleDeviceId(address)

        assertEquals("ble:AA:BB:CC:DD:EE:FF", id)
        assertTrue(isBleDeviceId(id))
        assertEquals(address, bleAddressFromId(id))
        assertFalse(isBleDeviceId("manufacturer|product|name|serial"))
    }
}
