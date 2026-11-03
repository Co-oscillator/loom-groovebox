package com.groovebox.midi

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MidiRouterFilterTest {
    @Test
    fun channelTenPadNotesAreNotGhostNotes() {
        // Donner StarryPad Mini default: channel 10, notes 40/54, velocity 64/79.
        // Channel 10 must not be filtered; only low velocity is a ghost heuristic.
        assertFalse(isLowVelocityUiGhostNote(note = 40, velocity = 64))
        assertFalse(isLowVelocityUiGhostNote(note = 54, velocity = 79))
    }

    @Test
    fun lowVelocityNotesInPadRangeAreGhostNotes() {
        assertTrue(isLowVelocityUiGhostNote(note = 40, velocity = 8))
        assertTrue(isLowVelocityUiGhostNote(note = 83, velocity = 1))
    }

    @Test
    fun notesOutsideThePadRangeAreNotGhostNotes() {
        assertFalse(isLowVelocityUiGhostNote(note = 23, velocity = 8))
        assertFalse(isLowVelocityUiGhostNote(note = 84, velocity = 8))
    }
}
