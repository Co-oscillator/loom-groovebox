package com.groovebox.midi

import kotlin.test.Test
import kotlin.test.assertEquals

class DesktopMidiIdTest {
    private val iacBase = "Bus 1|Apple Inc.|1.0|IAC Driver Bus 1"

    @Test
    fun iacInputAndOutputGetDistinctIds() {
        // Java Sound lists the IAC bus twice: output first, then input.
        val ports = listOf(
            DesktopMidiPort(iacBase, "Bus 1", canInput = false, canOutput = true),
            DesktopMidiPort(iacBase, "Bus 1", canInput = true, canOutput = false)
        )

        assertEquals(
            listOf(iacBase, "$iacBase|in"),
            assignDesktopMidiIds(ports)
        )
    }

    @Test
    fun duplicateInputsGetADirectionSuffix() {
        val ports = listOf(
            DesktopMidiPort("keys", "Keys", canInput = true, canOutput = false),
            DesktopMidiPort("keys", "Keys", canInput = true, canOutput = false)
        )

        assertEquals(listOf("keys", "keys|in"), assignDesktopMidiIds(ports))
    }

    @Test
    fun uniqueDeviceKeepsItsBaseId() {
        val ports = listOf(
            DesktopMidiPort("usb", "USB Keys", canInput = true, canOutput = true)
        )

        assertEquals(listOf("usb"), assignDesktopMidiIds(ports))
    }
}
