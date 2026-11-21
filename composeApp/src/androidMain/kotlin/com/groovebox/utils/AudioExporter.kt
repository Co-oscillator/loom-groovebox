package com.groovebox.utils

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

actual object AudioExporter {
    private const val TIMEOUT_US = 10000L

    actual fun encodeToAAC(pcmData: FloatArray, outputPath: String, sampleRate: Int, bitrate: Int) {
        if (sampleRate <= 0) return
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, 1)
        format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)

        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            muxer = MediaMuxer(outputPath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var trackIndex = -1
            val bufferInfo = MediaCodec.BufferInfo()

            var sampleCursor = 0
            var inputFinished = false
            var outputFinished = false
            var scratch = ByteArray(4096)

            while (!outputFinished) {
                if (!inputFinished) {
                    val inputIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)!!
                        inputBuffer.clear()
                        val remainingSamples = pcmData.size - sampleCursor
                        if (remainingSamples <= 0) {
                            val ptsUs = (sampleCursor.toLong() * 1_000_000L) / sampleRate
                            codec.queueInputBuffer(inputIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputFinished = true
                        } else {
                            val maxSamples = inputBuffer.capacity() / 2
                            val count = minOf(remainingSamples, maxSamples)
                            val byteCount = count * 2
                            if (scratch.size < byteCount) scratch = ByteArray(byteCount)
                            val bb = ByteBuffer.wrap(scratch, 0, byteCount).order(ByteOrder.nativeOrder())
                            for (i in 0 until count) {
                                val s = (pcmData[sampleCursor + i] * 32767f).coerceIn(-32768f, 32767f).toInt().toShort()
                                bb.putShort(s)
                            }
                            inputBuffer.put(scratch, 0, byteCount)
                            val ptsUs = (sampleCursor.toLong() * 1_000_000L) / sampleRate
                            sampleCursor += count
                            codec.queueInputBuffer(inputIndex, 0, byteCount, ptsUs, 0)
                        }
                    }
                }

                val outputIndex = codec.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                if (outputIndex >= 0) {
                    val outputBuffer = codec.getOutputBuffer(outputIndex)!!
                    val isCodecConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (trackIndex != -1 && !isCodecConfig && bufferInfo.size > 0) {
                        outputBuffer.position(bufferInfo.offset)
                        outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                        muxer.writeSampleData(trackIndex, outputBuffer, bufferInfo)
                    }
                    codec.releaseOutputBuffer(outputIndex, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputFinished = true
                    }
                } else if (outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    trackIndex = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    muxerStarted = true
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
        }
    }

    actual fun encodeToFLAC(pcmData: FloatArray, outputPath: String, sampleRate: Int) {
        if (sampleRate <= 0) return
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_FLAC, sampleRate, 1)
        format.setInteger(MediaFormat.KEY_FLAC_COMPRESSION_LEVEL, 5)

        var codec: MediaCodec? = null
        var fos: FileOutputStream? = null

        try {
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_FLAC).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            fos = File(outputPath).outputStream()
            val bufferInfo = MediaCodec.BufferInfo()

            var sampleCursor = 0
            var inputFinished = false
            var outputFinished = false
            var scratch = ByteArray(4096)

            while (!outputFinished) {
                if (!inputFinished) {
                    val inputIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inputIndex >= 0) {
                        val inputBuffer = codec.getInputBuffer(inputIndex)!!
                        inputBuffer.clear()
                        val remainingSamples = pcmData.size - sampleCursor
                        if (remainingSamples <= 0) {
                            val ptsUs = (sampleCursor.toLong() * 1_000_000L) / sampleRate
                            codec.queueInputBuffer(inputIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputFinished = true
                        } else {
                            val maxSamples = inputBuffer.capacity() / 2
                            val count = minOf(remainingSamples, maxSamples)
                            val byteCount = count * 2
                            if (scratch.size < byteCount) scratch = ByteArray(byteCount)
                            val bb = ByteBuffer.wrap(scratch, 0, byteCount).order(ByteOrder.nativeOrder())
                            for (i in 0 until count) {
                                val s = (pcmData[sampleCursor + i] * 32767f).coerceIn(-32768f, 32767f).toInt().toShort()
                                bb.putShort(s)
                            }
                            inputBuffer.put(scratch, 0, byteCount)
                            val ptsUs = (sampleCursor.toLong() * 1_000_000L) / sampleRate
                            sampleCursor += count
                            codec.queueInputBuffer(inputIndex, 0, byteCount, ptsUs, 0)
                        }
                    }
                }

                val outputIndex = codec.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                if (outputIndex >= 0) {
                    val outputBuffer = codec.getOutputBuffer(outputIndex)!!
                    if (bufferInfo.size > 0) {
                        outputBuffer.position(bufferInfo.offset)
                        outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                        val chunk = ByteArray(bufferInfo.size)
                        outputBuffer.get(chunk)
                        fos.write(chunk)
                    }
                    codec.releaseOutputBuffer(outputIndex, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputFinished = true
                    }
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { fos?.close() }
        }
    }
}
