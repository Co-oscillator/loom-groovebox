package com.groovebox.controlsurface

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ControlSurfaceControllerTest {
    private fun section(
        id: String,
        title: String,
        ids: List<Int>,
        screen: ControlSurfaceScreen = ControlSurfaceScreen.PARAM,
        voice: Boolean = false
    ): ControlSurfaceSection =
        ControlSurfaceSection(
            id = id,
            title = title,
            screen = screen,
            controls = ids.map { ControlSurfaceControl(it, "P$it") },
            voice = voice
        )

    @Test
    fun knobCcDrivesTheActiveUiBox() {
        val controller = ControlSurfaceController()
        val applied = mutableListOf<Pair<Int, Float>>()
        controller.applyValue = { target, value -> applied += target.parameterId to value }
        controller.publish(
            ControlSurfaceScreen.PARAM,
            listOf(
                section("s1", "FILTER", listOf(1, 2, 3, 4, 5, 6, 7, 8)),
                section("s2", "OSC 1", listOf(10, 11, 12, 13, 14))
            )
        )

        assertTrue(controller.handleCC(22, 64, tab = 1))
        assertEquals(1, applied.last().first)
        assertEquals(64f / 127f, applied.last().second)

        assertTrue(controller.handleCC(26, 127, tab = 1))       // K1 + SCL -> slot 4
        assertEquals(5, applied.last().first)
        assertEquals(1f, applied.last().second)
    }

    @Test
    fun algoCcStepsTracksRelativeToCentre() {
        val controller = ControlSurfaceController()
        val steps = mutableListOf<Int>()
        controller.onTrackStep = { steps += it }

        assertTrue(controller.handleCC(30, 65, tab = 1))
        assertTrue(controller.handleCC(30, 63, tab = 1))
        assertTrue(controller.handleCC(30, 68, tab = 1))
        assertTrue(controller.handleCC(30, 64, tab = 1))
        assertEquals(listOf(1, -1, 4, 0), steps)
    }

    @Test
    fun selectCcStepsTheActiveBankAndNotifies() {
        val controller = ControlSurfaceController()
        val changes = mutableListOf<Pair<ControlSurfaceScreen, String?>>()
        controller.onBankChanged = { screen, _, section -> changes += screen to section?.title }
        controller.publish(
            ControlSurfaceScreen.PARAM,
            listOf(
                section("s1", "FILTER", listOf(1, 2, 3, 4)),
                section("s2", "OSC 1", listOf(10, 11, 12, 13))
            )
        )

        assertTrue(controller.handleCC(31, 65, tab = 1))
        assertEquals(1, controller.activeIndex(ControlSurfaceScreen.PARAM))
        assertEquals("OSC 1", controller.activeSection(ControlSurfaceScreen.PARAM)?.title)
        assertTrue(controller.handleCC(31, 63, tab = 1))
        assertEquals("FILTER", controller.activeSection(ControlSurfaceScreen.PARAM)?.title)
        assertTrue(controller.handleCC(31, 64, tab = 1))
        assertEquals<List<Pair<ControlSurfaceScreen, String?>>>(listOf(
            ControlSurfaceScreen.PARAM to "OSC 1",
            ControlSurfaceScreen.PARAM to "FILTER"
        ), changes)
    }

    @Test
    fun presetCcStepsTheSeqBankRelativeToCentre() {
        val controller = ControlSurfaceController()
        val steps = mutableListOf<Int>()
        controller.onStepBankStep = { steps += it }

        assertTrue(controller.handleCC(32, 65, tab = 2, sourceDeviceId = "fm1"))
        assertTrue(controller.handleCC(32, 62, tab = 2))
        assertTrue(controller.handleCC(32, 64, tab = 2))
        assertEquals(listOf(1, -2), steps)
        assertTrue(controller.isSurfaceSource("fm1"))
        assertTrue(controller.isSurfaceSource(null).not())
    }

    @Test
    fun lfoCcStepsBetweenLfoBanksAndTargetsTheirControls() {
        val controller = ControlSurfaceController()
        val applied = mutableListOf<Int>()
        controller.applyValue = { target, _ -> applied += target.parameterId }
        controller.publish(
            ControlSurfaceScreen.LFO,
            (0 until 6).map { index ->
                section(
                    id = "lfo$index",
                    title = "LFO ${index + 1}",
                    ids = (0..3).map { ControlSurfaceIds.lfo(index, it) },
                    screen = ControlSurfaceScreen.LFO
                )
            }
        )
        controller.noteTab(4)
        assertEquals(ControlSurfaceScreen.LFO, controller.lastScreen)
        assertEquals(ControlSurfaceIds.lfo(0, 0), controller.targetForSlot(ControlSurfaceScreen.LFO, 0)?.parameterId)

        assertTrue(controller.handleCC(31, 65, tab = 4))
        assertEquals(1, controller.activeIndex(ControlSurfaceScreen.LFO))
        assertTrue(controller.handleCC(22, 100, tab = 4))
        assertEquals(ControlSurfaceIds.lfo(1, ControlSurfaceIds.LFO_RATE), applied.last())

        assertTrue(controller.handleCC(25, 60, tab = 4))
        assertEquals(ControlSurfaceIds.lfoSync(1), applied.last())
        assertEquals(-1, controller.lastKnobDirection)
        assertTrue(controller.handleCC(25, 64, tab = 4))
        assertEquals(1, controller.lastKnobDirection)
        assertTrue(controller.handleCC(25, 64, tab = 4))
        assertEquals(0, controller.lastKnobDirection)
    }

    @Test
    fun bankButtonsStillMoveBetweenUiBoxes() {
        val controller = ControlSurfaceController()
        controller.publish(
            ControlSurfaceScreen.PARAM,
            listOf(
                section("s1", "FILTER", listOf(1, 2, 3, 4)),
                section("s2", "OSC 1", listOf(10, 11, 12, 13))
            )
        )

        controller.stepBank(1, tab = 1)
        assertEquals(1, controller.activeIndex(ControlSurfaceScreen.PARAM))
        assertEquals("OSC 1", controller.activeSection(ControlSurfaceScreen.PARAM)?.title)

        controller.stepBank(-1, tab = 1)
        assertEquals("FILTER", controller.activeSection(ControlSurfaceScreen.PARAM)?.title)
    }

    @Test
    fun rawKeysMapStepsAndDrumVoicesByScreen() {
        // White/black key indices on the FM-1 keyboard (F3 = 0): white 0 is index 0, white 1 index 2, etc.
        val white0 = 0
        val white1 = 2
        val black1 = 1

        // Seq screen (tab 2): white keys toggle steps on every track, including drum tracks.
        assertEquals(
            ControlSurfaceRawKeyAction.TOGGLE_STEP,
            controlSurfaceRawKeyAction(tab = 2, drumVoices = 0, keyIndex = white0)
        )
        assertEquals(
            ControlSurfaceRawKeyAction.TOGGLE_STEP,
            controlSurfaceRawKeyAction(tab = 2, drumVoices = 8, keyIndex = white1)
        )
        // On drum tracks in Seq, the first black keys still select sub-tracks, but never play voices.
        assertEquals(
            ControlSurfaceRawKeyAction.SELECT_DRUM_VOICE_BANK,
            controlSurfaceRawKeyAction(tab = 2, drumVoices = 8, keyIndex = black1)
        )
        assertEquals(
            ControlSurfaceRawKeyAction.NONE,
            controlSurfaceRawKeyAction(tab = 2, drumVoices = 0, keyIndex = black1)
        )
        // Outside Seq, melodic tracks use mapped notes (raw edges do nothing).
        assertEquals(
            ControlSurfaceRawKeyAction.NONE,
            controlSurfaceRawKeyAction(tab = 0, drumVoices = 0, keyIndex = white0)
        )
        // Outside Seq, drum tracks keep their voice-pad / sub-track selector mapping.
        assertEquals(
            ControlSurfaceRawKeyAction.PLAY_DRUM_VOICE,
            controlSurfaceRawKeyAction(tab = 1, drumVoices = 8, keyIndex = white0)
        )
        assertEquals(
            ControlSurfaceRawKeyAction.SELECT_DRUM_VOICE_BANK,
            controlSurfaceRawKeyAction(tab = 1, drumVoices = 8, keyIndex = black1)
        )
        assertEquals(
            ControlSurfaceRawKeyAction.NONE,
            controlSurfaceRawKeyAction(tab = 1, drumVoices = 0, keyIndex = white0)
        )
        assertFalse(fm1KeyIsBlack(white0))
        assertTrue(fm1KeyIsBlack(black1))
    }

    @Test
    fun learnSelectsAKnobThenBindsTheTappedParameter() {
        val controller = ControlSurfaceController()
        controller.publish(
            ControlSurfaceScreen.PARAM,
            listOf(section("s1", "FILTER", listOf(1, 2, 3, 4)))
        )
        controller.beginLearn()

        controller.handleCC(23, 64, tab = 1)                    // wiggle K2
        assertEquals(1, controller.pendingSlot)
        assertTrue(controller.learnTarget(999, "Custom", ControlSurfaceScope.TRACK))
        assertFalse(controller.learnActive)

        assertEquals(999, controller.targetForSlot(ControlSurfaceScreen.PARAM, 1)?.parameterId)
        assertEquals(1, controller.targetForSlot(ControlSurfaceScreen.PARAM, 0)?.parameterId)
    }

    @Test
    fun controlSurfaceCcsAreConsumedAndOtherCcsAreNot() {
        val controller = ControlSurfaceController()
        assertTrue(controller.handleCC(22, 10, tab = 1))
        assertTrue(controller.handleCC(30, 10, tab = 1))
        assertTrue(controller.handleCC(31, 10, tab = 1))
        assertTrue(controller.handleCC(32, 10, tab = 1))
        assertTrue(controller.handleCC(102, 127, tab = 1))
        assertTrue(controller.handleCC(112, 127, tab = 1))
        assertFalse(controller.handleCC(113, 127, tab = 1))
        assertFalse(controller.handleCC(114, 127, tab = 1))
        assertFalse(controller.handleCC(74, 10, tab = 1))
    }

    @Test
    fun rawKeyEventsMapPhysicalKeysAndAreConsumed() {
        val controller = ControlSurfaceController()
        val keys = mutableListOf<Pair<Int, Boolean>>()
        controller.onRawKey = { key, down -> keys += key to down }

        assertTrue(controller.isControlSurfaceMidi(byteArrayOf(0xAF.toByte(), 96, 127)))
        assertTrue(controller.isRawKeyEvent(byteArrayOf(0xAF.toByte(), 122, 0)))
        assertFalse(controller.isRawKeyEvent(byteArrayOf(0xAF.toByte(), 95, 127)))
        assertFalse(controller.isRawKeyEvent(byteArrayOf(0xAF.toByte(), 123, 127)))
        assertFalse(controller.isRawKeyEvent(byteArrayOf(0xAE.toByte(), 96, 127)))
        assertFalse(controller.isControlSurfaceMidi(byteArrayOf(0xAF.toByte(), 95, 127)))

        assertTrue(controller.handleMidi(byteArrayOf(0xAF.toByte(), 96, 127), tab = 2, sourceDeviceId = "fm1"))
        assertTrue(controller.handleMidi(byteArrayOf(0xAF.toByte(), 122, 0), tab = 2, sourceDeviceId = "fm1"))
        assertTrue(controller.handleMidi(byteArrayOf(0xAF.toByte(), 122, 1), tab = 2, sourceDeviceId = "fm1"))
        assertFalse(controller.handleMidi(byteArrayOf(0xAF.toByte(), 123, 127), tab = 2, sourceDeviceId = "fm1"))
        assertFalse(controller.handleMidi(byteArrayOf(0x90.toByte(), 60, 100), tab = 2, sourceDeviceId = "fm1"))
        assertEquals(listOf(0 to true, 26 to false, 26 to true), keys)
        assertTrue(controller.isSurfaceSource("fm1"))
    }

    @Test
    fun controlSurfaceScreenFollowsAndroidTabs() {
        val controller = ControlSurfaceController()
        assertEquals(ControlSurfaceScreen.PARAM, controller.screenForTab(1))
        assertEquals(ControlSurfaceScreen.SEQ, controller.screenForTab(2))
        assertEquals(ControlSurfaceScreen.FX, controller.screenForTab(3))
        assertEquals(ControlSurfaceScreen.LFO, controller.screenForTab(4))
        controller.noteTab(2)
        assertEquals(ControlSurfaceScreen.SEQ, controller.lastScreen)
        controller.noteTab(4)
        assertEquals(ControlSurfaceScreen.LFO, controller.lastScreen)
        controller.noteTab(1)
        assertEquals(ControlSurfaceScreen.PARAM, controller.lastScreen)
    }

    @Test
    fun sectionIdsStayStableWhenTheScreenIsRebuilt() {
        val first = ControlSurfaceScreenBuilder(ControlSurfaceScreen.PARAM, scopeKey = "SUBTRACTIVE")
        first.newGroup("FILTER")
        first.newGroup("FILTER")
        first.newGroup("AMP ENV")

        val second = ControlSurfaceScreenBuilder(ControlSurfaceScreen.PARAM, scopeKey = "SUBTRACTIVE")
        second.newGroup("FILTER")
        second.newGroup("FILTER")
        second.newGroup("AMP ENV")

        assertEquals(first.groups.map { it.id }, second.groups.map { it.id })
    }

    @Test
    fun sectionIdsAreScopedPerEngine() {
        val subtractive = ControlSurfaceScreenBuilder(ControlSurfaceScreen.PARAM, scopeKey = "SUBTRACTIVE")
        val wavetable = ControlSurfaceScreenBuilder(ControlSurfaceScreen.PARAM, scopeKey = "WAVETABLE")

        assertTrue(subtractive.newGroup("FILTER").id != wavetable.newGroup("FILTER").id)
    }

    @Test
    fun buttonRepeatsOnlyFireOnEdges() {
        val controller = ControlSurfaceController()
        val events = mutableListOf<Pair<Int, Boolean>>()
        controller.onButton = { index, down -> events += index to down }

        controller.handleCC(109, 127, tab = 1)
        controller.handleCC(109, 127, tab = 1)
        controller.handleCC(109, 0, tab = 1)
        controller.handleCC(109, 0, tab = 1)

        assertEquals(listOf(7 to true, 7 to false), events)
    }

    @Test
    fun removeGroupFreesIdForReuse() {
        val builder = ControlSurfaceScreenBuilder(ControlSurfaceScreen.PARAM, scopeKey = "SUBTRACTIVE")
        val first = builder.newGroup("FILTER")
        builder.addGroup(first)
        val duplicate = builder.newGroup("FILTER")
        builder.addGroup(duplicate)
        assertEquals("PARAM:SUBTRACTIVE:FILTER", first.id)
        assertEquals("PARAM:SUBTRACTIVE:FILTER#2", duplicate.id)

        builder.removeGroup(first)
        val reused = builder.newGroup("FILTER")
        assertEquals("PARAM:SUBTRACTIVE:FILTER", reused.id)
    }

    @Test
    fun isControlSurfaceMidiMatchesSurfaceCcsAndRawKeysOnly() {
        val controller = ControlSurfaceController()
        assertTrue(controller.isControlSurfaceMidi(byteArrayOf(0xB0.toByte(), 22, 64)))
        assertTrue(controller.isControlSurfaceMidi(byteArrayOf(0xB3.toByte(), 30, 127)))
        assertTrue(controller.isControlSurfaceMidi(byteArrayOf(0xB0.toByte(), 31, 64)))
        assertTrue(controller.isControlSurfaceMidi(byteArrayOf(0xB0.toByte(), 32, 64)))
        assertTrue(controller.isControlSurfaceMidi(byteArrayOf(0xB0.toByte(), 109, 127)))
        assertTrue(controller.isControlSurfaceMidi(byteArrayOf(0xAF.toByte(), 96, 127)))
        assertTrue(controller.isControlSurfaceMidi(byteArrayOf(0xAF.toByte(), 122, 0)))
        assertFalse(controller.isControlSurfaceMidi(byteArrayOf(0xAF.toByte(), 95, 127)))
        assertFalse(controller.isControlSurfaceMidi(byteArrayOf(0xAF.toByte(), 123, 127)))
        assertFalse(controller.isControlSurfaceMidi(byteArrayOf(0xB0.toByte(), 113, 127)))
        assertFalse(controller.isControlSurfaceMidi(byteArrayOf(0xB0.toByte(), 114, 127)))
        assertFalse(controller.isControlSurfaceMidi(byteArrayOf(0xB0.toByte(), 74, 64)))
        assertFalse(controller.isControlSurfaceMidi(byteArrayOf(0x90.toByte(), 22, 100)))
        assertFalse(controller.isControlSurfaceMidi(byteArrayOf(0xB0.toByte(), 22)))
    }

    @Test
    fun fm1KeyLayoutMatchesTheFirmwareTables() {
        val white = (0 until ControlSurfaceIds.RAW_KEY_COUNT).filter { !fm1KeyIsBlack(it) }
        val black = (0 until ControlSurfaceIds.RAW_KEY_COUNT).filter { fm1KeyIsBlack(it) }
        assertEquals(16, white.size)
        assertEquals(11, black.size)
        assertEquals((0..15).toList(), white.map { fm1KeyPlace(it) })
        assertEquals((0..10).toList(), black.map { fm1KeyPlace(it) })
        assertFalse(fm1KeyIsBlack(0))                     // F3
        assertTrue(fm1KeyIsBlack(1))                      // F#3
        assertEquals(0, fm1KeyPlace(0))
        assertEquals(0, fm1KeyPlace(1))
        assertFalse(fm1KeyIsBlack(7))                     // C4, fifth white key from F3
        assertEquals(4, fm1KeyPlace(7))
        assertTrue(fm1KeyIsBlack(5))                      // A#3, third black key
        assertEquals(2, fm1KeyPlace(5))
        assertEquals(-1, fm1KeyPlace(-1))
        assertEquals(-1, fm1KeyPlace(ControlSurfaceIds.RAW_KEY_COUNT))
        assertFalse(fm1KeyIsBlack(-1))
        assertFalse(fm1KeyIsBlack(ControlSurfaceIds.RAW_KEY_COUNT))
    }

    @Test
    fun lfoAndSeqSyntheticIdsClassifyCleanly() {
        assertEquals(2300, ControlSurfaceIds.lfo(0, ControlSurfaceIds.LFO_RATE))
        assertEquals(2303, ControlSurfaceIds.lfoSync(0))
        assertEquals(2353, ControlSurfaceIds.lfoSync(5))
        assertTrue(ControlSurfaceIds.isLfoParameter(2300))
        assertTrue(ControlSurfaceIds.isLfoParameter(2303))
        assertTrue(ControlSurfaceIds.isLfoParameter(2353))
        assertFalse(ControlSurfaceIds.isLfoParameter(2304))
        assertFalse(ControlSurfaceIds.isLfoParameter(2299))
        assertFalse(ControlSurfaceIds.isLfoParameter(2360))
        assertEquals(5, ControlSurfaceIds.lfoIndex(2353))
        assertEquals(ControlSurfaceIds.LFO_SYNC, ControlSurfaceIds.lfoSlot(2353))
        assertTrue(ControlSurfaceIds.isSeqParameter(ControlSurfaceIds.SEQ_LENGTH))
        assertTrue(ControlSurfaceIds.isSeqParameter(ControlSurfaceIds.SEQ_PROBABILITY))
        assertFalse(ControlSurfaceIds.isSeqParameter(2399))
        assertFalse(ControlSurfaceIds.isSeqParameter(2404))
    }

    @Test
    fun groupOrdersControlsExplicitlyWhenRequested() {
        val builder = ControlSurfaceScreenBuilder(ControlSurfaceScreen.SEQ, scopeKey = "SEQ")
        val group = builder.newGroup("SEQ")
        group.register(ControlSurfaceControl(2402, "HUMAN", order = 2))
        group.register(ControlSurfaceControl(2403, "PROBABILITY", order = 3))
        group.register(ControlSurfaceControl(2400, "LENGTH", order = 0))
        group.register(ControlSurfaceControl(2401, "TRANSPOSE", order = 1))
        builder.addGroup(group)
        val section = builder.snapshot().single()
        assertEquals(listOf(2400, 2401, 2402, 2403), section.controls.map { it.parameterId })
    }

    @Test
    fun voiceBanksCanBeSelectedDirectlyAndCounted() {
        val controller = ControlSurfaceController()
        val selected = mutableListOf<String?>()
        controller.onBankChanged = { _, _, section -> selected += section?.title }
        controller.publish(
            ControlSurfaceScreen.PARAM,
            listOf(
                section("v1", "KICK", listOf(1, 2), voice = true),
                section("v2", "SNARE", listOf(11, 12), voice = true),
                section("global", "FILTER", listOf(21, 22))
            )
        )
        assertEquals(2, controller.voiceBankCount(tab = 1))
        assertTrue(controller.selectVoiceBank(1, tab = 1))
        assertEquals("SNARE", controller.activeSection(ControlSurfaceScreen.PARAM)?.title)
        assertFalse(controller.selectVoiceBank(2, tab = 1))
        assertFalse(controller.selectVoiceBank(-1, tab = 1))
        assertEquals<List<String?>>(listOf("SNARE"), selected)
    }
    @Test
    fun slotLabelsMatchTheAndroidKnobNames() {
        val controller = ControlSurfaceController()
        assertEquals(listOf("K1", "K2", "K3", "K4", "K1S", "K2S", "K3S", "K4S"),
            (0..7).map { controller.slotLabel(it) })
    }

    @Test
    fun voiceBanksComeFirstAndBankSelectWalksThem() {
        val builder = ControlSurfaceScreenBuilder(ControlSurfaceScreen.PARAM, scopeKey = "SUBTRACTIVE")
        val tune = builder.newGroup("TUNE")
        val osc2 = builder.newGroup("OSC 2", voice = true)
        val filter = builder.newGroup("FILTER")
        val osc1 = builder.newGroup("OSC 1", voice = true)
        listOf(tune, osc2, filter, osc1).forEach { group ->
            group.register(ControlSurfaceControl(100 + builder.groups.indexOf(group), "P"))
            builder.addGroup(group)
        }
        assertEquals(listOf("OSC 2", "OSC 1", "TUNE", "FILTER"),
            builder.snapshot().map { it.title })

        val controller = ControlSurfaceController()
        controller.publish(ControlSurfaceScreen.PARAM, builder.snapshot())
        assertEquals("OSC 2", controller.activeSection(ControlSurfaceScreen.PARAM)?.title)
        controller.stepBank(1, tab = 1)
        assertEquals("OSC 1", controller.activeSection(ControlSurfaceScreen.PARAM)?.title)
        controller.stepBank(1, tab = 1)
        assertEquals("TUNE", controller.activeSection(ControlSurfaceScreen.PARAM)?.title)
        controller.stepBank(1, tab = 1)
        assertEquals("FILTER", controller.activeSection(ControlSurfaceScreen.PARAM)?.title)
        controller.stepBank(1, tab = 1)
        assertEquals("OSC 2", controller.activeSection(ControlSurfaceScreen.PARAM)?.title)
    }
}
