package com.brahmadeo.supertonic.tts.engine

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Minimal WAV helpers: write PCM straight to disk and read durations back from headers. */
object Wav {
    data class Info(val sampleRate: Int, val channels: Int, val bitsPerSample: Int, val dataBytes: Long) {
        val durationMs: Long
            get() {
                val bytesPerSec = sampleRate.toLong() * channels * (bitsPerSample / 8).coerceAtLeast(1)
                return if (bytesPerSec <= 0) 0 else dataBytes * 1000L / bytesPerSec
            }
    }

    fun header(dataSize: Int, sampleRate: Int, channels: Int = 1, bitsPerSample: Int = 16): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + dataSize); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(channels.toShort())
            putInt(sampleRate); putInt(byteRate); putShort(blockAlign.toShort()); putShort(bitsPerSample.toShort())
            put("data".toByteArray()); putInt(dataSize)
        }.array()
    }

    /** Writes 16-bit mono PCM as a WAV file. */
    fun writePcm16(file: File, pcm: ByteArray, sampleRate: Int) {
        file.parentFile?.mkdirs()
        BufferedOutputStream(FileOutputStream(file), 64 * 1024).use { out ->
            out.write(header(pcm.size, sampleRate))
            out.write(pcm)
        }
    }

    fun writeSilence(file: File, durationMs: Int, sampleRate: Int = 44100) {
        val samples = sampleRate * durationMs / 1000
        writePcm16(file, ByteArray(samples * 2), sampleRate)
    }

    /** Parses RIFF chunks; tolerates streaming headers whose sizes are 0 or 0xFFFFFFFF. */
    fun read(file: File): Info? = try {
        RandomAccessFile(file, "r").use { raf ->
            val fileLen = raf.length()
            if (fileLen < 12) return null
            val riff = ByteArray(12); raf.readFully(riff)
            if (String(riff, 0, 4) != "RIFF" || String(riff, 8, 4) != "WAVE") return null
            var sampleRate = 0; var channels = 1; var bits = 16
            val hdr = ByteArray(8)
            while (raf.filePointer + 8 <= fileLen) {
                raf.readFully(hdr)
                val id = String(hdr, 0, 4)
                val size = ByteBuffer.wrap(hdr, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                if (id == "fmt ") {
                    val fmt = ByteArray(16); raf.readFully(fmt)
                    val bb = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                    bb.short; channels = bb.short.toInt(); sampleRate = bb.int; bb.int; bb.short; bits = bb.short.toInt()
                    raf.seek(raf.filePointer + (size - 16).coerceAtLeast(0) + (size and 1))
                } else if (id == "data") {
                    val remaining = fileLen - raf.filePointer
                    val dataBytes = if (size == 0L || size == 0xFFFFFFFFL || size > remaining) remaining else size
                    return if (sampleRate > 0) Info(sampleRate, channels, bits, dataBytes) else null
                } else {
                    raf.seek(raf.filePointer + size + (size and 1))
                }
            }
            null
        }
    } catch (_: Exception) {
        null
    }
}
