package com.groovebox

import androidx.compose.runtime.*
import kotlinx.coroutines.*
import com.groovebox.ui.views.isBlackKey
import com.groovebox.utils.*
import com.groovebox.midi.MidiRouter
import com.groovebox.midi.MidiCommand
import com.groovebox.midi.MidiClockOut
import com.groovebox.midi.MidiConfigStore
import com.groovebox.midi.midiMessageLength
import com.groovebox.controlsurface.ControlSurfaceControl
import com.groovebox.controlsurface.ControlSurfaceController
import com.groovebox.controlsurface.ControlSurfaceIds
import com.groovebox.controlsurface.ControlSurfaceRawKeyAction
import com.groovebox.controlsurface.ControlSurfaceScreen
import com.groovebox.controlsurface.ControlSurfaceSection
import com.groovebox.controlsurface.ControlSurfaceScope
import com.groovebox.controlsurface.controlSurfaceRawKeyAction
import com.groovebox.controlsurface.controlSurfaceRawKeyAction
import com.groovebox.controlsurface.fm1KeyIsBlack
import com.groovebox.controlsurface.fm1KeyPlace
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

class GrooveboxViewModel(
    private val nativeLib: NativeLib,
    externalScope: CoroutineScope? = null
) {
    private val ownJob: Job? = if (externalScope == null) SupervisorJob() else null
    private val scope: CoroutineScope = externalScope ?: CoroutineScope(Dispatchers.Main.immediate + ownJob!!)
    val telemetry = LiveTelemetry()
    private var focusedValueJob: Job? = null

    fun setFocusedValue(value: String?) {
        telemetry.focusedValue = value
        focusedValueJob?.cancel()
        if (value != null) {
            focusedValueJob = scope.launch {
                delay(3000)
                if (telemetry.focusedValue == value) {
                    telemetry.focusedValue = null
                }
            }
        }
    }
    val midiRouter = MidiRouter(nativeLib) { command ->
        scope.launch {
            handleMidiCommand(command)
        }
    }

    val controlSurface = ControlSurfaceController()

    /** ARP hardware button: short release opens the popup, hold toggles arp. */
    private var arpPressedAt = 0L

    init {
        controlSurface.applyValue = { target, normalized ->
            val value = normalized.coerceIn(0f, 1f)
            val trackIndex = state.selectedTrackIndex
            when {
                ControlSurfaceIds.isLfoParameter(target.parameterId) -> {
                    applyLfoControl(target.parameterId, value, target.label)
                }
                ControlSurfaceIds.isSeqParameter(target.parameterId) -> {
                    applySeqControl(target.parameterId, value, target.label)
                }
                ControlSurfaceIds.isArpParameter(target.parameterId) -> {
                    applyArpControl(target.parameterId, value, target.label)
                }
                ControlSurfaceIds.isScaleParameter(target.parameterId) -> {
                    applyScaleControl(target.parameterId, value, target.label)
                }
                target.parameterId in 2000..2015 -> {
                    val macroIdx = target.parameterId - 2000
                    if (macroIdx in state.macros.indices) {
                        nativeLib.setMacroValue(macroIdx, value)
                        val macros = state.macros.toMutableList()
                        macros[macroIdx] = macros[macroIdx].copy(value = value)
                        state = state.copy(macros = macros)
                    }
                }
                target.scope == ControlSurfaceScope.GLOBAL -> {
                    nativeLib.setParameter(-1, target.parameterId, value)
                    setFocusedValue("${target.label}: ${(value * 100).toInt()}%")
                    state = state.copy(
                        globalParameters = state.globalParameters + (target.parameterId to value)
                    )
                }
                else -> {
                    nativeLib.setParameter(trackIndex, target.parameterId, value)
                    setFocusedValue("${target.label}: ${(value * 100).toInt()}%")
                    state = state.copy(
                        tracks = state.tracks.mapIndexed { i, track ->
                            if (i == trackIndex) {
                                track.copy(parameters = track.parameters + (target.parameterId to value))
                            } else track
                        }
                    )
                }
            }
        }
        controlSurface.onButton = { index, down ->
            if (index == 7) {
                if (down) {
                    if (arpPressedAt == 0L) arpPressedAt = System.currentTimeMillis()
                    controlSurface.pinScreen(ControlSurfaceScreen.ARP, state.selectedTab)
                } else if (arpPressedAt != 0L) {
                    val heldMs = System.currentTimeMillis() - arpPressedAt
                    arpPressedAt = 0L
                    if (heldMs >= 500) toggleArpFromSurface()
                    else controlSurface.requestArpPopup()
                }
            } else if (index == 11) {
                if (down) {
                    controlSurface.pinScreen(ControlSurfaceScreen.SCALE, state.selectedTab)
                    if (state.selectedTab == 0) controlSurface.requestScalePopup()
                }
            } else if (down) {
                controlSurface.clearPinnedScreen()
                when (index) {
                    0 -> setSelectedTab(3)   // FX
                    1 -> setSelectedTab(0)   // HOME
                    2 -> { setSelectedTab(5); requestSaveDialog() } // SAVE (project dialog)
                    3, 4 -> setSelectedTab(4) // ENV / LFO (Patch)
                    5 -> setSelectedTab(1)   // EDIT (Param)
                    6 -> setSelectedTab(5)   // GLO (Settings)
                    8 -> toggleTransportFromSurface()
                    9 -> toggleRecordFromSurface()
                    10 -> setSelectedTab(2)  // SEQ
                }
            }
        }
        controlSurface.publish(
            ControlSurfaceScreen.ARP,
            listOf(
                ControlSurfaceSection(
                    id = "ARP:MAIN",
                    title = "ARP",
                    screen = ControlSurfaceScreen.ARP,
                    controls = listOf(
                        ControlSurfaceControl(ControlSurfaceIds.ARP_MODE, "MODE"),
                        ControlSurfaceControl(ControlSurfaceIds.ARP_HOLD, "HOLD"),
                        ControlSurfaceControl(ControlSurfaceIds.ARP_RATE, "RATE"),
                        ControlSurfaceControl(ControlSurfaceIds.ARP_OCTAVES, "OCT")
                    )
                )
            )
        )
        controlSurface.publish(
            ControlSurfaceScreen.SCALE,
            listOf(
                ControlSurfaceSection(
                    id = "SCALE:MAIN",
                    title = "SCALE",
                    screen = ControlSurfaceScreen.SCALE,
                    controls = listOf(
                        ControlSurfaceControl(ControlSurfaceIds.SCALE_ROOT, "ROOT"),
                        ControlSurfaceControl(ControlSurfaceIds.SCALE_TYPE, "SCALE")
                    )
                )
            )
        )
        controlSurface.onTrackStep = { delta ->
            if (delta != 0) {
                val count = state.tracks.size
                if (count > 0) {
                    setSelectedTrack(((state.selectedTrackIndex + delta) % count + count) % count)
                }
            }
        }
        controlSurface.onBankChanged = { screen, _, section ->
            if (screen == ControlSurfaceScreen.PARAM && section?.voice == true) {
                syncSelectedDrumVoiceFromBank(section)
            }
        }
        controlSurface.onStepBankStep = { delta ->
            if (delta != 0 && state.selectedTab == 2) {
                val bank = (state.currentSequencerBank + delta).mod(4)
                state = state.copy(currentSequencerBank = bank, is64StepView = false)
                setFocusedValue("SEQ BANK: ${bank + 1}")
            }
        }
        controlSurface.onRawKey = { keyIndex, down ->
            handleSurfaceRawKey(keyIndex, down)
        }
    }

    private val surfaceHeldTrack = IntArray(ControlSurfaceIds.RAW_KEY_COUNT) { -1 }
    private val surfaceHeldNote = IntArray(ControlSurfaceIds.RAW_KEY_COUNT) { -1 }

    private fun applyLfoControl(parameterId: Int, value: Float, label: String) {
        val index = ControlSurfaceIds.lfoIndex(parameterId)
        val slot = ControlSurfaceIds.lfoSlot(parameterId)
        if (index !in state.lfos.indices) return
        val lfo = state.lfos[index]
        val updated = when (slot) {
            ControlSurfaceIds.LFO_RATE -> lfo.copy(rate = value)
            ControlSurfaceIds.LFO_DEPTH -> lfo.copy(depth = value)
            ControlSurfaceIds.LFO_SHAPE ->
                lfo.copy(shape = (value * 4f).toInt().coerceIn(0, 4))
            ControlSurfaceIds.LFO_SYNC -> {
                // Endless knob as an on/off switch: right = on, left = off, so one
                // detent toggles it without hunting for the centre.
                val direction = controlSurface.lastKnobDirection
                lfo.copy(sync = when {
                    direction > 0 -> true
                    direction < 0 -> false
                    else -> value >= 0.5f
                })
            }
            else -> return
        }
        state = state.copy(lfos = state.lfos.mapIndexed { i, old -> if (i == index) updated else old })
        nativeLib.setGenericLfoParam(index, 0, updated.rate)
        nativeLib.setGenericLfoParam(index, 1, updated.depth)
        nativeLib.setGenericLfoParam(index, 2, updated.shape.toFloat())
        nativeLib.setGenericLfoParam(index, 3, if (updated.sync) 1.0f else 0.0f)
        val display = when (slot) {
            ControlSurfaceIds.LFO_SYNC -> "LFO ${index + 1} SYNC: ${if (updated.sync) "ON" else "OFF"}"
            ControlSurfaceIds.LFO_SHAPE -> {
                val shapeNames = listOf("SIN", "TRI", "SQR", "SAW", "RND")
                "LFO ${index + 1} SHAPE: ${shapeNames[updated.shape]}"
            }
            else -> "LFO ${index + 1} $label: ${(value * 100).toInt()}%"
        }
        setFocusedValue(display)
    }

    private fun applySeqControl(parameterId: Int, value: Float, label: String) {
        val trackIndex = state.selectedTrackIndex
        val track = state.tracks.getOrNull(trackIndex) ?: return
        when (parameterId) {
            ControlSurfaceIds.SEQ_LENGTH -> {
                val newLen = (value * (ControlSurfaceIds.SEQ_LENGTH_MAX - ControlSurfaceIds.SEQ_LENGTH_MIN) +
                    ControlSurfaceIds.SEQ_LENGTH_MIN).toInt()
                    .coerceIn(ControlSurfaceIds.SEQ_LENGTH_MIN, ControlSurfaceIds.SEQ_LENGTH_MAX)
                if (newLen != track.patternLength) {
                    state = state.copy(
                        tracks = state.tracks.mapIndexed { i, t ->
                            if (i == trackIndex) t.copy(patternLength = newLen) else t
                        }
                    )
                    nativeLib.setSequencerConfig(trackIndex, 1, newLen)
                }
                setFocusedValue("LENGTH: $newLen")
            }
            ControlSurfaceIds.SEQ_TRANSPOSE -> {
                val limit = ControlSurfaceIds.SEQ_TRANSPOSE_LIMIT
                val semis = (value * (limit * 2f) - limit).roundToInt().coerceIn(-limit, limit)
                if (semis != track.transpose) {
                    state = state.copy(
                        tracks = state.tracks.mapIndexed { i, t ->
                            if (i == trackIndex) t.copy(transpose = semis) else t
                        }
                    )
                    nativeLib.setTrackTranspose(trackIndex, semis)
                }
                setFocusedValue("TRANSPOSE: ${if (semis > 0) "+" else ""}$semis")
            }
            ControlSurfaceIds.SEQ_HUMANIZE -> {
                state = state.copy(
                    tracks = state.tracks.mapIndexed { i, t ->
                        if (i == trackIndex) t.copy(humanize = value) else t
                    }
                )
                nativeLib.setTrackHumanize(trackIndex, value)
                setFocusedValue("HUMANIZE: ${(value * 100).toInt()}%")
            }
            ControlSurfaceIds.SEQ_PROBABILITY -> {
                state = state.copy(
                    tracks = state.tracks.mapIndexed { i, t ->
                        if (i == trackIndex) t.copy(sequenceProbability = value) else t
                    }
                )
                nativeLib.setTrackProbability(trackIndex, value)
                setFocusedValue("PROBABILITY: ${(value * 100).toInt()}%")
            }
            else -> setFocusedValue("$label: ${(value * 127f).toInt()}")
        }
    }

    private fun pushArpConfig(trackIndex: Int, config: ArpConfig) {
        state = state.copy(
            tracks = state.tracks.mapIndexed { i, t ->
                if (i == trackIndex) t.copy(arpConfig = config) else t
            }
        )
        nativeLib.setArpConfig(
            trackIndex,
            config.mode.ordinal,
            config.octaves,
            config.inversion,
            config.isLatched,
            config.isMutated,
            config.rhythms.map { it.toBooleanArray() }.toTypedArray(),
            config.randomSequence.toIntArray(),
            config.gateLengths.toFloatArray(),
            config.probability,
            config.weird
        )
    }

    private fun applyArpControl(parameterId: Int, value: Float, label: String) {
        val trackIndex = state.selectedTrackIndex
        val track = state.tracks.getOrNull(trackIndex) ?: return
        val config = track.arpConfig
        val dir = controlSurface.lastKnobDirection
        when (parameterId) {
            ControlSurfaceIds.ARP_MODE -> {
                if (dir == 0) return
                val modes = ArpMode.values().filter { it != ArpMode.OFF } + ArpMode.OFF
                val index = modes.indexOf(config.mode).coerceAtLeast(0)
                val mode = modes[(index + dir).mod(modes.size)]
                if (mode != config.mode) pushArpConfig(trackIndex, config.copy(mode = mode))
                setFocusedValue("ARP MODE: ${if (mode == ArpMode.OFF) "OFF" else mode.name.replace('_', ' ')}")
            }
            ControlSurfaceIds.ARP_HOLD -> {
                if (dir == 0) return
                val latched = dir > 0
                if (latched != config.isLatched) pushArpConfig(trackIndex, config.copy(isLatched = latched))
                setFocusedValue("ARP HOLD: ${if (latched) "ON" else "OFF"}")
            }
            ControlSurfaceIds.ARP_RATE -> {
                val rates = listOf(0.5f, 1.0f, 2.0f, 4.0f, 8.0f)
                val labels = listOf("1/32", "1/16", "1/8", "1/4", "1/2")
                val index = ((value * 0.99f) * rates.size).toInt().coerceIn(0, rates.lastIndex)
                val rate = rates[index]
                if (rate != config.arpRate) {
                    val updated = config.copy(arpRate = rate)
                    state = state.copy(
                        tracks = state.tracks.mapIndexed { i, t ->
                            if (i == trackIndex) t.copy(arpConfig = updated) else t
                        }
                    )
                    nativeLib.setArpRate(trackIndex, rate, config.arpDivisionMode)
                }
                setFocusedValue("ARP RATE: ${labels[index]}")
            }
            ControlSurfaceIds.ARP_OCTAVES -> {
                if (dir == 0) return
                val octaves = (config.octaves + dir).coerceIn(-3, 3)
                if (octaves != config.octaves) pushArpConfig(trackIndex, config.copy(octaves = octaves))
                setFocusedValue("ARP OCT: ${if (octaves > 0) "+" else ""}$octaves")
            }
            else -> setFocusedValue("$label: ${(value * 127f).toInt()}")
        }
    }

    private fun applyScaleControl(parameterId: Int, value: Float, label: String) {
        val dir = controlSurface.lastKnobDirection
        when (parameterId) {
            ControlSurfaceIds.SCALE_ROOT -> {
                if (dir == 0) return
                val octaveBase = (state.rootNote / 12) * 12
                val pitchClass = ((state.rootNote % 12) + dir).mod(12)
                val rootNote = octaveBase + pitchClass
                if (rootNote != state.rootNote) {
                    state = state.copy(rootNote = rootNote)
                    nativeLib.setScaleConfig(rootNote, state.scaleType.intervals.toIntArray())
                }
                setFocusedValue("ROOT: ${ScaleLogic.getMidiNoteName(rootNote)}")
            }
            ControlSurfaceIds.SCALE_TYPE -> {
                if (dir == 0) return
                val types = ScaleType.values()
                val index = types.indexOf(state.scaleType).coerceAtLeast(0)
                val scaleType = types[(index + dir).mod(types.size)]
                if (scaleType != state.scaleType) {
                    state = state.copy(scaleType = scaleType)
                    nativeLib.setScaleConfig(state.rootNote, scaleType.intervals.toIntArray())
                }
                setFocusedValue("SCALE: ${scaleType.displayName}")
            }
            else -> setFocusedValue("$label: ${(value * 127f).toInt()}")
        }
    }

    private fun syncSelectedDrumVoiceFromBank(section: ControlSurfaceSection) {
        val trackIndex = state.selectedTrackIndex
        val track = state.tracks.getOrNull(trackIndex) ?: return
        val maxVoices = when (track.engineType) {
            EngineType.FM_DRUM -> 8
            EngineType.ANALOG_DRUM -> 6
            else -> return
        }
        val voices = controlSurface.sections[ControlSurfaceScreen.PARAM].orEmpty().filter { it.voice }
        val voiceIndex = voices.indexOfFirst { it.id == section.id }
        if (voiceIndex !in 0 until maxVoices) return
        if (track.selectedFmDrumInstrument != voiceIndex) {
            nativeLib.setSelectedFmDrumInstrument(trackIndex, voiceIndex)
            state = state.copy(
                tracks = state.tracks.mapIndexed { i, t ->
                    if (i == trackIndex) t.copy(selectedFmDrumInstrument = voiceIndex) else t
                }
            )
        }
    }

    private fun selectDrumVoiceBank(voiceIndex: Int) {
        val trackIndex = state.selectedTrackIndex
        val track = state.tracks.getOrNull(trackIndex) ?: return
        val maxVoices = when (track.engineType) {
            EngineType.FM_DRUM -> 8
            EngineType.ANALOG_DRUM -> 6
            else -> return
        }
        if (voiceIndex !in 0 until maxVoices) return
        if (track.selectedFmDrumInstrument != voiceIndex) {
            nativeLib.setSelectedFmDrumInstrument(trackIndex, voiceIndex)
            state = state.copy(
                tracks = state.tracks.mapIndexed { i, t ->
                    if (i == trackIndex) t.copy(selectedFmDrumInstrument = voiceIndex) else t
                }
            )
        }
        controlSurface.selectVoiceBank(voiceIndex, tab = 1)
    }

    private fun releaseSurfaceHeldKey(keyIndex: Int) {
        val heldTrack = surfaceHeldTrack[keyIndex]
        val heldNote = surfaceHeldNote[keyIndex]
        if (heldTrack >= 0 && heldNote >= 0) {
            nativeLib.releaseNote(heldTrack, heldNote)
        }
        surfaceHeldTrack[keyIndex] = -1
        surfaceHeldNote[keyIndex] = -1
    }

    private fun handleSurfaceRawKey(keyIndex: Int, down: Boolean) {
        if (keyIndex !in 0 until ControlSurfaceIds.RAW_KEY_COUNT) return
        if (!down) {
            releaseSurfaceHeldKey(keyIndex)
            return
        }
        val trackIndex = state.selectedTrackIndex
        val track = state.tracks.getOrNull(trackIndex) ?: return
        val voiceCount = when (track.engineType) {
            EngineType.FM_DRUM -> 8
            EngineType.ANALOG_DRUM -> 6
            else -> 0
        }
        when (controlSurfaceRawKeyAction(state.selectedTab, voiceCount, keyIndex)) {
            ControlSurfaceRawKeyAction.SELECT_DRUM_VOICE_BANK -> {
                selectDrumVoiceBank(fm1KeyPlace(keyIndex))
            }
            ControlSurfaceRawKeyAction.PLAY_DRUM_VOICE -> {
                val place = fm1KeyPlace(keyIndex)
                if (place < 0) return
                // White keys play the drum voices 1..8, repeated across the 16 white keys.
                val pad = place % 8
                if (pad >= voiceCount) return
                releaseSurfaceHeldKey(keyIndex)
                val note = 60 + pad
                surfaceHeldTrack[keyIndex] = trackIndex
                surfaceHeldNote[keyIndex] = note
                nativeLib.triggerNote(trackIndex, note, 100)
            }
            ControlSurfaceRawKeyAction.TOGGLE_STEP -> {
                val place = fm1KeyPlace(keyIndex)
                if (place !in 0..15) return
                val bank = state.currentSequencerBank.coerceIn(0, 3)
                val stepIndex = bank * 16 + place
                if (stepIndex < track.patternLength) toggleStep(trackIndex, stepIndex)
            }
            ControlSurfaceRawKeyAction.NONE -> Unit
        }
    }

    private val _state = mutableStateOf(createInitialState())
    @Volatile
    private var stateSnapshot: GrooveboxState = _state.value
    @Volatile
    private var surfaceRawMappingActive = false

    var state: GrooveboxState
        get() = _state.value
        private set(value) {
            val nowActive = !MidiConfigStore.current().hideFm1ControlSurfaceUi &&
                isSurfaceKeyMappingActive(value)
            if (nowActive && !surfaceRawMappingActive) {
                midiRouter.releaseNotesFromSource(controlSurface.surfaceSource())
            }
            surfaceRawMappingActive = nowActive
            stateSnapshot = value
            _state.value = value
        }

    var saveDialogRequest by mutableStateOf(0)
        private set

    fun requestSaveDialog() {
        saveDialogRequest++
    }

    fun consumeSaveDialogRequest() {
        saveDialogRequest = 0
    }

    fun onStateChange(update: GrooveboxState) {
        state = update
        syncMidiClock()
    }

    fun updateState(transform: (GrooveboxState) -> GrooveboxState) {
        state = transform(state)
        syncMidiClock()
    }

    fun updateCurrentStep(newStep: Int) {
        if (state.currentStep != newStep) {
            state = state.copy(currentStep = newStep)
        }
    }

    fun setPlaybackState(isPlaying: Boolean, isRecording: Boolean = state.isRecording) {
        state = state.copy(isPlaying = isPlaying, isRecording = isRecording)
        syncMidiClock()
    }

    fun setSelectedTab(index: Int) {
        if (state.selectedTab != index) {
            state = state.copy(selectedTab = index)
        }
    }

    fun setSelectedTrack(index: Int) {
        if (state.selectedTrackIndex != index) {
            val track = state.tracks[index]
            val isDrum = track.engineType == EngineType.FM_DRUM || track.engineType == EngineType.ANALOG_DRUM
            
            // Re-sync active routings with the new track's engine type (never leave the Play screen empty)
            val stripAssignments = state.engineTypeStripAssignments[track.engineType]?.takeIf { it.size >= 4 }
                ?: com.groovebox.utils.getDefaultStripAssignments(track.engineType)
            val knobAssignments = state.engineTypeKnobAssignments[track.engineType]?.takeIf { it.size >= 4 }
                ?: com.groovebox.utils.getDefaultKnobAssignments(track.engineType)

            state = state.copy(
                selectedTrackIndex = index,
                stripRoutings = stripAssignments,
                knobRoutings = knobAssignments,
                gridMode = if (isDrum) GridMode.GRID_4X4 else state.gridMode
            )
        }
    }

    fun setSelectedFmDrumInstrument(trackIdx: Int, instIdx: Int) {
        state = state.copy(
            tracks = state.tracks.mapIndexed { idx, t ->
                if (idx == trackIdx) t.copy(selectedFmDrumInstrument = instIdx) else t
            }
        )
    }

    private fun createInitialState(): GrooveboxState {
        val tracks = List(8) { i ->
            val engineType = when(i) {
                0 -> EngineType.SUBTRACTIVE
                1 -> EngineType.FM
                2 -> EngineType.SAMPLER
                3 -> EngineType.GRANULAR
                4 -> EngineType.WAVETABLE
                5 -> EngineType.FM_DRUM
                6 -> EngineType.ANALOG_DRUM
                7 -> EngineType.MIDI
                else -> EngineType.SUBTRACTIVE
            }
            
            val params = mutableMapOf<Int, Float>()
            var padModTarget = 1 // Default Cutoff
            
            when(engineType) {
                EngineType.SUBTRACTIVE -> {
                    params[118] = 0.5f // Env Intensity
                    padModTarget = 1
                }
                EngineType.FM -> {
                    params[160] = 0.8f // Op 1 Lvl
                    params[166] = 0.4f // Op 2 Lvl
                    params[165] = 1.0f // Op 1 Ratio
                    params[171] = 2.0f // Op 2 Ratio
                    params[161] = 0.01f // Op 1 Atk
                    params[162] = 0.5f // Op 1 Dcy
                    params[9] = 0.5f   // Center Pan
                    padModTarget = 159 // Drive
                }
                EngineType.WAVETABLE -> padModTarget = 450 // Morph
                EngineType.SAMPLER -> padModTarget = 302 // Speed
                EngineType.GRANULAR -> padModTarget = 406 // Grain Size
                EngineType.AUDIO_IN -> padModTarget = 122 // Fold
                EngineType.SOUNDFONT -> padModTarget = 1 // Filter
                else -> {}
            }
            
            TrackState(id = i, engineType = engineType, parameters = params, padModTargetId = getDefaultPadModTarget(engineType))
        }

        val stripAssignments = EngineType.values().associateWith { getDefaultStripAssignments(it) }
        val knobAssignments = EngineType.values().associateWith { getDefaultKnobAssignments(it) }

        val firstTrackEngine = tracks[0].engineType
        return GrooveboxState(
            tracks = tracks, 
            tempo = 80.0f,
            engineTypeStripAssignments = stripAssignments,
            engineTypeKnobAssignments = knobAssignments,
            stripRoutings = stripAssignments[firstTrackEngine] ?: emptyList(),
            knobRoutings = knobAssignments[firstTrackEngine] ?: emptyList()
        )
    }

    fun sanitizeAndSetState(loadedState: GrooveboxState) {
        state = sanitizeGrooveboxState(loadedState)
        syncWithNative() // Ensure native engine is in sync after loading
    }

    fun syncWithNative() {
        syncNativeState(state, nativeLib)
    }

    fun toggleStep(trackIdx: Int, stepIdx: Int) {
        if (trackIdx !in state.tracks.indices) return
        val track = state.tracks[trackIdx]
        if (stepIdx !in 0..63) return

        val isSamplerChops = track.engineType == EngineType.SAMPLER && (track.parameters[320] ?: 0f) > 0.6f
        val isMultiTrack = track.engineType == EngineType.FM_DRUM || track.engineType == EngineType.ANALOG_DRUM || isSamplerChops
        
        val currentStep = if (isMultiTrack) track.drumSteps[track.selectedFmDrumInstrument][stepIdx] else track.steps[stepIdx]
        val newActive = !currentStep.active
        
        if (isMultiTrack) {
            val instIdx = track.selectedFmDrumInstrument
            val drumNote = 60 + instIdx
            val finalNotes = if (newActive && currentStep.notes.isEmpty()) listOf(drumNote) else currentStep.notes
            val newDrumSteps = track.drumSteps.mapIndexed { di, dsteps ->
                if (di == instIdx) dsteps.mapIndexed { si, s -> if (si == stepIdx) s.copy(active = newActive, notes = finalNotes) else s }
                else dsteps
            }
            state = state.copy(tracks = state.tracks.mapIndexed { idx, t -> if (idx == trackIdx) t.copy(drumSteps = newDrumSteps) else t })
            nativeLib.setStep(trackIdx, stepIdx, newActive, finalNotes.toIntArray(), currentStep.velocity, currentStep.ratchet, currentStep.punch, currentStep.probability, currentStep.gate, currentStep.isSkipped)
        } else {
            val rootNote = 60 // Default note if empty
            val finalNotes = if (newActive && currentStep.notes.isEmpty()) listOf(rootNote) else currentStep.notes
            val newSteps = track.steps.mapIndexed { si, s -> if (si == stepIdx) s.copy(active = newActive, notes = finalNotes) else s }
            state = state.copy(tracks = state.tracks.mapIndexed { idx, t -> if (idx == trackIdx) t.copy(steps = newSteps) else t })
            nativeLib.setStep(trackIdx, stepIdx, newActive, finalNotes.toIntArray(), currentStep.velocity, currentStep.ratchet, currentStep.punch, currentStep.probability, currentStep.gate, currentStep.isSkipped)
        }
    }


    fun pullRecordedSteps(trackIdx: Int) {
        if (trackIdx !in state.tracks.indices) return
        val track = state.tracks[trackIdx]
        
        val isSamplerChops = track.engineType == EngineType.SAMPLER && (track.parameters[320] ?: 0f) > 0.6f
        val isMultiTrack = track.engineType == EngineType.FM_DRUM || track.engineType == EngineType.ANALOG_DRUM || isSamplerChops
        
        val patternLen = track.patternLength
        var changed = false

        if (isMultiTrack) {
            val drumIdx = track.selectedFmDrumInstrument
            val updatedSteps = track.drumSteps[drumIdx].mapIndexed { stepIdx, s ->
                if (stepIdx < patternLen) {
                    val isActive = nativeLib.getStepActive(trackIdx, stepIdx, drumIdx)
                    if (isActive && !s.active) {
                        changed = true
                        val notes = nativeLib.getStepNotes(trackIdx, stepIdx, drumIdx)
                        val vel = nativeLib.getStepVelocity(trackIdx, stepIdx, drumIdx)
                        val sub = nativeLib.getStepSubStep(trackIdx, stepIdx, drumIdx)
                        s.copy(active = true, notes = notes.toList(), velocity = vel, subStepOffset = sub)
                    } else if (!isActive && s.active) {
                        changed = true
                        s.copy(active = false, notes = emptyList())
                    } else s
                } else s
            }
            if (changed) {
                val newDrumSteps = track.drumSteps.mapIndexed { di, dsteps ->
                    if (di == drumIdx) updatedSteps else dsteps
                }
                state = state.copy(tracks = state.tracks.mapIndexed { idx, t ->
                    if (idx == trackIdx) t.copy(drumSteps = newDrumSteps) else t
                })
            }
        } else {
            val steps = track.steps
            val updatedSteps = steps.mapIndexed { stepIdx, s ->
                if (stepIdx < patternLen) {
                    val isActive = nativeLib.getStepActive(trackIdx, stepIdx)
                    if (s.active != isActive) {
                        changed = true
                        if (isActive) {
                            val notes = nativeLib.getStepNotes(trackIdx, stepIdx)
                            val vel = nativeLib.getStepVelocity(trackIdx, stepIdx)
                            val sub = nativeLib.getStepSubStep(trackIdx, stepIdx)
                            s.copy(active = true, notes = notes.toList(), velocity = vel, subStepOffset = sub)
                        } else {
                            s.copy(active = false, notes = emptyList())
                        }
                    } else s
                } else s
            }
            if (changed) {
                state = state.copy(tracks = state.tracks.mapIndexed { idx, tr -> 
                    if (idx == trackIdx) tr.copy(steps = updatedSteps) else tr 
                })
            }
        }
    }

    fun pullTransportState() {
        val playing = nativeLib.getIsPlaying()
        val recording = nativeLib.getIsRecording()
        val recordingSample = nativeLib.getIsRecordingSample()
        
        if (state.isPlaying != playing || state.isRecording != recording || state.isRecordingSample != recordingSample) {
            state = state.copy(
                isPlaying = playing,
                isRecording = recording,
                isRecordingSample = recordingSample
            )
        }
    }

    // Parameter snapshots are a 1024-float JNI copy and only change on
    // native-side actions (preset load, MIDI learn, macro fan-out), so they are
    // polled a few times per second instead of on every UI tick.
    private var paramPollCounter = 0
    private var lastUiActivity = kotlin.time.TimeSource.Monotonic.markNow()

    /**
     * True while something on screen is actually moving (transport running or
     * a recent level/step/parameter change). Screens use this to poll fast
     * during playback and slowly when the app is sitting idle, which is what
     * keeps the CPU low on phone-class hardware.
     */
    val isUiActive: Boolean
        get() = state.isPlaying ||
            lastUiActivity.elapsedNow() < 1.seconds

    fun pollEngineState() {
        pullTransportState()
        // MIDI clock output must keep ticking even when nothing visible changed.
        syncMidiClock()
        val focusedTrackIdx = state.selectedTrackIndex
        nativeLib.setFocusedTrack(focusedTrackIdx)
        
        val cpu = nativeLib.getCpuLoad()
        if (Math.abs(cpu - telemetry.cpuLoad) > 0.01f) {
            telemetry.cpuLoad = cpu
        }

        val track = state.tracks[focusedTrackIdx]
        
        var paramsChanged = false
        var updatedParams: Map<Int, Float>? = null
        if (paramPollCounter == 0) {
            // Pull modulated parameter values for visual consistency
            val engineParams = nativeLib.getAllTrackParameters(focusedTrackIdx)
            var anyDifferent = false
            engineParams.forEachIndexed { pid, v ->
                val old = track.parameters[pid]
                if (old != null && Math.abs(old - v) > 0.001f) anyDifferent = true
            }
            if (anyDifferent) {
                val merged = track.parameters.toMutableMap()
                engineParams.forEachIndexed { pid, v ->
                    val old = track.parameters[pid]
                    if (old != null && Math.abs(old - v) > 0.001f) merged[pid] = v
                }
                updatedParams = merged
                paramsChanged = true
            }
        }
        paramPollCounter = (paramPollCounter + 1) % 10
        
        // Pull real-time track levels into telemetry without dirtying GrooveboxState
        val levels = nativeLib.getTrackLevels()
        var activeMask = 0
        levels.forEachIndexed { idx, level ->
            if (idx < 8 && level > 0.01f) {
                activeMask = activeMask or (1 shl idx)
            }
        }
        if (activeMask != telemetry.trackActiveMask) {
            telemetry.trackActiveMask = activeMask
            lastUiActivity = kotlin.time.TimeSource.Monotonic.markNow()
        }

        val isSamplerChops = track.engineType == EngineType.SAMPLER && (track.parameters[320] ?: 0f) > 0.6f
        val isMultiTrack = track.engineType == EngineType.FM_DRUM ||
            track.engineType == EngineType.ANALOG_DRUM ||
            isSamplerChops

        // Pull active step bits from native only for single-lane tracks
        val activeBits = if (!isMultiTrack) nativeLib.getAllStepActiveStates(focusedTrackIdx) else null
        var stepsChanged = false
        if (activeBits != null) {
            activeBits.forEachIndexed { si, active ->
                if (si < track.steps.size && track.steps[si].active != active) {
                    stepsChanged = true
                }
            }
        }
        
        // Playhead sync (native is the source of truth while playing)
        val drumIdx = if (isMultiTrack) track.selectedFmDrumInstrument else -1
        val newStep = if (state.isPlaying) nativeLib.getCurrentStep(focusedTrackIdx, drumIdx) else 0
        val stepChanged = newStep != state.currentStep

        if (!paramsChanged && !stepsChanged && !stepChanged) {
            return
        }
        lastUiActivity = kotlin.time.TimeSource.Monotonic.markNow()
        
        state = state.copy(
            currentStep = newStep,
            tracks = if (paramsChanged || stepsChanged) {
                state.tracks.mapIndexed { idx, t ->
                    if (idx == focusedTrackIdx) {
                        t.copy(
                            parameters = updatedParams ?: t.parameters,
                            steps = if (stepsChanged && activeBits != null) {
                                t.steps.mapIndexed { si, step ->
                                    if (si < activeBits.size) step.copy(active = activeBits[si]) else step
                                }
                            } else t.steps
                        )
                    } else t
                }
            } else state.tracks
        )
    }

    fun pullWaveform(trackIdx: Int) {
        // Waveform preview is managed by the screen on demand
    }


    /**
     * Helper to determine which MIDI note a given 4x4 pad index (0-15) should trigger
     * based on the current track's engine type and scale settings.
     */
    fun getNoteForPadIndex(padIndex: Int, state: GrooveboxState): Int {
        val track = state.tracks[state.selectedTrackIndex]
        val maxPadIndex = when(state.gridMode) {
            GridMode.GRID_4X4 -> 15
            GridMode.GRID_6X6 -> 35
            GridMode.MAC_KEYS -> 45
            GridMode.TONNETZ -> 127 // Tonnetz handles itself elsewhere usually but for safety
        }
        if (padIndex < 0 || padIndex > maxPadIndex) return -1
        
        val samplerMode = track.parameters[320] ?: 0f
        val isChopMode = track.engineType == EngineType.SAMPLER && samplerMode >= 0.6f
        val numSlices = if (isChopMode) (((track.parameters[340] ?: 0f) * 14f).toInt() + 2) else 0

        return if (track.engineType == EngineType.FM_DRUM) {
            60 + (padIndex % 16)
        } else if (isChopMode) {
            if (padIndex < numSlices) 60 + padIndex else -1
        } else if (track.engineType == EngineType.ANALOG_DRUM) {
            val localIdx = if (padIndex >= 8) padIndex - 8 else padIndex
            if (localIdx < 6) {
                when(localIdx) {
                    0 -> 60 // Kick
                    1 -> 61 // Snare
                    2 -> 62 // Rim
                    3 -> 63 // Hat C
                    4 -> 64 // Hat O
                    5 -> 65 // Cymbal
                    else -> -1
                }
            } else -1
        } else {
            // Melodic mapping
            val count = maxOf(16, padIndex + 1)
            val scaleNotes = ScaleLogic.generateScaleNotes(state.rootNote, state.scaleType, count)
            scaleNotes.getOrElse(padIndex) { state.rootNote + padIndex }
        }
    }

    fun triggerPad(padIndex: Int, velocity: Int) {
        val note = getNoteForPadIndex(padIndex, state)
        if (note != -1) {
            nativeLib.triggerNote(state.selectedTrackIndex, note, velocity)
            state = state.copy(heldNotes = state.heldNotes + note)
        }
    }

    fun releasePad(padIndex: Int) {
        val note = getNoteForPadIndex(padIndex, state)
        if (note != -1) {
            nativeLib.releaseNote(state.selectedTrackIndex, note)
            state = state.copy(heldNotes = state.heldNotes - note)
        }
    }

    private fun isDrumEngine(type: EngineType): Boolean =
        type == EngineType.FM_DRUM || type == EngineType.ANALOG_DRUM

    private fun isSurfaceKeyMappingActive(snapshot: GrooveboxState = stateSnapshot): Boolean {
        val track = snapshot.tracks.getOrNull(snapshot.selectedTrackIndex) ?: return false
        return snapshot.selectedTab == 2 || isDrumEngine(track.engineType)
    }

    private fun isNoteMessage(data: ByteArray): Boolean {
        if (data.isEmpty()) return false
        val type = (data[0].toInt() and 0xF0)
        return type == 0x80 || type == 0x90
    }

    fun processMidiMessage(data: ByteArray, sourceDeviceId: String? = null) {
        // USB-MIDI transfers can batch several messages (for example the raw key
        // pressure and the mapped note of one key press). Split them first so one
        // message never swallows or masks the next.
        var offset = 0
        while (offset < data.size) {
            val len = midiMessageLength(data, offset).coerceAtMost(data.size - offset)
            if (len <= 0) break
            val message = if (offset == 0 && len == data.size) data else data.copyOfRange(offset, offset + len)
            processSingleMidiMessage(message, sourceDeviceId)
            offset += len
        }
    }

    private fun processSingleMidiMessage(data: ByteArray, sourceDeviceId: String?) {
        // FM-1 control-surface CCs and raw key events are reserved; they drive
        // the surface rather than the normal per-track CC/MIDI-learn routing.
        // When the surface UI is hidden the range is released for other controllers.
        if (!MidiConfigStore.current().hideFm1ControlSurfaceUi) {
            if (controlSurface.isControlSurfaceMidi(data)) {
                controlSurface.noteSurfaceSource(sourceDeviceId)
                val tab = stateSnapshot.selectedTab
                val payload = data.copyOf()
                scope.launch {
                    controlSurface.handleMidi(payload, tab, sourceDeviceId)
                }
                return
            }
            // On the Seq screen and on drum tracks the FM-1 keys drive Loom's
            // step/voice mapping via raw key events; drop the FM-1's own
            // track-mapped performance notes from the same source so they do
            // not double-trigger (or sound while toggling steps).
            if (controlSurface.isSurfaceSource(sourceDeviceId) &&
                isSurfaceKeyMappingActive() &&
                isNoteMessage(data)) {
                return
            }
        }
        midiRouter.processMidiMessage(data, stateSnapshot, sourceDeviceId)
    }

    private fun toggleTransportFromSurface() {
        val playing = !state.isPlaying
        nativeLib.setPlaying(playing)
        if (!playing) nativeLib.setIsRecording(false)
        state = state.copy(isPlaying = playing, isRecording = if (playing) state.isRecording else false)
        syncMidiClock()
    }

    private fun toggleRecordFromSurface() {
        val recording = !state.isRecording
        nativeLib.setIsRecording(recording)
        state = state.copy(isRecording = recording)
    }

    private fun toggleArpFromSurface() {
        val trackIndex = state.selectedTrackIndex
        val track = state.tracks.getOrNull(trackIndex) ?: return
        val arp = track.arpConfig
        val turningOn = arp.mode == ArpMode.OFF
        val nextMode = if (turningOn) ArpMode.UP else ArpMode.OFF
        val nextLatched = if (turningOn) arp.isLatched else false
        state = state.copy(
            tracks = state.tracks.mapIndexed { i, t ->
                if (i == trackIndex) t.copy(arpConfig = t.arpConfig.copy(mode = nextMode, isLatched = nextLatched)) else t
            }
        )
        nativeLib.setArpConfig(
            trackIndex,
            nextMode.ordinal,
            arp.octaves,
            arp.inversion,
            nextLatched,
            arp.isMutated,
            arp.rhythms.map { it.toBooleanArray() }.toTypedArray(),
            arp.randomSequence.toIntArray(),
            arp.gateLengths.toFloatArray(),
            arp.probability,
            arp.weird
        )
    }

    // --- MIDI output pump -----------------------------------------------
    // The native sequencer enqueues MIDI note events; this thread drains them
    // and routes each to its track's chosen output device (or all devices).
    @Volatile
    private var midiManagerRef: com.groovebox.midi.MidiManager? = null

    @Volatile
    private var midiPumpStarted = false

    @Volatile
    private var midiPumpRunning = false

    private var midiPumpThread: Thread? = null

    /** 24 PPQN generator + transport messages (Phase 5). */
    private val midiClockOut = MidiClockOut()

    /**
     * Reconcile MIDI clock output with transport, tempo and global settings.
     * Cheap enough to call on every state change; also called from the UI poll
     * so a tempo knob move or transport change is picked up immediately.
     */
    fun syncMidiClock() {
        val settings = MidiConfigStore.current()
        val hasOutput = midiManagerRef?.hasOutputDevices() == true
        midiClockOut.sync(
            isRunning = state.isPlaying,
            tempo = state.tempo,
            clockEnabled = settings.clockOutEnabled && hasOutput,
            sendTransport = settings.clockOutStartStop
        )
    }

    fun attachMidiManager(manager: com.groovebox.midi.MidiManager) {
        midiManagerRef = manager
        midiClockOut.attachSender(manager::sendMidi)
        syncMidiClock()
        if (midiPumpStarted) return
        midiPumpStarted = true
        midiPumpRunning = true
        midiPumpThread = Thread({
            while (midiPumpRunning && !Thread.currentThread().isInterrupted) {
                // With no MIDI output device attached there is nothing to send,
                // so don't burn a JNI call 200 times a second on it.
                val hasOutput = midiManagerRef?.hasOutputDevices() == true
                if (hasOutput) {
                    try {
                        pumpMidiOut()
                    } catch (e: Exception) {
                        // Never let output routing take down the app.
                    }
                }
                try {
                    Thread.sleep(if (hasOutput) 5 else 50)
                } catch (e: InterruptedException) {
                    return@Thread
                }
            }
        }, "LoomMidiOutPump").apply {
            isDaemon = true
            start()
        }
    }

    fun close() {
        midiPumpRunning = false
        midiPumpThread?.interrupt()
        midiPumpThread = null
        midiPumpStarted = false
        midiManagerRef = null
        midiClockOut.close()
        focusedValueJob?.cancel()
        ownJob?.cancel()
    }

    private fun pumpMidiOut() {
        val manager = midiManagerRef ?: return
        val events = nativeLib.fetchMidiEvents()
        if (events.isEmpty()) return

        val tracks = stateSnapshot.tracks
        var i = 0
        while (i + 4 < events.size) {
            val type = events[i]
            val channel = events[i + 1] and 0x0F
            val data1 = events[i + 2] and 0x7F
            val data2 = events[i + 3] and 0x7F
            val trackIdx = events[i + 4]
            i += 5

            val track = tracks.getOrNull(trackIdx)
            val deviceId = track?.midiOutDeviceId

            // Per-track output channel: 1..16 picks that channel, 17 ("All")
            // passes through on channels 1..8 by track index, anything else
            // keeps the channel the native sequencer produced.
            val configured = track?.midiOutChannel ?: 17
            val targetChannel = when {
                configured == 17 -> trackIdx
                configured in 1..16 -> configured - 1
                else -> channel
            }

            val status = (type and 0xF0) or (targetChannel and 0x0F)
            manager.sendMidiTo(
                deviceId,
                byteArrayOf(status.toByte(), data1.toByte(), data2.toByte())
            )
        }
    }

    private fun handleMidiCommand(command: MidiCommand) {
        when (command) {
            is MidiCommand.BankChange -> {
                state = state.copy(currentSequencerBank = command.bank)
            }
            is MidiCommand.TrackVolume -> {
                val newTracks = state.tracks.toMutableList()
                if (command.trackIdx in newTracks.indices) {
                    newTracks[command.trackIdx] = newTracks[command.trackIdx].copy(volume = command.volume)
                    state = state.copy(tracks = newTracks)
                }
            }
            is MidiCommand.ParameterChange -> {
                if (command.parameterId in -103..-100) {
                    val stripIdx = -(command.parameterId + 100)
                    val newValues = state.stripValues.toMutableList()
                    if (stripIdx in newValues.indices) {
                        newValues[stripIdx] = command.value
                        state = state.copy(stripValues = newValues)
                    }
                } else if (command.parameterId in -203..-200) {
                    val knobIdx = -(command.parameterId + 200)
                    val newValues = state.knobValues.toMutableList()
                    if (knobIdx in newValues.indices) {
                        newValues[knobIdx] = command.value
                        state = state.copy(knobValues = newValues)
                    }
                }
            }
            is MidiCommand.Transport -> {
                when (command.action) {
                    "PLAY" -> { state = state.copy(isPlaying = true); nativeLib.setPlaying(true) }
                    "STOP" -> { state = state.copy(isPlaying = false, isRecording = false); nativeLib.setPlaying(false); nativeLib.setIsRecording(false) }
                    "RECORD" -> { val newRec = !state.isRecording; state = state.copy(isRecording = newRec, isPlaying = if (newRec) true else state.isPlaying); nativeLib.setIsRecording(newRec); if (newRec) nativeLib.setPlaying(true) }
                }
                syncMidiClock()
            }
            is MidiCommand.MidiClockTick -> {
                // External clock drives the project tempo; the knob follows so
                // the UI tells the truth while synced.
                if (kotlin.math.abs(state.tempo - command.bpm) > 0.05f) {
                    state = state.copy(tempo = command.bpm)
                    nativeLib.setTempo(command.bpm)
                }
            }
            is MidiCommand.DrumMapLearn -> {
                val idx = command.trackIdx
                if (idx in state.tracks.indices) {
                    val track = state.tracks[idx]
                    // One input note maps to one row: drop any previous binding
                    // for this note before adding the new one.
                    val cleaned = track.drumNoteMap.filterKeys { it != command.note }
                    val updated = cleaned + (command.note to command.row)
                    state = state.copy(
                        tracks = state.tracks.mapIndexed { i, t ->
                            if (i == idx) t.copy(drumNoteMap = updated) else t
                        },
                        drumMapLearnRow = -1,
                        drumMapLearnTrack = -1
                    )
                }
            }
            is MidiCommand.MidiClockTransport -> {
                when (command.action) {
                    "START" -> {
                        nativeLib.setPlaying(true)
                        command.step?.let { nativeLib.jumpToStep(it) }
                        state = state.copy(
                            isPlaying = true,
                            currentStep = command.step ?: 0
                        )
                    }
                    "CONTINUE" -> {
                        nativeLib.setPlaying(true)
                        command.step?.let { nativeLib.jumpToStep(it) }
                        state = state.copy(isPlaying = true)
                    }
                    "STOP" -> {
                        nativeLib.setPlaying(false)
                        nativeLib.setIsRecording(false)
                        state = state.copy(isPlaying = false, isRecording = false)
                    }
                }
                syncMidiClock()
            }
            is MidiCommand.NextTrack -> { state = state.copy(selectedTrackIndex = (state.selectedTrackIndex + 1) % state.tracks.size) }
            is MidiCommand.PreviousTrack -> { 
                val newIdx = if (state.selectedTrackIndex == 0) state.tracks.size - 1 else state.selectedTrackIndex - 1
                state = state.copy(selectedTrackIndex = newIdx) 
            }
            is MidiCommand.SelectTrack -> {
                if (command.trackIdx in state.tracks.indices) {
                    setSelectedTrack(command.trackIdx)
                }
            }
            is MidiCommand.ToggleMidiLearn -> { val nl = !state.midiLearnActive; state = state.copy(midiLearnActive = nl, midiLearnStep = if (nl) 1 else 0, midiLearnSelectedStrip = null) }
            is MidiCommand.MidiLearnSelect -> { if (state.midiLearnActive && state.midiLearnStep == 1) state = state.copy(midiLearnSelectedStrip = command.stripIdx, midiLearnStep = 2) }
            is MidiCommand.MacroValue -> { val mi = command.macroIdx; if (mi in state.macros.indices) { val nm = state.macros.toMutableList(); nm[mi] = nm[mi].copy(value = command.value); state = state.copy(macros = nm) } }
            is MidiCommand.NoteTriggered -> { state = state.copy(lastMidiNote = command.note, lastMidiVelocity = command.velocity) }
            is MidiCommand.StepToggle -> { 
                // We need the toggleStep logic here or accessible. 
                // For now I will manually implement it or leave it as it matches MainActivity.
                // Re-implementing toggleStep logic in VM is better anyway for shared logic.
                val trackIdx = state.selectedTrackIndex
                val track = state.tracks[trackIdx]
                val stepIdx = command.stepIdx
                val isDrum = track.engineType == EngineType.FM_DRUM || track.engineType == EngineType.ANALOG_DRUM
                if (isDrum) {
                    val instIdx = track.selectedFmDrumInstrument
                    val currentDrumSteps = track.drumSteps[instIdx]
                    val step = currentDrumSteps[stepIdx]
                    val newActive = !step.active
                    val newDrumSteps = track.drumSteps.mapIndexed { idx, ds ->
                        if (idx == instIdx) ds.mapIndexed { si, s -> if (si == stepIdx) s.copy(active = newActive) else s }
                        else ds
                    }
                    val finalNotes = if (newActive && step.notes.isEmpty()) listOf(60) else step.notes
                    state = state.copy(tracks = state.tracks.mapIndexed { idx, t -> if (idx == trackIdx) t.copy(drumSteps = newDrumSteps) else t })
                    nativeLib.setStep(trackIdx, stepIdx, newActive, finalNotes.toIntArray(), step.velocity, step.ratchet, step.punch, step.probability, step.gate, step.isSkipped)
                } else {
                    val step = track.steps[stepIdx]
                    val newActive = !step.active
                    val finalNotes = if (newActive && step.notes.isEmpty()) listOf(60) else step.notes
                    val newSteps = track.steps.mapIndexed { si, s -> if (si == stepIdx) s.copy(active = newActive, notes = finalNotes) else s }
                    state = state.copy(tracks = state.tracks.mapIndexed { idx, t -> if (idx == trackIdx) t.copy(steps = newSteps) else t })
                    nativeLib.setStep(trackIdx, stepIdx, newActive, finalNotes.toIntArray(), step.velocity, step.ratchet, step.punch, step.probability, step.gate, step.isSkipped)
                }
            }
        }
    }
}
