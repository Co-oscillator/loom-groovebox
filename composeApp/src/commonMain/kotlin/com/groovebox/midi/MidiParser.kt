package com.groovebox.midi

import com.groovebox.StepState
import com.groovebox.TrackState
import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * A lightweight Standard MIDI File (SMF) parser for extracting sequence data.
 */
object MidiParser {
    private const val MAX_MIDI_FILE_BYTES = 5 * 1024 * 1024

    fun parseMidiToTrackState(inputStream: InputStream, targetTrack: TrackState): TrackState? {
        try {
            val bytes = readBoundedBytes(inputStream, MAX_MIDI_FILE_BYTES) ?: return null
            if (bytes.size < 14) return null

            // Check MThd header
            if (bytes[0].toInt() != 'M'.code || bytes[1].toInt() != 'T'.code ||
                bytes[2].toInt() != 'h'.code || bytes[3].toInt() != 'd'.code) return null

            val headerLength = readInt32(bytes, 4)
            if (headerLength < 6 || 8L + headerLength > bytes.size) return null
            val division = readInt16(bytes, 12) // PPQN (SMPTE has bit 15 set: >= 0x8000)
            if (division <= 0 || (division and 0x8000) != 0) return null

            val offsetInit = 8 + headerLength
            var trackOffset = offsetInit
            var offset = offsetInit

            // Scan for the first MTrk that contains actual Note On events
            var trackFound = false
            while (trackOffset >= 0 && trackOffset <= bytes.size - 8) {
                if (bytes[trackOffset].toInt() == 'M'.code && bytes[trackOffset + 1].toInt() == 'T'.code &&
                    bytes[trackOffset + 2].toInt() == 'r'.code && bytes[trackOffset + 3].toInt() == 'k'.code) {

                    val trackLen = readInt32(bytes, trackOffset + 4)
                    if (trackLen < 0) return null
                    val dataStart = trackOffset + 8
                    val dataEnd = minOf(bytes.size, (dataStart.toLong() + trackLen).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                    if (hasNoteEvents(bytes, dataStart, dataEnd)) {
                        offset = trackOffset
                        trackFound = true
                        break
                    }
                    val nextOffset = dataStart.toLong() + trackLen
                    if (nextOffset <= trackOffset || nextOffset > bytes.size) break
                    trackOffset = nextOffset.toInt()
                } else {
                    trackOffset++
                }
            }

            if (!trackFound) return null

            val trackLength = readInt32(bytes, offset + 4)
            if (trackLength < 0) return null
            val trackDataStart = offset + 8
            val trackDataEnd = minOf(bytes.size, (trackDataStart.toLong() + trackLength).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())

            var currentOffset = trackDataStart
            var currentTick = 0L
            var maxStepEncountered = 0

            val activeNotes = mutableMapOf<Int, Long>() // Note number -> Start Tick
            val activeVelocities = mutableMapOf<Int, Int>()

            val melodicSteps = Array(64) { mutableListOf<MidiNoteEvent>() }
            val drumSteps = Array(16) { Array(64) { mutableListOf<MidiNoteEvent>() } } // 16 lanes

            var lastStatus = 0

            while (currentOffset < trackDataEnd && currentOffset < bytes.size) {
                // Read Delta-Time
                val (deltaTime, vlqLen) = readVLQ(bytes, currentOffset, trackDataEnd)
                if (vlqLen <= 0) break
                currentOffset += vlqLen
                currentTick += deltaTime
                if (currentOffset >= trackDataEnd) break

                var status = bytes[currentOffset].toInt() and 0xFF
                if (status < 0x80) {
                    if (lastStatus == 0) break
                    status = lastStatus // Running status
                } else {
                    currentOffset++
                    if (status < 0xF0) lastStatus = status
                }
                if (currentOffset > trackDataEnd) break

                val eventType = status and 0xF0

                when (eventType) {
                    0x80 -> { // Note Off
                        if (currentOffset + 2 > trackDataEnd) break
                        val note = bytes[currentOffset++].toInt() and 0x7F
                        currentOffset++ // vel
                        val step = processNoteOff(note, currentTick, activeNotes, activeVelocities, division, melodicSteps, drumSteps)
                        if (step != -1) maxStepEncountered = maxOf(maxStepEncountered, step)
                    }
                    0x90 -> { // Note On
                        if (currentOffset + 2 > trackDataEnd) break
                        val note = bytes[currentOffset++].toInt() and 0x7F
                        val vel = bytes[currentOffset++].toInt() and 0x7F
                        if (vel > 0) {
                            activeNotes[note] = currentTick
                            activeVelocities[note] = vel
                        } else {
                            val step = processNoteOff(note, currentTick, activeNotes, activeVelocities, division, melodicSteps, drumSteps)
                            if (step != -1) maxStepEncountered = maxOf(maxStepEncountered, step)
                        }
                    }
                    0xA0, 0xB0, 0xE0 -> {
                        if (currentOffset + 2 > trackDataEnd) break
                        currentOffset += 2
                    }
                    0xC0, 0xD0 -> {
                        if (currentOffset + 1 > trackDataEnd) break
                        currentOffset += 1
                    }
                    0xF0 -> { // System Exclusive or Meta
                        if (status == 0xFF) {
                            if (currentOffset + 1 > trackDataEnd) break
                            currentOffset++ // meta type
                            val (len, lLen) = readVLQ(bytes, currentOffset, trackDataEnd)
                            if (lLen <= 0 || len < 0) break
                            val adv = lLen.toLong() + len
                            if (currentOffset + adv > trackDataEnd) break
                            currentOffset += adv.toInt()
                        } else if (status == 0xF0 || status == 0xF7) {
                            val (len, lLen) = readVLQ(bytes, currentOffset, trackDataEnd)
                            if (lLen <= 0 || len < 0) break
                            val adv = lLen.toLong() + len
                            if (currentOffset + adv > trackDataEnd) break
                            currentOffset += adv.toInt()
                        } else {
                            break
                        }
                    }
                }
            }

            // Map our array of events to StepState
            val finalMelodicSteps = List(64) { i ->
                val events = melodicSteps[i]
                if (events.isEmpty()) {
                    StepState()
                } else {
                    StepState(
                        active = true,
                        notes = events.map { it.note },
                        velocity = events.maxOf { it.velocity },
                        gate = events.maxOf { it.gate }
                    )
                }
            }

            val finalDrumSteps = List(16) { drumIdx ->
                List(64) { stepIdx ->
                    val events = drumSteps[drumIdx][stepIdx]
                    if (events.isEmpty()) {
                        StepState()
                    } else {
                        StepState(
                            active = true,
                            notes = listOf(60 + drumIdx),
                            velocity = events.maxOf { it.velocity },
                            gate = events.maxOf { it.gate }
                        )
                    }
                }
            }

            // Dynamically set page count based on max note position
            val numPages = ((maxStepEncountered + 16) / 16).coerceIn(1, 4)

            return targetTrack.copy(
                steps = finalMelodicSteps,
                drumSteps = finalDrumSteps,
                numPages = numPages,
                stepsPerPage = 16,
                patternLength = numPages * 16
            )
        } catch (e: Exception) {
            return null
        }
    }

    private fun readBoundedBytes(inputStream: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = inputStream.read(buf)
            if (n < 0) break
            total += n
            if (total > maxBytes) return null
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private data class MidiNoteEvent(val note: Int, val velocity: Float, val gate: Float)

    private fun hasNoteEvents(bytes: ByteArray, start: Int, end: Int): Boolean {
        var current = start
        var lastStatus = 0
        val limit = minOf(end, bytes.size)
        while (current < limit) {
            val (_, vlqLen) = readVLQ(bytes, current, limit)
            if (vlqLen <= 0) break
            current += vlqLen
            if (current >= limit) break

            var status = bytes[current].toInt() and 0xFF
            if (status < 0x80) {
                if (lastStatus == 0) break
                status = lastStatus
            } else {
                current++
                if (status < 0xF0) lastStatus = status
            }

            val eventType = status and 0xF0
            if (eventType == 0x90) {
                if (current + 1 < limit) {
                    val vel = bytes[current + 1].toInt() and 0x7F
                    if (vel > 0) return true
                }
            }

            when (eventType) {
                0x80, 0x90, 0xA0, 0xB0, 0xE0 -> {
                    if (current + 2 > limit) break
                    current += 2
                }
                0xC0, 0xD0 -> {
                    if (current + 1 > limit) break
                    current += 1
                }
                0xF0 -> {
                    if (status == 0xFF) {
                        if (current + 1 > limit) break
                        current++ // skip type
                        val (len, lLen) = readVLQ(bytes, current, limit)
                        if (lLen <= 0 || len < 0 || current + lLen.toLong() + len > limit) break
                        current += lLen + len
                    } else if (status == 0xF0 || status == 0xF7) {
                        val (len, lLen) = readVLQ(bytes, current, limit)
                        if (lLen <= 0 || len < 0 || current + lLen.toLong() + len > limit) break
                        current += lLen + len
                    } else {
                        break
                    }
                }
            }
        }
        return false
    }

    private fun processNoteOff(
        note: Int,
        endTick: Long,
        activeNotes: MutableMap<Int, Long>,
        activeVelocities: MutableMap<Int, Int>,
        division: Int,
        melodicSteps: Array<MutableList<MidiNoteEvent>>,
        drumSteps: Array<Array<MutableList<MidiNoteEvent>>>
    ): Int {
        val startTick = activeNotes.remove(note) ?: return -1
        val vel = activeVelocities.remove(note) ?: 100

        val startStepLong = (startTick * 4L) / division
        if (startStepLong < 0L || startStepLong >= 64L) return -1
        val startStep = startStepLong.toInt()

        val ticksPerStep = division / 4.0
        if (ticksPerStep <= 0.0) return -1
        val durationInSteps = (endTick - startTick) / ticksPerStep

        val event = MidiNoteEvent(
            note = note,
            velocity = (vel / 127.0f).coerceIn(0.01f, 1.0f),
            gate = durationInSteps.toFloat().coerceIn(0.1f, 8.0f)
        )

        // Melodic mapping (all notes)
        melodicSteps[startStep].add(event)

        // Drum mapping (General MIDI / Common maps to 8 lanes)
        val drumLane = when (note) {
            35, 36 -> 0 // Kick
            38, 40 -> 1 // Snare
            41, 43 -> 2 // Toms
            42, 44 -> 3 // Closed HH / Pedal
            46 -> 4 // Open HH
            49, 51 -> 5 // Cymbal / Ride
            37, 39, 56 -> 6 // Percussion (Side Stick, Clap, Cowbell)
            else -> if (note in 60..67) note - 60 else -1 // Fallback to Loom's own 60-67 mapping
        }

        if (drumLane in 0..15) {
            drumSteps[drumLane][startStep].add(event)
        }

        return startStep
    }

    private fun readInt16(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)
    }

    private fun readInt32(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)
    }

    private fun readVLQ(bytes: ByteArray, offset: Int, limit: Int): Pair<Int, Int> {
        var value = 0
        var len = 0
        var i = offset
        while (i < limit && len < 4) {
            val b = bytes[i++].toInt() and 0xFF
            value = (value shl 7) or (b and 0x7F)
            len++
            if ((b and 0x80) == 0) break
        }
        return value to len
    }
}
