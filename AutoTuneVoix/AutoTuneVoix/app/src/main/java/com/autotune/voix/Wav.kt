package com.autotune.voix

import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

object Wav {
    fun write(file: File, data: FloatArray, sampleRate: Int) {
        val dataLen = data.size * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray())
        header.putInt(36 + dataLen)
        header.put("WAVE".toByteArray())
        header.put("fmt ".toByteArray())
        header.putInt(16)
        header.putShort(1)            // PCM
        header.putShort(1)            // mono
        header.putInt(sampleRate)
        header.putInt(sampleRate * 2)
        header.putShort(2)
        header.putShort(16)
        header.put("data".toByteArray())
        header.putInt(dataLen)

        FileOutputStream(file).use { out ->
            out.write(header.array())
            val buf = ByteBuffer.allocate(8192 * 2).order(ByteOrder.LITTLE_ENDIAN)
            var i = 0
            while (i < data.size) {
                buf.clear()
                val end = minOf(data.size, i + 8192)
                for (j in i until end) {
                    val v = (data[j].coerceIn(-1f, 1f) * 32767f).toInt()
                    buf.putShort(v.toShort())
                }
                out.write(buf.array(), 0, (end - i) * 2)
                i = end
            }
        }
    }
}
