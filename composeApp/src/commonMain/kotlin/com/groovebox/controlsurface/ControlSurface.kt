package com.groovebox.controlsurface

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/** Which app screen the FM-1 surface is currently driving. */
enum class ControlSurfaceScreen { PARAM, FX }

/** How a mapped control is applied to Loom. */
enum class ControlSurfaceScope { TRACK, GLOBAL }

data class ControlSurfaceControl(
    val parameterId: Int,
    val label: String,
    val scope: ControlSurfaceScope = ControlSurfaceScope.TRACK,
    val eligible: Boolean = true
)

data class ControlSurfaceSection(
    val id: String,
    val title: String,
    val screen: ControlSurfaceScreen,
    val controls: List<ControlSurfaceControl>
)

/** Collects one visual box on a Param/FX screen. */
@Stable
class ControlSurfaceGroupBuilder(
    val id: String,
    val title: String,
    val voice: Boolean = false
) {
    val controls = mutableStateListOf<ControlSurfaceControl>()

    fun register(control: ControlSurfaceControl) {
        if (!control.eligible || control.parameterId < 0) return
        if (controls.any { it.parameterId == control.parameterId }) return
        controls.add(control)
    }

    fun unregister(control: ControlSurfaceControl) {
        controls.removeAll { it.parameterId == control.parameterId }
    }

    fun toSection(screen: ControlSurfaceScreen): ControlSurfaceSection? =
        if (controls.isEmpty()) null
        else ControlSurfaceSection(id, title, screen, controls.toList())
}

/** Collects the visual boxes in composition order for one screen. */
@Stable
class ControlSurfaceScreenBuilder(
    val screen: ControlSurfaceScreen,
    val scopeKey: String = ""
) {
    val groups = mutableStateListOf<ControlSurfaceGroupBuilder>()
    private val usedIds = mutableSetOf<String>()

    fun newGroup(title: String, voice: Boolean = false): ControlSurfaceGroupBuilder {
        val scope = if (scopeKey.isBlank()) "" else "$scopeKey:"
        val base = "${screen.name}:$scope${title.uppercase().replace(' ', '_')}"
        var id = base
        var suffix = 1
        while (id in usedIds) {
            suffix++
            id = "$base#$suffix"
        }
        usedIds.add(id)
        return ControlSurfaceGroupBuilder(id, title, voice)
    }

    fun addGroup(group: ControlSurfaceGroupBuilder) {
        if (!groups.contains(group)) {
            usedIds.add(group.id)
            groups.add(group)
        }
    }

    fun removeGroup(group: ControlSurfaceGroupBuilder) {
        groups.remove(group)
        usedIds.remove(group.id)
    }

    fun snapshot(): List<ControlSurfaceSection> =
        groups.sortedBy { if (it.voice) 0 else 1 }.mapNotNull { it.toSection(screen) }
}

/**
 * The runtime state for the FM-1 surface. MIDI CCs update this; the drawer and
 * the Param/FX highlights read it. Parameter application is delegated to the
 * ViewModel so this stays platform-independent.
 */
@Stable
class ControlSurfaceController {
    var sections by mutableStateOf<Map<ControlSurfaceScreen, List<ControlSurfaceSection>>>(emptyMap())
        private set
    private var activeIndices by mutableStateOf<Map<ControlSurfaceScreen, Int>>(emptyMap())

    var lastScreen by mutableStateOf(ControlSurfaceScreen.PARAM)
        private set
    var shift by mutableStateOf(false)
        private set
    var knobValues by mutableStateOf(List(8) { 64f })
        private set
    var lastKnobSlot by mutableStateOf<Int?>(null)
        private set
    var lastButton by mutableStateOf<Int?>(null)
        private set
    var arpPopupRequest by mutableStateOf(0)
        private set

    fun requestArpPopup() {
        arpPopupRequest++
    }

    var learnActive by mutableStateOf(false)
        private set
    var pendingSlot by mutableStateOf<Int?>(null)
        private set

    /** sectionId:slot -> explicit MIDI-learn override */
    var overrides by mutableStateOf<Map<String, ControlSurfaceControl>>(emptyMap())
        private set

    /** Called by the ViewModel with normalized 0..1 value. */
    var applyValue: ((ControlSurfaceControl, Float) -> Unit)? = null

    /** Called on button CC press/release (index 0..10, down). */
    var onButton: ((Int, Boolean) -> Unit)? = null

    /** Called when the FM-1 SELECT encoder steps tracks (CC 30, value - 64). */
    var onTrackStep: ((Int) -> Unit)? = null

    private val buttonsDown = mutableSetOf<Int>()

    fun publish(screen: ControlSurfaceScreen, list: List<ControlSurfaceSection>) {
        val clean = list.filter { it.controls.isNotEmpty() }
        if (sections[screen] == clean) return
        sections = sections + (screen to clean)
        val max = (clean.size - 1).coerceAtLeast(0)
        activeIndices = activeIndices + (screen to (activeIndex(screen).coerceIn(0, max)))
    }

    fun noteTab(tab: Int) {
        when (tab) {
            1 -> lastScreen = ControlSurfaceScreen.PARAM
            3 -> lastScreen = ControlSurfaceScreen.FX
        }
    }

    fun screenForTab(tab: Int): ControlSurfaceScreen = when (tab) {
        1 -> ControlSurfaceScreen.PARAM
        3 -> ControlSurfaceScreen.FX
        else -> lastScreen
    }

    fun activeIndex(screen: ControlSurfaceScreen): Int =
        activeIndices[screen] ?: 0

    fun activeSection(screen: ControlSurfaceScreen = lastScreen): ControlSurfaceSection? {
        val list = sections[screen].orEmpty()
        if (list.isEmpty()) return null
        return list[activeIndex(screen).coerceIn(0, list.lastIndex)]
    }

    fun sectionCount(screen: ControlSurfaceScreen = lastScreen): Int =
        sections[screen]?.size ?: 0

    fun targetForSlot(
        screen: ControlSurfaceScreen,
        slot: Int
    ): ControlSurfaceControl? {
        val section = activeSection(screen) ?: return null
        if (slot !in 0..7) return null
        return overrides[overrideKey(section, slot)] ?: section.controls.getOrNull(slot)
    }

    /** Slot (0..7) currently bound to this parameter on the screen, if any. */
    fun slotForParameter(
        screen: ControlSurfaceScreen,
        parameterId: Int
    ): Int? {
        for (slot in 0..7) {
            if (targetForSlot(screen, slot)?.parameterId == parameterId) return slot
        }
        return null
    }

    fun slotLabel(slot: Int): String = when (slot) {
        in 0..3 -> "K${slot + 1}"
        in 4..7 -> "K${slot - 3}S"
        else -> ""
    }

    fun beginLearn() {
        learnActive = true
        pendingSlot = null
    }

    fun cancelLearn() {
        learnActive = false
        pendingSlot = null
    }

    /** A knob is wiggled while learn is active: select the slot, don't apply. */
    fun noteLearnKnob(slot: Int) {
        if (learnActive) pendingSlot = slot
    }

    /** A parameter is tapped after a knob was selected. */
    fun learnTarget(parameterId: Int, label: String, scope: ControlSurfaceScope): Boolean {
        val slot = pendingSlot ?: return false
        val section = activeSection(lastScreen) ?: return false
        overrides = overrides + (
            overrideKey(section, slot) to
                ControlSurfaceControl(parameterId, label, scope)
            )
        learnActive = false
        pendingSlot = null
        return true
    }

    /**
     * Fast predicate safe to call on any MIDI thread without reading Compose state.
     */
    fun isControlSurfaceMidi(data: ByteArray): Boolean {
        if (data.size < 3) return false
        val status = data[0].toInt() and 0xFF
        if ((status and 0xF0) != 0xB0) return false
        val cc = data[1].toInt() and 0x7F
        return cc in 22..30 || cc in 102..112
    }

    /**
     * Returns true when this message was an FM-1 surface CC and should not go
     * through the normal MIDI learn / CC routing.
     */
    fun handleMidi(data: ByteArray, tab: Int): Boolean {
        if (data.size < 3) return false
        val status = data[0].toInt() and 0xFF
        if (status and 0xF0 != 0xB0) return false
        val cc = data[1].toInt() and 0x7F
        val value = data[2].toInt() and 0x7F
        return handleCC(cc, value, tab)
    }

    fun handleCC(cc: Int, value: Int, tab: Int): Boolean {
        when (cc) {
            in 22..25 -> {
                noteTab(tab)
                knob(cc - 22, value, shiftHeld = false)
                return true
            }
            in 26..29 -> {
                noteTab(tab)
                knob(cc - 26 + 4, value, shiftHeld = true)
                return true
            }
            30 -> {
                onTrackStep?.invoke(value - 64)
                return true
            }
            in 102..112 -> {
                val index = cc - 102
                val isDown = value > 0
                val wasDown = buttonsDown.contains(index)
                lastButton = index
                if (isDown && !wasDown) {
                    buttonsDown.add(index)
                    onButton?.invoke(index, true)
                } else if (!isDown && wasDown) {
                    buttonsDown.remove(index)
                    onButton?.invoke(index, false)
                }
                return true
            }
        }
        return false
    }

    private fun knob(slot: Int, value: Int, shiftHeld: Boolean) {
        shift = shiftHeld
        knobValues = knobValues.toMutableList().also { it[slot] = value.toFloat() }
        lastKnobSlot = slot
        if (learnActive) {
            noteLearnKnob(slot)
            return
        }
        val target = targetForSlot(lastScreen, slot) ?: return
        applyValue?.invoke(target, value / 127f)
    }

    fun stepBank(delta: Int, tab: Int) {
        val screen = screenForTab(tab)
        val list = sections[screen].orEmpty()
        if (list.isEmpty()) return
        lastScreen = screen
        val next = (activeIndex(screen) + delta).mod(list.size)
        activeIndices = activeIndices + (screen to next)
    }

    private fun overrideKey(section: ControlSurfaceSection, slot: Int): String =
        "${section.id}:$slot"
}

val LocalControlSurfaceController = compositionLocalOf<ControlSurfaceController?> { null }
val LocalControlSurfaceScreen = compositionLocalOf<ControlSurfaceScreenBuilder?> { null }
val LocalControlSurfaceGroup = compositionLocalOf<ControlSurfaceGroupBuilder?> { null }

/**
 * Wraps one visual UI box (CompactParameterBox, ParameterGroup, Pedal) or one
 * instrument voice (oscillator, FM operator, drum voice) and registers its
 * knobs in display order for the FM-1 surface. Voice groups sort ahead of
 * global boxes so the default knob banks walk the instrument's voices first.
 */
@Composable
fun ControlSurfaceGroup(title: String, voice: Boolean = false, content: @Composable () -> Unit) {
    val screen = LocalControlSurfaceScreen.current
    if (screen == null) {
        content()
        return
    }
    val group = remember(screen, title) { screen.newGroup(title, voice) }
    CompositionLocalProvider(LocalControlSurfaceGroup provides group) {
        content()
    }
    DisposableEffect(screen, group) {
        screen.addGroup(group)
        onDispose { screen.removeGroup(group) }
    }
}
