package com.groovebox.controlsurface

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ControlSurfaceControllerTest {
    private fun section(id: String, title: String, ids: List<Int>): ControlSurfaceSection =
        ControlSurfaceSection(
            id = id,
            title = title,
            screen = ControlSurfaceScreen.PARAM,
            controls = ids.map { ControlSurfaceControl(it, "P$it") }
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
    fun bankScrollMovesToTheNextUiBox() {
        val controller = ControlSurfaceController()
        controller.publish(
            ControlSurfaceScreen.PARAM,
            listOf(
                section("s1", "FILTER", listOf(1, 2, 3, 4)),
                section("s2", "OSC 1", listOf(10, 11, 12, 13))
            )
        )

        controller.handleCC(30, 64, tab = 1)
        assertEquals(1, controller.activeIndex(ControlSurfaceScreen.PARAM))
        assertEquals("OSC 1", controller.activeSection(ControlSurfaceScreen.PARAM)?.title)

        controller.stepBank(-1, tab = 1)
        assertEquals("FILTER", controller.activeSection(ControlSurfaceScreen.PARAM)?.title)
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
        assertTrue(controller.handleCC(102, 127, tab = 1))
        assertTrue(controller.handleCC(112, 127, tab = 1))
        assertTrue(controller.handleCC(113, 127, tab = 1))
        assertTrue(controller.handleCC(114, 127, tab = 1))
        assertFalse(controller.handleCC(74, 10, tab = 1))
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
    fun octaveButtonsMapToPreviousAndNextTrackIndices() {
        val controller = ControlSurfaceController()
        val events = mutableListOf<Pair<Int, Boolean>>()
        controller.onButton = { index, down -> events += index to down }

        controller.handleCC(113, 127, tab = 1)
        controller.handleCC(113, 0, tab = 1)
        controller.handleCC(114, 127, tab = 1)
        controller.handleCC(114, 0, tab = 1)

        assertEquals(listOf(11 to true, 11 to false, 12 to true, 12 to false), events)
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
    fun isControlSurfaceMidiMatchesSurfaceCcsOnly() {
        val controller = ControlSurfaceController()
        assertTrue(controller.isControlSurfaceMidi(byteArrayOf(0xB0.toByte(), 22, 64)))
        assertTrue(controller.isControlSurfaceMidi(byteArrayOf(0xB3.toByte(), 30, 127)))
        assertTrue(controller.isControlSurfaceMidi(byteArrayOf(0xB0.toByte(), 109, 127)))
        assertTrue(controller.isControlSurfaceMidi(byteArrayOf(0xB0.toByte(), 113, 127)))
        assertTrue(controller.isControlSurfaceMidi(byteArrayOf(0xB0.toByte(), 114, 127)))
        assertFalse(controller.isControlSurfaceMidi(byteArrayOf(0xB0.toByte(), 74, 64)))
        assertFalse(controller.isControlSurfaceMidi(byteArrayOf(0x90.toByte(), 22, 100)))
        assertFalse(controller.isControlSurfaceMidi(byteArrayOf(0xB0.toByte(), 22)))
    }
}
