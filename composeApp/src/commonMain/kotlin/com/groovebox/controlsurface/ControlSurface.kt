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
enum class ControlSurfaceScreen { PARAM, SEQ, FX, LFO, ARP, SCALE }

/** How a mapped control is applied to Loom. */
enum class ControlSurfaceScope { TRACK, GLOBAL }

/** Synthetic control IDs used by the Seq and LFO screens (not native track params). */
object ControlSurfaceIds {
    const val LFO_BASE = 2300
    const val LFO_STRIDE = 10
    const val LFO_RATE = 0
    const val LFO_DEPTH = 1
    const val LFO_SHAPE = 2
    const val LFO_SYNC = 3
    const val SEQ_LENGTH = 2400
    const val SEQ_TRANSPOSE = 2401
    const val SEQ_HUMANIZE = 2402
    const val SEQ_PROBABILITY = 2403
    const val SEQ_LENGTH_MIN = 4
    const val SEQ_LENGTH_MAX = 64
    const val SEQ_TRANSPOSE_LIMIT = 24
    const val ARP_MODE = 2500
    const val ARP_HOLD = 2501
    const val ARP_RATE = 2502
    const val ARP_OCTAVES = 2503
    const val SCALE_ROOT = 2510
    const val SCALE_TYPE = 2511
    const val RAW_KEY_NOTE_BASE = 96
    const val RAW_KEY_CHANNEL = 15
    const val RAW_KEY_COUNT = 27

    fun lfo(index: Int, slot: Int): Int = LFO_BASE + index * LFO_STRIDE + slot
    fun lfoSync(index: Int): Int = lfo(index, LFO_SYNC)
    fun isLfoParameter(id: Int): Boolean =
        id in LFO_BASE..(LFO_BASE + 5 * LFO_STRIDE + LFO_SYNC) &&
            (id - LFO_BASE) % LFO_STRIDE in 0..LFO_SYNC
    fun lfoIndex(id: Int): Int = (id - LFO_BASE) / LFO_STRIDE
    fun lfoSlot(id: Int): Int = (id - LFO_BASE) % LFO_STRIDE
    fun isSeqParameter(id: Int): Boolean = id in SEQ_LENGTH..SEQ_PROBABILITY
    fun isArpParameter(id: Int): Boolean = id in ARP_MODE..ARP_OCTAVES
    fun isScaleParameter(id: Int): Boolean = id == SCALE_ROOT || id == SCALE_TYPE
}

/** Physical key layout of the FM-1: key 0..26 = F3..G5. */
fun fm1KeyIsBlack(keyIndex: Int): Boolean =
    keyIndex in 0 until ControlSurfaceIds.RAW_KEY_COUNT &&
        (((0x54A shr ((keyIndex + 5) % 12)) and 1) != 0)

fun fm1KeyPlace(keyIndex: Int): Int {
    if (keyIndex !in 0 until ControlSurfaceIds.RAW_KEY_COUNT) return -1
    val black = fm1KeyIsBlack(keyIndex)
    var n = 0
    for (i in 0 until keyIndex) if (fm1KeyIsBlack(i) == black) n++
    return n
}

/** What a raw FM-1 key edge does for the current tab / drum engine. */
enum class ControlSurfaceRawKeyAction { NONE, TOGGLE_STEP, SELECT_DRUM_VOICE_BANK, PLAY_DRUM_VOICE }

/**
 * Raw-key mapping shared by the view model and tests.
 *
 * On the Seq screen (tab 2) the keys are always a sequencer: white keys toggle steps
 * (or the selected drum sub-track's steps), and on drum tracks the first black keys
 * select the sub-track. No voices are played there.
 * Outside the Seq screen, melodic tracks use the normal mapped notes; drum tracks
 * use white keys as drum pads and black keys as sub-track selectors.
 */
fun controlSurfaceRawKeyAction(tab: Int, drumVoices: Int, keyIndex: Int): ControlSurfaceRawKeyAction {
    if (keyIndex !in 0 until ControlSurfaceIds.RAW_KEY_COUNT) return ControlSurfaceRawKeyAction.NONE
    val black = fm1KeyIsBlack(keyIndex)
    if (tab == 2) {
        if (!black) return ControlSurfaceRawKeyAction.TOGGLE_STEP
        if (drumVoices > 0) {
            val place = fm1KeyPlace(keyIndex)
            if (place in 0 until drumVoices) return ControlSurfaceRawKeyAction.SELECT_DRUM_VOICE_BANK
        }
        return ControlSurfaceRawKeyAction.NONE
    }
    if (drumVoices > 0) {
        if (black) {
            val place = fm1KeyPlace(keyIndex)
            return if (place in 0 until drumVoices) ControlSurfaceRawKeyAction.SELECT_DRUM_VOICE_BANK
            else ControlSurfaceRawKeyAction.NONE
        }
        return ControlSurfaceRawKeyAction.PLAY_DRUM_VOICE
    }
    return ControlSurfaceRawKeyAction.NONE
}

data class ControlSurfaceControl(
    val parameterId: Int,
    val label: String,
    val scope: ControlSurfaceScope = ControlSurfaceScope.TRACK,
    val eligible: Boolean = true,
    /** Explicit slot order within a box; ties keep composition order. */
    val order: Int = Int.MAX_VALUE
)

data class ControlSurfaceSection(
    val id: String,
    val title: String,
    val screen: ControlSurfaceScreen,
    val controls: List<ControlSurfaceControl>,
    /** True for a voice-first drum instrument section (KICK, SNARE, ...). */
    val voice: Boolean = false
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

    fun toSection(screen: ControlSurfaceScreen): ControlSurfaceSection? {
        if (controls.isEmpty()) return null
        val ordered = controls.withIndex()
            .sortedWith(compareBy({ it.value.order }, { it.index }))
            .map { it.value }
        return ControlSurfaceSection(id, title, screen, ordered, voice)
    }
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
    private var pinnedScreen: ControlSurfaceScreen? = null
    private var pinnedTab: Int = -1
    private var pinnedReturn: ControlSurfaceScreen = ControlSurfaceScreen.PARAM
    var shift by mutableStateOf(false)
        private set
    var knobValues by mutableStateOf(List(8) { 64f })
        private set
    var lastKnobSlot by mutableStateOf<Int?>(null)
        private set
    /** Direction of the last knob step: +1 clockwise, -1 counter-clockwise, 0 unchanged. */
    var lastKnobDirection by mutableStateOf(0)
        private set
    var lastButton by mutableStateOf<Int?>(null)
        private set
    var arpPopupRequest by mutableStateOf(0)
        private set
    var scalePopupRequest by mutableStateOf(0)
        private set

    fun requestArpPopup() {
        arpPopupRequest++
    }

    fun requestScalePopup() {
        scalePopupRequest++
    }

    /**
     * Select a transient screen (ARP from the ARP button / Scale from an SCL tap) without
     * letting ordinary knob CCs immediately overwrite it with the current app tab. A real
     * tab change calls [noteTab] with a different [tab] and clears the pin.
     */
    fun pinScreen(screen: ControlSurfaceScreen, tab: Int) {
        if (pinnedScreen == null) pinnedReturn = lastScreen
        pinnedScreen = screen
        pinnedTab = tab
        lastScreen = screen
    }

    fun clearPinnedScreen() {
        if (pinnedScreen != null) {
            pinnedScreen = null
            lastScreen = pinnedReturn
        }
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

    /** Called when the FM-1 ALGO encoder steps tracks (CC 30, value - 64). */
    var onTrackStep: ((Int) -> Unit)? = null

    /** Called when the active screen's section bank changes (SELECT/CC 31 or screen arrows). */
    var onBankChanged: ((ControlSurfaceScreen, Int, ControlSurfaceSection?) -> Unit)? = null

    /** Called when the FM-1 PRESET encoder steps the Seq step bank (CC 32, value - 64). */
    var onStepBankStep: ((Int) -> Unit)? = null

    /** Called for raw FM-1 physical key edges (poly pressure channel 16, notes 96..122). */
    var onRawKey: ((keyIndex: Int, down: Boolean) -> Unit)? = null

    /** Last MIDI source that sent a reserved control-surface message. */
    @Volatile
    private var surfaceSourceDeviceId: String? = null

    fun noteSurfaceSource(sourceDeviceId: String?) {
        if (!sourceDeviceId.isNullOrBlank()) surfaceSourceDeviceId = sourceDeviceId
    }

    fun isSurfaceSource(sourceDeviceId: String?): Boolean =
        sourceDeviceId != null && sourceDeviceId == surfaceSourceDeviceId

    fun surfaceSource(): String? = surfaceSourceDeviceId

    private val buttonsDown = mutableSetOf<Int>()

    fun publish(screen: ControlSurfaceScreen, list: List<ControlSurfaceSection>) {
        val clean = list.filter { it.controls.isNotEmpty() }
        if (sections[screen] == clean) return
        sections = sections + (screen to clean)
        val max = (clean.size - 1).coerceAtLeast(0)
        activeIndices = activeIndices + (screen to (activeIndex(screen).coerceIn(0, max)))
    }

    fun noteTab(tab: Int) {
        if (pinnedScreen != null && tab == pinnedTab) return
        if (pinnedScreen != null) pinnedScreen = null
        when (tab) {
            1 -> lastScreen = ControlSurfaceScreen.PARAM
            2 -> lastScreen = ControlSurfaceScreen.SEQ
            3 -> lastScreen = ControlSurfaceScreen.FX
            4 -> lastScreen = ControlSurfaceScreen.LFO
        }
    }

    fun screenForTab(tab: Int): ControlSurfaceScreen = when {
        pinnedScreen != null && tab == pinnedTab -> pinnedScreen!!
        tab == 1 -> ControlSurfaceScreen.PARAM
        tab == 2 -> ControlSurfaceScreen.SEQ
        tab == 3 -> ControlSurfaceScreen.FX
        tab == 4 -> ControlSurfaceScreen.LFO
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
    fun isRawKeyEvent(data: ByteArray): Boolean {
        if (data.size < 3) return false
        val status = data[0].toInt() and 0xFF
        if (status != (0xA0 or ControlSurfaceIds.RAW_KEY_CHANNEL)) return false
        val note = data[1].toInt() and 0x7F
        return note in ControlSurfaceIds.RAW_KEY_NOTE_BASE..(ControlSurfaceIds.RAW_KEY_NOTE_BASE + ControlSurfaceIds.RAW_KEY_COUNT - 1)
    }

    fun isControlSurfaceMidi(data: ByteArray): Boolean {
        if (data.size < 3) return false
        val status = data[0].toInt() and 0xFF
        if ((status and 0xF0) == 0xB0) {
            val cc = data[1].toInt() and 0x7F
            return cc in 22..32 || cc in 102..113
        }
        return isRawKeyEvent(data)
    }

    /**
     * Returns true when this message was an FM-1 surface message (reserved CC
     * or a raw physical-key event) and should not go through the normal MIDI
     * learn / CC / note routing.
     */
    fun handleMidi(data: ByteArray, tab: Int, sourceDeviceId: String? = null): Boolean {
        if (data.size < 3) return false
        val status = data[0].toInt() and 0xFF
        if (isRawKeyEvent(data)) {
            noteSurfaceSource(sourceDeviceId)
            val keyIndex = (data[1].toInt() and 0x7F) - ControlSurfaceIds.RAW_KEY_NOTE_BASE
            val down = (data[2].toInt() and 0x7F) > 0
            onRawKey?.invoke(keyIndex, down)
            return true
        }
        if (status and 0xF0 != 0xB0) return false
        val cc = data[1].toInt() and 0x7F
        val value = data[2].toInt() and 0x7F
        return handleCC(cc, value, tab, sourceDeviceId)
    }

    fun handleCC(cc: Int, value: Int, tab: Int, sourceDeviceId: String? = null): Boolean {
        when (cc) {
            in 22..25 -> {
                noteSurfaceSource(sourceDeviceId)
                noteTab(tab)
                knob(cc - 22, value, shiftHeld = false)
                return true
            }
            in 26..29 -> {
                noteSurfaceSource(sourceDeviceId)
                noteTab(tab)
                knob(cc - 26 + 4, value, shiftHeld = true)
                return true
            }
            30 -> {
                noteSurfaceSource(sourceDeviceId)
                onTrackStep?.invoke(value - 64)
                return true
            }
            31 -> {
                noteSurfaceSource(sourceDeviceId)
                noteTab(tab)
                val delta = value - 64
                if (delta != 0) stepBank(delta, tab)
                return true
            }
            32 -> {
                noteSurfaceSource(sourceDeviceId)
                val delta = value - 64
                if (delta != 0) onStepBankStep?.invoke(delta)
                return true
            }
            in 102..113 -> {
                noteSurfaceSource(sourceDeviceId)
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
        val previous = knobValues.getOrElse(slot) { 64f }
        val next = value.toFloat()
        lastKnobDirection = when {
            next > previous -> 1
            next < previous -> -1
            else -> 0
        }
        knobValues = knobValues.toMutableList().also { it[slot] = next }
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
        if (list.isEmpty() || delta == 0) return
        lastScreen = screen
        val current = activeIndex(screen)
        val next = (current + delta).mod(list.size)
        activeIndices = activeIndices + (screen to next)
        if (next != current) onBankChanged?.invoke(screen, next, list[next])
    }

    /** Select one of the voice-first drum banks (KICK = 0, SNARE = 1, ...) on a screen. */
    fun selectVoiceBank(voiceIndex: Int, tab: Int = 1): Boolean {
        val screen = screenForTab(tab)
        val list = sections[screen].orEmpty()
        val voices = list.filter { it.voice }
        val target = voices.getOrNull(voiceIndex) ?: return false
        val idx = list.indexOfFirst { it.id == target.id }
        if (idx < 0) return false
        val changed = activeIndex(screen) != idx
        if (changed) activeIndices = activeIndices + (screen to idx)
        if (changed) onBankChanged?.invoke(screen, idx, list[idx])
        return true
    }

    fun voiceBankCount(tab: Int = 1): Int =
        sections[screenForTab(tab)].orEmpty().count { it.voice }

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

/**
 * Registers one non-Knob control (e.g. an LFO sync toggle) in the current
 * control-surface group and returns its slot index (null when not mapped).
 */
@Composable
fun ControlSurfaceTarget(
    parameterId: Int,
    label: String,
    scope: ControlSurfaceScope = ControlSurfaceScope.TRACK,
    eligible: Boolean = true,
    order: Int = Int.MAX_VALUE,
    content: @Composable (slot: Int?) -> Unit
) {
    val controller = LocalControlSurfaceController.current
    val screen = LocalControlSurfaceScreen.current
    val group = LocalControlSurfaceGroup.current
    DisposableEffect(group, parameterId, label, scope, eligible, order) {
        val control = ControlSurfaceControl(parameterId, label, scope, eligible, order)
        group?.register(control)
        onDispose { group?.unregister(control) }
    }
    val slot = if (controller != null && screen != null && eligible && parameterId >= 0)
        controller.slotForParameter(screen.screen, parameterId) else null
    content(slot)
}
