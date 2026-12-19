package com.autotune.voix

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder

/** Décode n'importe quel fichier audio (mp3, m4a, wav, ogg...) en mono flottant. */
object AudioDecoder {
    fun decode(ctx: Context, uri: Uri): Pair<FloatArray, Int> {
        val ex = MediaExtractor()
        ex.setDataSource(ctx, uri, null)
        var idx = -1
        var fmt: MediaFormat? = null
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                idx = i; fmt = f; break
            }
        }
        if (idx < 0 || fmt == null) throw IllegalArgumentException("Aucune piste audio trouvée")
        ex.selectTrack(idx)

        val mime = fmt.getString(MediaFormat.KEY_MIME)!!
        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(fmt, null, null, 0)
        codec.start()

        var sr = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val info = MediaCodec.BufferInfo()
        var out = FloatArray(sr * 60)
        var count = 0
        var inputDone = false
        var outputDone = false

        while (!outputDone) {
            if (!inputDone) {
                val ib = codec.dequeueInputBuffer(10000)
                if (ib >= 0) {
                    val buf = codec.getInputBuffer(ib)!!
                    val sz = ex.readSampleData(buf, 0)
                    if (sz < 0) {
                        codec.queueInputBuffer(ib, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(ib, 0, sz, ex.sampleTime, 0)
                        ex.advance()
                    }
                }
            }
            val ob = codec.dequeueOutputBuffer(info, 10000)
            if (ob >= 0) {
                val buf = codec.getOutputBuffer(ob)!!
                buf.position(info.offset)
                buf.limit(info.offset + info.size)
                val sb = buf.order(ByteOrder.nativeOrder()).asShortBuffer()
                val frames = sb.remaining() / ch
                if (count + frames > out.size) out = out.copyOf(maxOf(out.size * 2, count + frames))
                for (i in 0 until frames) {
                    var acc = 0f
                    for (c in 0 until ch) acc += sb.get() / 32768f
                    out[count++] = acc / ch
                }
                codec.releaseOutputBuffer(ob, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            } else if (ob == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val nf = codec.outputFormat
                sr = nf.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                ch = nf.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            }
        }
        codec.stop()
        codec.release()
        ex.release()
        return Pair(out.copyOf(count), sr)
    }
}
