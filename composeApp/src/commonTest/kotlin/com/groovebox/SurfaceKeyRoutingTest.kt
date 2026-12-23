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
    fun arpButtonSelectsArpScreenAndKnobsEditArpeggiator() {
        val vm = newViewModel()
        vm.setTrack(EngineType.SUBTRACTIVE, tab = 0)
        // ARP button (CC 109) selects the pinned ARP screen; short release opens the popup too.
        vm.processMidiMessage(byteArrayOf(0xB0.toByte(), 109, 127), sourceDeviceId = "fm1")
        vm.processMidiMessage(byteArrayOf(0xB0.toByte(), 109, 0), sourceDeviceId = "fm1")
        assertEquals(com.groovebox.controlsurface.ControlSurfaceScreen.ARP, vm.controlSurface.lastScreen)

        // K1 (CC 22) cycles modes: OFF -> UP -> ... -> DIVERGE -> OFF.
        vm.processMidiMessage(byteArrayOf(0xBF.toByte(), 22, 68), sourceDeviceId = "fm1")
        assertEquals(ArpMode.UP, vm.state.tracks[0].arpConfig.mode)
        vm.processMidiMessage(byteArrayOf(0xBF.toByte(), 22, 64), sourceDeviceId = "fm1")
        assertEquals(ArpMode.OFF, vm.state.tracks[0].arpConfig.mode)
        vm.processMidiMessage(byteArrayOf(0xBF.toByte(), 22, 60), sourceDeviceId = "fm1")
        assertEquals(ArpMode.DIVERGE, vm.state.tracks[0].arpConfig.mode)

        // K2 (CC 23) toggles hold; K3 (CC 24) sets rate; K4 (CC 25) steps octaves.
        vm.processMidiMessage(byteArrayOf(0xBF.toByte(), 23, 68), sourceDeviceId = "fm1")
        assertTrue(vm.state.tracks[0].arpConfig.isLatched)
        vm.processMidiMessage(byteArrayOf(0xBF.toByte(), 23, 64), sourceDeviceId = "fm1")
        assertFalse(vm.state.tracks[0].arpConfig.isLatched)
        vm.processMidiMessage(byteArrayOf(0xBF.toByte(), 24, 127), sourceDeviceId = "fm1")
        assertEquals(8.0f, vm.state.tracks[0].arpConfig.arpRate)
        vm.processMidiMessage(byteArrayOf(0xBF.toByte(), 25, 68), sourceDeviceId = "fm1")
        vm.processMidiMessage(byteArrayOf(0xBF.toByte(), 25, 72), sourceDeviceId = "fm1")
        assertEquals(2, vm.state.tracks[0].arpConfig.octaves)
        vm.processMidiMessage(byteArrayOf(0xBF.toByte(), 25, 60), sourceDeviceId = "fm1")
        assertEquals(1, vm.state.tracks[0].arpConfig.octaves)
    }

    @Test
    fun sclTapSelectsScaleScreenAndKnobsEditRootAndScale() {
        val vm = newViewModel()
        vm.setTrack(EngineType.SUBTRACTIVE, tab = 0)
        // SCL tap arrives as CC 113 press/release.
        vm.processMidiMessage(byteArrayOf(0xB0.toByte(), 113, 127), sourceDeviceId = "fm1")
        vm.processMidiMessage(byteArrayOf(0xB0.toByte(), 113, 0), sourceDeviceId = "fm1")
        assertEquals(com.groovebox.controlsurface.ControlSurfaceScreen.SCALE, vm.controlSurface.lastScreen)

        val startRoot = vm.state.rootNote
        vm.processMidiMessage(byteArrayOf(0xBF.toByte(), 22, 68), sourceDeviceId = "fm1")
        assertEquals((startRoot % 12 + 1) % 12, vm.state.rootNote % 12)
        val startScale = vm.state.scaleType
        vm.processMidiMessage(byteArrayOf(0xBF.toByte(), 23, 68), sourceDeviceId = "fm1")
        assertEquals(ScaleType.values()[(startScale.ordinal + 1) % ScaleType.values().size], vm.state.scaleType)
        vm.processMidiMessage(byteArrayOf(0xBF.toByte(), 23, 64), sourceDeviceId = "fm1")
        assertEquals(startScale, vm.state.scaleType)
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
