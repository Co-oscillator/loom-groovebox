package com.groovebox.midi

actual class EmpledManager(private val midiManager: MidiManager) {
    
    enum class PageColor(val r: Int, val g: Int, val b: Int) {
        PLAYING(255, 0, 255),    // Purple
        SEQUENCING(0, 255, 0),  // Green
        PARAMETERS(255, 165, 0), // Orange
        EFFECTS(0, 0, 255),     // Blue
        ROUTING(255, 255, 0),   // Yellow
        SETTINGS(128, 128, 128) // Gray
    }

    private val lastPadColors = IntArray(16) { -1 }
    private val lastSeqColors = IntArray(32) { -1 }
    private val hsvScratch = FloatArray(3)

    actual fun updatePadColor(padIndex: Int, r: Int, g: Int, b: Int) {
        if (padIndex !in 0..15) return
        if (!midiManager.hasOutputDevices()) return
        val colorValue = getBestColorIndex(r, g, b)
        if (lastPadColors[padIndex] == colorValue) return
        lastPadColors[padIndex] = colorValue

        val note = (48 + padIndex).toByte()
        val cByte = colorValue.toByte()
        midiManager.sendMidi(byteArrayOf(0x90.toByte(), note, cByte))
        midiManager.sendMidi(byteArrayOf(0xB0.toByte(), note, cByte))
    }

    /**
     * Specialized LED update for sequencing pads which are in CC mode (CC 24-55)
     */
    actual fun updateSequencerPadColor(padIndex: Int, r: Int, g: Int, b: Int, bankIdx: Int) {
        if (padIndex !in 0..15) return
        if (!midiManager.hasOutputDevices()) return
        val ccNum = (bankIdx - 1) * 16 + 24 + padIndex
        if (ccNum !in 24..55) return
        val ccIdx = ccNum - 24

        val colorValue = getBestColorIndex(r, g, b)
        if (lastSeqColors[ccIdx] != colorValue) {
            lastSeqColors[ccIdx] = colorValue
            val ccByte = ccNum.toByte()
            val cByte = colorValue.toByte()
            midiManager.sendMidi(byteArrayOf(0x90.toByte(), ccByte, cByte))
            midiManager.sendMidi(byteArrayOf(0xB0.toByte(), ccByte, cByte))
        }

        // 2. ALSO send to the base PHYSICAL pad address (48-63)
        // Some devices always map LEDs to physical pad IDs regardless of MIDI mapping config
        updatePadColor(padIndex, r, g, b)
    }

    actual fun updatePadColorCompose(padIndex: Int, color: androidx.compose.ui.graphics.Color) {
        updatePadColor(
            padIndex,
            (color.red * color.alpha * 255).toInt(),
            (color.green * color.alpha * 255).toInt(),
            (color.blue * color.alpha * 255).toInt()
        )
    }

    actual fun updateSequencerPadColorCompose(padIndex: Int, color: androidx.compose.ui.graphics.Color, bankIdx: Int) {
        updateSequencerPadColor(
            padIndex,
            (color.red * color.alpha * 255).toInt(),
            (color.green * color.alpha * 255).toInt(),
            (color.blue * color.alpha * 255).toInt(),
            bankIdx
        )
    }

    fun updatePadColors(page: PageColor) {
         repeat(16) { pad ->
             updatePadColor(pad, page.r, page.g, page.b)
         }
    }

    /**
     * Maps RGB to the Avatar EMP16 color index (1-16)
     */
    private fun getBestColorIndex(r: Int, g: Int, b: Int): Int {
        android.graphics.Color.RGBToHSV(r, g, b, hsvScratch)
        val hue = hsvScratch[0]
        val sat = hsvScratch[1]
        val value = hsvScratch[2]

        if (value < 0.05f) return 0 // OFF
        if (sat < 0.15f) return 16 // WHITE
        
        return when {
            hue in 0f..15f || hue > 345f -> 1 // RED
            hue in 15f..35f -> 4 // ORANGE
            hue in 35f..65f -> 6 // YELLOW
            hue in 65f..90f -> 8 // MAY GREEN
            hue in 90f..150f -> 2 // GREEN
            hue in 150f..170f -> 7 // BLUE GREEN
            hue in 170f..200f -> 9 // LIGHT CYAN
            hue in 200f..250f -> 3 // BLUE
            hue in 250f..280f -> 10 // PURPLE
            hue in 280f..310f -> 13 // PEARL VIOLET
            hue in 310f..345f -> 11 // ANCIENT PINK
            else -> 16
        }
    }

    /**
     * Enabling external feedback mode (Donner/Avatar specific heartbeat/handshake)
     */
    actual fun sendHandshake() {
        lastPadColors.fill(-1)
        lastSeqColors.fill(-1)
        if (!midiManager.hasOutputDevices()) return
        // 1. MIDI Identity Request (Often triggers a response or wakes up the device)
        midiManager.sendMidi(byteArrayOf(0xF0.toByte(), 0x7E, 0x7F, 0x06, 0x01, 0xF7.toByte()))

        // 2. Worlde / Panda / EasyControl Handshake (Common EMP16 OEM)
        // MCC Control Mode?
        midiManager.sendMidi(byteArrayOf(0xF0.toByte(), 0x7F, 0x7F, 0x06, 0x05, 0xF7.toByte()))
        
        // 3. Mackie Control Universal (MCU) Enable
        midiManager.sendMidi(byteArrayOf(0xF0.toByte(), 0x00, 0x00, 0x66, 0x14, 0x0C, 0x01, 0xF7.toByte()))

        /**
         * REDUCED NOISE: Removed the 16-channel CC 127 broadcast which was causing
         * significant start-up MIDI events and potential loopback saturation.
         */
        
        // 4. Donner/Avatar specific "Enable External LED" SysEx
        val sysexEnable = byteArrayOf(
            0xF0.toByte(), 0x00, 0x20, 0x6B, 
            0x7F.toByte(), 0x42, 0x02, 0x00, 0x01, 
            0xF7.toByte()
        )
        midiManager.sendMidi(sysexEnable)
    }

}
