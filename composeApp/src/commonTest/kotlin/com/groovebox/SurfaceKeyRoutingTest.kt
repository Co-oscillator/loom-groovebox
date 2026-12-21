package com.groovebox

import com.groovebox.midi.midiMessageLength
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SurfaceKeyRoutingTest {
    private fun newViewModel(): GrooveboxViewModel =
        GrooveboxViewModel(NativeLib(), CoroutineScope(Dispatchers.Unconfined))

    private fun GrooveboxViewModel.setTrack(
        engine: EngineType,
        tab: Int = 0,
        midiChannel: Int = 17
    ) {
        onStateChange(
            state.copy(
                selectedTab = tab,
                selectedTrackIndex = 0,
                tracks = state.tracks.mapIndexed { i, t ->
                    if (i == 0) t.copy(
                        engineType = engine,
                        midiInChannel = midiChannel,
                        isDisabled = false
                    ) else t
                }
            )
        )
    }

    @Test
    fun midiMessageLengthHandlesBatchedChannelMessagesAndRealtime() {
        val batch = byteArrayOf(
            0xAF.toByte(), 103, 127,          // raw key pressure (3)
            0x90.toByte(), 60, 100,          // mapped note-on (3)
            0xF8.toByte(),                    // clock (1)
            0xC0.toByte(), 5,                 // program change (2)
            0xF0.toByte(), 0x7D, 0x54, 0x01, 0x01, 0xF7.toByte() // SysEx
        )
        val lengths = mutableListOf<Int>()
        var offset = 0
        while (offset < batch.size) {
            val len = midiMessageLength(batch, offset)
            lengths += len
            offset += len
        }
        assertEquals(listOf(3, 3, 1, 2, 6), lengths)
        assertEquals(batch.size, offset)
    }

    @Test
    fun batchedRawKeyAndMappedNotePlayMelodicTrackOffSeq() {
        val vm = newViewModel()
        vm.setTrack(EngineType.SUBTRACTIVE, tab = 0)
        // One USB-MIDI transfer can carry the raw key edge and the mapped note together.
        vm.processMidiMessage(
            byteArrayOf(0xAF.toByte(), 103, 127, 0x90.toByte(), 60, 100),
            sourceDeviceId = "fm1"
        )
        assertEquals(1, vm.midiRouter.activeNoteCount(0))

        vm.processMidiMessage(
            byteArrayOf(0xAF.toByte(), 103, 0, 0x80.toByte(), 60, 0),
            sourceDeviceId = "fm1"
        )
        assertEquals(0, vm.midiRouter.activeNoteCount(0))
    }

    @Test
    fun seqScreenRawKeyTogglesDrumStepAndDoesNotPlayAVoice() {
        val vm = newViewModel()
        vm.setTrack(EngineType.FM_DRUM, tab = 2)
        // On the Seq screen white key 0 (F3) is step 0 of bank 0; mapped note must be dropped.
        vm.processMidiMessage(
            byteArrayOf(0xAF.toByte(), 96, 127, 0x90.toByte(), 60, 100),
            sourceDeviceId = "fm1"
        )
        assertEquals(0, vm.midiRouter.activeNoteCount(0))
        val drumSteps = vm.state.tracks[0].drumSteps
        assertTrue(drumSteps[vm.state.tracks[0].selectedFmDrumInstrument][0].active)
        assertTrue(drumSteps[vm.state.tracks[0].selectedFmDrumInstrument][0].notes.contains(60))

        // Second press toggles it back off, still without playing a voice.
        vm.processMidiMessage(
            byteArrayOf(0xAF.toByte(), 96, 0, 0xAF.toByte(), 96, 127, 0x90.toByte(), 60, 100),
            sourceDeviceId = "fm1"
        )
        assertFalse(vm.state.tracks[0].drumSteps[vm.state.tracks[0].selectedFmDrumInstrument][0].active)
        assertEquals(0, vm.midiRouter.activeNoteCount(0))
    }

    @Test
    fun drumTrackOffSeqUsesRawPadsAndSuppressesMappedDrumNotes() {
        val vm = newViewModel()
        vm.setTrack(EngineType.FM_DRUM, tab = 1)
        // Raw white key + its mapped note: mapped note is suppressed; raw key is the pad.
        vm.processMidiMessage(
            byteArrayOf(0xAF.toByte(), 96, 127, 0x90.toByte(), 36, 100),
            sourceDeviceId = "fm1"
        )
        assertEquals(0, vm.midiRouter.activeNoteCount(0))
        assertFalse(vm.state.tracks[0].drumSteps[0][0].active)
    }
}
