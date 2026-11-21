package com.groovebox

import javax.sound.sampled.*
import kotlinx.coroutines.*
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DesktopAudioCapture(private val nativeLib: NativeLib) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var targetDataLine: TargetDataLine? = null
    private var captureJob: Job? = null

    fun startCapture() {
        if (captureJob?.isActive == true) return

        try {
            // Standard audio format: 48kHz, 16-bit, Mono, signed, little-endian
            val format = AudioFormat(48000f, 16, 1, true, false)
            val info = DataLine.Info(TargetDataLine::class.java, format)

            if (!AudioSystem.isLineSupported(info)) {
                println("DesktopAudioCapture: Audio format not supported by system.")
                return
            }

            val line = AudioSystem.getLine(info) as TargetDataLine
            line.open(format)
            line.start()
            targetDataLine = line

            captureJob = scope.launch {
                val rawBufSize = maxOf(1024, (line.bufferSize / 4) and -2)
                val byteBuffer = ByteArray(rawBufSize)
                val shortBuffer = ShortArray(rawBufSize / 2)
                val floatBuffer = FloatArray(rawBufSize / 2)
                val byteView = ByteBuffer.wrap(byteBuffer).order(ByteOrder.LITTLE_ENDIAN)

                while (isActive && targetDataLine === line) {
                    val bytesRead = line.read(byteBuffer, 0, byteBuffer.size)
                    val sampleCount = bytesRead / 2
                    if (sampleCount > 0) {
                        byteView.clear()
                        byteView.limit(sampleCount * 2)
                        byteView.asShortBuffer().get(shortBuffer, 0, sampleCount)
                        for (i in 0 until sampleCount) {
                            floatBuffer[i] = shortBuffer[i] / 32768f
                        }
                        val payload = if (sampleCount == floatBuffer.size) {
                            floatBuffer
                        } else {
                            floatBuffer.copyOf(sampleCount)
                        }
                        nativeLib.pushSystemAudioSamples(payload)
                    }
                }
            }
        } catch (e: Exception) {
            println("DesktopAudioCapture: Failed to start capture - ${e.message}")
            e.printStackTrace()
        }
    }
    
    fun stopCapture() {
        captureJob?.cancel()
        captureJob = null
        
        try {
            targetDataLine?.stop()
            targetDataLine?.close()
        } catch (e: Exception) {
            println("DesktopAudioCapture: Error stopping capture - ${e.message}")
        }
        targetDataLine = null
    }
}
