package com.autotune.voix

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class ScaleType(val label: String, val steps: IntArray) {
    CHROMATIC("Chromatique", intArrayOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)),
    MAJOR("Majeure", intArrayOf(0, 2, 4, 5, 7, 9, 11)),
    MINOR("Mineure", intArrayOf(0, 2, 3, 5, 7, 8, 10)),
    PENTA_MAJOR("Pentatonique majeure", intArrayOf(0, 2, 4, 7, 9)),
    PENTA_MINOR("Pentatonique mineure", intArrayOf(0, 3, 5, 7, 10)),
    BLUES("Blues", intArrayOf(0, 3, 5, 6, 7, 10))
}

/**
 * keyRoot : 0 = Do, 1 = Do#, ... 11 = Si
 * speedMs : vitesse de correction (0 = instantané / effet robot, 200 = très doux)
 * amount  : 0..1, intensité de la correction
 */
class TuneParams(val keyRoot: Int, val scale: ScaleType, val speedMs: Float, val amount: Float)

/**
 * Auto-tune hors-ligne :
 *  1. détection de hauteur YIN (toutes les 10 ms)
 *  2. quantification sur la gamme choisie + lissage selon la vitesse
 *  3. décalage de hauteur par TD-PSOLA (conserve le timbre / les formants)
 */
object AutoTuneEngine {
    private const val W = 1024

    fun process(input: FloatArray, sr: Int, p: TuneParams, progress: (Float) -> Unit): FloatArray {
        val n = input.size
        val dec = 2
        val sd = sr / dec
        val tauMin = max(2, sd / 800)
        val tauMax = sd / 70
        val hopD = max(1, (sd * 0.010f).toInt())
        val hop = hopD * dec
        val ds = FloatArray(n / dec) { i -> (input[2 * i] + input[2 * i + 1]) * 0.5f }
        val span = W + tauMax
        val frames = if (ds.size >= span) (ds.size - span) / hopD + 1 else 0
        if (frames < 3) return input.copyOf()

        // ---------- 1. Détection de hauteur ----------
        val per = FloatArray(frames) // période en échantillons d'origine, 0 = non voisé
        val d = FloatArray(tauMax + 2)
        for (k in 0 until frames) {
            val s = k * hopD
            var e = 0f
            for (j in 0 until W) e += ds[s + j] * ds[s + j]
            if (sqrt(e / W) > 0.004f) {
                val t = yinPeriod(ds, s, tauMin, tauMax, d)
                if (t > 0f) per[k] = t * dec
            }
            if (k % 40 == 0) progress(0.5f * k / frames)
        }

        // filtre médian (supprime les sauts d'octave et les trames isolées)
        val f = FloatArray(frames)
        val tmp = FloatArray(5)
        for (k in 0 until frames) {
            if (per[k] == 0f) continue
            var c = 0
            for (j in max(0, k - 2)..min(frames - 1, k + 2)) {
                if (per[j] > 0f) tmp[c++] = per[j]
            }
            if (c >= 3) {
                java.util.Arrays.sort(tmp, 0, c)
                f[k] = tmp[c / 2]
            }
        }

        // ---------- 2. Contour de correction ----------
        val hopMs = hop * 1000f / sr
        val alpha = if (p.speedMs < 1f) 1f else 1f - exp(-hopMs / p.speedMs)
        val corr = FloatArray(frames)
        var s = 0f
        var prev = false
        for (k in 0 until frames) {
            if (f[k] > 0f) {
                val freq = sr / f[k]
                val m = 69f + 12f * log2(freq / 440f)
                val target = nearestNote(m, p)
                val c = ((target - m) * p.amount).coerceIn(-6f, 6f)
                s = if (!prev) c else s + alpha * (c - s)
                corr[k] = s
                prev = true
            } else {
                corr[k] = 0f
                prev = false
            }
        }

        // ---------- 3. Repères de hauteur (pitch marks) ----------
        val c0 = (span / 2) * dec
        fun frameAt(t: Int): Int = ((t - c0).toFloat() / hop).roundToInt().coerceIn(0, frames - 1)

        val markList = ArrayList<Int>()
        var k = 0
        while (k < frames) {
            if (f[k] <= 0f) { k++; continue }
            var kb = k
            while (kb + 1 < frames && f[kb + 1] > 0f) kb++
            val start = max(0, c0 + k * hop - hop / 2)
            val end = min(n - 1, c0 + kb * hop + hop / 2)
            if (start >= end) { k = kb + 1; continue }
            var period = f[k]
            var best = start
            var bv = -Float.MAX_VALUE
            val lim = min(end, start + period.toInt())
            for (i in start..lim) if (input[i] > bv) { bv = input[i]; best = i }
            markList.add(best)
            var last = best
            while (true) {
                val pl = f[frameAt(last)]
                if (pl > 0f) period = pl
                val lo = last + (0.8f * period).toInt()
                val hi = min(n - 1, last + (1.2f * period).toInt())
                if (lo > end || lo >= hi) break
                var b2 = lo
                var v2 = -Float.MAX_VALUE
                for (i in lo..hi) if (input[i] > v2) { v2 = input[i]; b2 = i }
                markList.add(b2)
                last = b2
            }
            k = kb + 1
        }
        if (markList.isEmpty()) return input.copyOf()
        markList.sort()
        val marks = markList.distinct().toIntArray()

        fun nearestMark(t: Int): Int {
            var lo = 0
            var hi = marks.size - 1
            while (lo < hi) {
                val mid = (lo + hi) / 2
                if (marks[mid] < t) lo = mid + 1 else hi = mid
            }
            return if (lo > 0 && t - marks[lo - 1] <= marks[lo] - t) marks[lo - 1] else marks[lo]
        }

        fun corrAt(t: Int): Float {
            val u = ((t - c0).toFloat() / hop).coerceIn(0f, (frames - 1).toFloat())
            val k0 = u.toInt()
            val k1 = min(frames - 1, k0 + 1)
            val fr = u - k0
            return corr[k0] * (1f - fr) + corr[k1] * fr
        }

        // ---------- 4. Synthèse PSOLA ----------
        val out = FloatArray(n)
        val ws = FloatArray(n)
        val unvoicedP = max(8, (sr * 0.010f).toInt())
        var ts = 0.0
        var counter = 0
        while (ts < n) {
            val tsI = ts.roundToInt().coerceIn(0, n - 1)
            val kk = frameAt(tsI)
            var gp: Int
            var ta: Int
            var step: Double
            if (f[kk] > 0f) {
                gp = f[kk].roundToInt()
                ta = nearestMark(tsI)
                val r = 2.0.pow(corrAt(tsI) / 12.0)
                if (abs(ta - tsI) > gp) {
                    ta = tsI
                    gp = unvoicedP
                    step = gp.toDouble()
                } else {
                    step = gp / r
                }
            } else {
                gp = unvoicedP
                ta = tsI
                step = gp.toDouble()
            }
            for (j in -gp..gp) {
                val src = ta + j
                val dst = tsI + j
                if (src < 0 || src >= n || dst < 0 || dst >= n) continue
                val w = 0.5f * (1f + cos(PI.toFloat() * j / gp))
                out[dst] += input[src] * w
                ws[dst] += w
            }
            ts += max(1.0, step)
            counter++
            if (counter % 400 == 0) progress(0.5f + 0.5f * (ts / n).toFloat())
        }

        var peak = 0f
        for (i in 0 until n) {
            out[i] = if (ws[i] > 0.05f) out[i] / ws[i] else input[i]
            peak = max(peak, abs(out[i]))
        }
        if (peak > 0.99f) {
            val g = 0.99f / peak
            for (i in 0 until n) out[i] *= g
        }
        progress(1f)
        return out
    }

    private fun nearestNote(m: Float, p: TuneParams): Float {
        val base = m.roundToInt()
        var best = base.toFloat()
        var bd = Float.MAX_VALUE
        for (nn in base - 3..base + 3) {
            val deg = ((nn - p.keyRoot) % 12 + 12) % 12
            if (p.scale.steps.contains(deg)) {
                val dd = abs(nn - m)
                if (dd < bd) { bd = dd; best = nn.toFloat() }
            }
        }
        return best
    }

    /** Algorithme YIN : renvoie la période (en échantillons décimés) ou 0 si non voisé. */
    private fun yinPeriod(x: FloatArray, s: Int, tauMin: Int, tauMax: Int, d: FloatArray): Float {
        var run = 0f
        d[0] = 1f
        for (tau in 1..tauMax) {
            var sum = 0f
            for (j in 0 until W) {
                val diff = x[s + j] - x[s + j + tau]
                sum += diff * diff
            }
            run += sum
            d[tau] = if (run > 0f) sum * tau / run else 1f
        }
        var tau = tauMin
        while (tau < tauMax) {
            if (d[tau] < 0.15f) {
                while (tau + 1 < tauMax && d[tau + 1] < d[tau]) tau++
                val a = d[tau - 1]
                val b = d[tau]
                val c = d[tau + 1]
                val den = a - 2f * b + c
                val shift = if (abs(den) > 1e-9f) 0.5f * (a - c) / den else 0f
                return tau + shift
            }
            tau++
        }
        return 0f
    }
}
