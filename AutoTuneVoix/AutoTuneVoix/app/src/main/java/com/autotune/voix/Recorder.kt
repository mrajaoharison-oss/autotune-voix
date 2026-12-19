package com.autotune.voix

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

class Recorder {
    val sampleRate = 44100
    @Volatile private var running = false
    private var thread: Thread? = null
    private val chunks = ArrayList<ShortArray>()

    @SuppressLint("MissingPermission")
    fun start() {
        chunks.clear()
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val rec = AudioRecord(
            MediaRecorder.AudioSource.MIC, sampleRate,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuf, sampleRate)
        )
        running = true
        thread = Thread {
            val buf = ShortArray(2048)
            rec.startRecording()
            while (running) {
                val r = rec.read(buf, 0, buf.size)
                if (r > 0) chunks.add(buf.copyOf(r))
            }
            rec.stop()
            rec.release()
        }.also { it.start() }
    }

    fun stop(): FloatArray {
        running = false
        thread?.join()
        thread = null
        var total = 0
        for (c in chunks) total += c.size
        val out = FloatArray(total)
        var pos = 0
        for (c in chunks) {
            for (v in c) out[pos++] = v / 32768f
        }
        chunks.clear()
        return out
    }
}
