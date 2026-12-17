package com.groovebox.utils

import com.groovebox.EngineType
import com.groovebox.GrooveboxState
import kotlin.test.Test
import kotlin.test.assertEquals

class PlayStripDefaultsTest {
    @Test
    fun everyEngineHasFourPlayScreenStripsAndKnobs() {
        EngineType.values().forEach { engine ->
            assertEquals(4, getDefaultStripAssignments(engine).size, "strips for $engine")
            assertEquals(4, getDefaultKnobAssignments(engine).size, "knobs for $engine")
        }
    }

    @Test
    fun sanitizeRestoresMissingMidiTrackStrips() {
        val base = GrooveboxState()
        val midiTracks = base.tracks.mapIndexed { i, t ->
            if (i == 7) t.copy(engineType = EngineType.MIDI) else t
        }
        val state = base.copy(
            tracks = midiTracks,
            selectedTrackIndex = 7,
            stripRoutings = emptyList(),
            knobRoutings = emptyList()
        )
        val sanitized = sanitizeGrooveboxState(state)
        assertEquals(4, sanitized.stripRoutings.size)
        assertEquals(4, sanitized.knobRoutings.size)
    }
}
