package com.groovebox.midi

import com.groovebox.GrooveboxState
import com.groovebox.NativeLib
import com.groovebox.TrackState
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MidiParserAndPresetSafetyTest {
    private fun disabledTrackState(disabled: Boolean): GrooveboxState {
        val base = GrooveboxState()
        val updatedTracks = base.tracks.mapIndexed { idx, track ->
            if (idx == 0) track.copy(isDisabled = disabled) else track
        }
        return base.copy(tracks = updatedTracks, selectedTrackIndex = 0)
    }

    @Test
    fun disabledTrackIgnoresNoteOnStillReleasesHeldNoteAndCc120ClearsActiveNotes() {
        val nativeLib = NativeLib()
        val emitted = mutableListOf<MidiCommand>()
        val router = MidiRouter(nativeLib) { emitted += it }

        // 1. Disabled track ignores Note On (outside low-velocity ghost heuristic)
        val disabledState = disabledTrackState(disabled = true)
        router.processMidiMessage(byteArrayOf(0x90.toByte(), 60, 100), disabledState, null)
        assertEquals(0, router.activeNoteCount(0))
        assertTrue(emitted.none { it is MidiCommand.NoteTriggered })

        // 2. Enabled track accepts Note On; disabling track afterward still releases on Note Off
        val enabledState = disabledTrackState(disabled = false)
        router.processMidiMessage(byteArrayOf(0x90.toByte(), 60, 100), enabledState, null)
        assertEquals(1, router.activeNoteCount(0))
        assertTrue(emitted.any { it is MidiCommand.NoteTriggered && it.note == 60 && it.velocity == 100 })

        router.processMidiMessage(byteArrayOf(0x80.toByte(), 60, 0), disabledState, null)
        assertEquals(0, router.activeNoteCount(0))
        assertTrue(emitted.any { it is MidiCommand.NoteTriggered && it.note == 60 && it.velocity == 0 })

        // 3. CC 120 panic clears tracked active notes
        router.processMidiMessage(byteArrayOf(0x90.toByte(), 64, 110), enabledState, null)
        assertEquals(1, router.activeNoteCount(0))
        router.processMidiMessage(byteArrayOf(0xB0.toByte(), 120, 0), enabledState, null)
        assertEquals(0, router.activeNoteCount(0))
    }

    @Test
    fun midiParserRejectsMalformedOrSmpteStreamsWithoutThrowing() {
        val track = TrackState(id = 0)

        // Empty & too-short inputs
        assertNull(MidiParser.parseMidiToTrackState(ByteArrayInputStream(ByteArray(0)), track))
        assertNull(MidiParser.parseMidiToTrackState(ByteArrayInputStream(byteArrayOf(1, 2, 3)), track))

        // Bad magic header
        assertNull(MidiParser.parseMidiToTrackState(ByteArrayInputStream("NOTMIDI12345678".toByteArray()), track))

        // SMPTE division (bit 15 set: 0x8000)
        val smpte = byteArrayOf(
            'M'.code.toByte(), 'T'.code.toByte(), 'h'.code.toByte(), 'd'.code.toByte(),
            0, 0, 0, 6,
            0, 0,
            0, 1,
            0x80.toByte(), 0x1E
        )
        assertNull(MidiParser.parseMidiToTrackState(ByteArrayInputStream(smpte), track))

        // Negative trackLen (MSB set -> signed negative 32-bit)
        val negTrack = byteArrayOf(
            'M'.code.toByte(), 'T'.code.toByte(), 'h'.code.toByte(), 'd'.code.toByte(),
            0, 0, 0, 6,
            0, 0, 0, 1, 0x01, 0xE0.toByte(), // PPQN 480
            'M'.code.toByte(), 'T'.code.toByte(), 'r'.code.toByte(), 'k'.code.toByte(),
            0x80.toByte(), 0, 0, 1,
            0x00, 0x90.toByte(), 60, 100
        )
        assertNull(MidiParser.parseMidiToTrackState(ByteArrayInputStream(negTrack), track))

        // Truncated Meta / SysEx inside an MTrk with a Note On must not throw
        val truncatedMeta = byteArrayOf(
            'M'.code.toByte(), 'T'.code.toByte(), 'h'.code.toByte(), 'd'.code.toByte(),
            0, 0, 0, 6,
            0, 0, 0, 1, 0x01, 0xE0.toByte(),
            'M'.code.toByte(), 'T'.code.toByte(), 'r'.code.toByte(), 'k'.code.toByte(),
            0, 0, 0, 10,
            0x00, 0xFF.toByte(), 0x51, 0x7F, // claims 127 bytes of meta payload, truncated immediately
            0x00, 0x90.toByte(), 60, 100, 0x00, 0x00
        )
        // Either returns null cleanly or stops safely without throwing
        MidiParser.parseMidiToTrackState(ByteArrayInputStream(truncatedMeta), track)
    }

    @Test
    fun midiParserParsesValidMinimalSmfNote() {
        val trackEvents = byteArrayOf(
            0x00, 0x90.toByte(), 60, 100, // delta 0: Note On C4 vel 100
            0x78, 0x80.toByte(), 60, 0,   // delta 120 ticks (1/4 beat = 1 step at 480 PPQN): Note Off C4
            0x00, 0xFF.toByte(), 0x2F, 0x00 // End of Track
        )
        val out = ByteArrayOutputStream().apply {
            write("MThd".toByteArray())
            write(byteArrayOf(0, 0, 0, 6, 0, 0, 0, 1, 0x01, 0xE0.toByte())) // format 0, 1 track, 480 PPQN
            write("MTrk".toByteArray())
            write(byteArrayOf(0, 0, 0, trackEvents.size.toByte()))
            write(trackEvents)
        }
        val parsed = MidiParser.parseMidiToTrackState(ByteArrayInputStream(out.toByteArray()), TrackState(id = 0))
        assertNotNull(parsed)
        assertTrue(parsed.steps[0].active)
        assertFalse(parsed.steps[0].notes.isEmpty())
        assertEquals(listOf(60), parsed.steps[0].notes)
    }
}
