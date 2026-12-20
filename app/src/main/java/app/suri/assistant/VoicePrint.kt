package app.suri.assistant

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Voice-print — a Kotlin port of the kit's voice_lock.py (same filterbank,
 * same statistics, same JSON). A biometric GATE: it recognizes the enrolled
 * speaker; it cannot clone or reconstruct a voice. The FFT is zero-padded
 * to 512 (radix-2) where Python uses 401-point rfft — enroll and verify
 * always use the same transform, so the print is internally consistent.
 */
object VoicePrint {
    const val SR = 16000
    private const val FRAME = 400                            // 25 ms
    private const val STRIDE = 160                           // 10 ms
    private const val N_MELS = 24
    private const val N_COEFFS = 13
    private const val N_FFT = 512
    private const val N_BINS = N_FFT / 2 + 1                // 257
    private const val F_MIN = 60.0
    private const val F_MAX = 7600.0
    private const val PREEMPH = 0.97
    private const val DIM = 2 * (N_COEFFS - 1)              // mean+std, no c0

    private val hamming = DoubleArray(FRAME) { i ->
        0.54 - 0.46 * cos(2.0 * PI * i / (FRAME - 1))
    }
    private val melFb: Array<DoubleArray> by lazy { buildMelFb() }
    private val dct: Array<DoubleArray> by lazy { buildDct() }

    // --- math ------------------------------------------------------------
    private fun hzToMel(f: Double) = 2595.0 * log10(1.0 + f / 700.0)
    private fun melToHz(m: Double) = 700.0 * (Math.pow(10.0, m / 2595.0) - 1.0)

    private fun buildMelFb(): Array<DoubleArray> {
        val pts = DoubleArray(N_MELS + 2) { i ->
            melToHz(hzToMel(F_MIN) + (hzToMel(F_MAX) - hzToMel(F_MIN)) * i / (N_MELS + 1))
        }
        val bins = IntArray(N_MELS + 2) { i ->
            (pts[i] / SR * N_FFT).toInt().coerceIn(0, N_BINS - 1)
        }
        val fb = Array(N_MELS) { DoubleArray(N_BINS) }
        for (i in 0 until N_MELS) {
            val a = bins[i]; val b = maxOf(bins[i + 1], a + 1)
            val c = maxOf(bins[i + 2], b + 1)
            for (k in a until b) fb[i][k] = (k - a).toDouble() / (b - a)
            for (k in b until c) fb[i][k] = 1.0 - (k - b).toDouble() / (c - b)
        }
        return fb
    }

    private fun buildDct(): Array<DoubleArray> =
        Array(N_COEFFS) { k ->
            DoubleArray(N_MELS) { m -> cos(PI * k * (m + 0.5) / N_MELS) }
        }

    private fun fft(re: DoubleArray, im: DoubleArray) {  // in-place radix-2
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wr = cos(ang); val wi = sin(ang)
            for (i in 0 until n step len) {
                var cwr = 1.0; var cwi = 0.0
                for (k in 0 until len / 2) {
                    val a = i + k; val b = a + len / 2
                    val vr = re[b] * cwr - im[b] * cwi
                    val vi = re[b] * cwi + im[b] * cwr
                    re[b] = re[a] - vr; im[b] = im[a] - vi
                    re[a] += vr; im[a] += vi
                    val nwr = cwr * wr - cwi * wi
                    cwi = cwr * wi + cwi * wr; cwr = nwr
                }
            }
            len = len shl 1
        }
    }

    /** Speaker signature: MFCC mean+std over frames (c0 dropped), L2 norm. */
    fun features(pcm: ShortArray): DoubleArray? {
        if (pcm.size < FRAME) return null
        // pre-emphasis: y[i] = s[i] - a*s[i-1] on the RAW previous sample
        val x = DoubleArray(pcm.size)
        x[0] = pcm[0].toDouble() / 32768.0
        for (i in 1 until pcm.size) {
            x[i] = (pcm[i].toDouble() / 32768.0) -
                PREEMPH * (pcm[i - 1].toDouble() / 32768.0)
        }
        val n = 1 + (x.size - FRAME) / STRIDE
        if (n < 3) return null
        val perFrame = Array(n) { DoubleArray(N_COEFFS) }
        val re = DoubleArray(N_FFT); val im = DoubleArray(N_FFT)
        val spec = DoubleArray(N_BINS)
        val mel = DoubleArray(N_MELS)
        for (f in 0 until n) {
            val off = f * STRIDE
            for (i in 0 until FRAME) {
                re[i] = x[off + i] * hamming[i]; im[i] = 0.0
            }
            for (i in FRAME until N_FFT) { re[i] = 0.0; im[i] = 0.0 }
            fft(re, im)
            for (k in 0 until N_BINS) {
                spec[k] = re[k] * re[k] + im[k] * im[k]
            }
            for (m in 0 until N_MELS) {
                var s = 0.0
                for (k in 0 until N_BINS) s += melFb[m][k] * spec[k]
                mel[m] = ln(s + 1e-10)
            }
            for (k in 0 until N_COEFFS) {
                var s = 0.0
                for (m in 0 until N_MELS) s += dct[k][m] * mel[m]
                perFrame[f][k] = s
            }
        }
        val v = DoubleArray(DIM)
        for (k in 1 until N_COEFFS) {            // drop c0 (pure gain)
            var mean = 0.0
            for (f in 0 until n) mean += perFrame[f][k]
            mean /= n
            var varr = 0.0
            for (f in 0 until n) {
                val d = perFrame[f][k] - mean
                varr += d * d
            }
            varr /= n
            v[k - 1] = mean
            v[(N_COEFFS - 1) + (k - 1)] = sqrt(varr) + 1e-6   // std block
        }
        var nrm = 0.0
        for (d in v) nrm += d * d
        nrm = sqrt(nrm)
        if (nrm < 1e-8) return null
        for (i in v.indices) v[i] /= nrm
        return v
    }

    /** Median autocorrelation pitch over voiced frames (Hz), or null. */
    fun f0Median(pcm: ShortArray): Double? {
        if (pcm.size < FRAME * 2) return null
        val lo = SR / 400; val hi = SR / 60
        val f0s = ArrayList<Double>()
        val fr = DoubleArray(FRAME)
        val ac = DoubleArray(FRAME)
        var i = 0
        while (i * STRIDE + FRAME <= pcm.size) {
            var energy = 0.0
            for (k in 0 until FRAME) {
                fr[k] = pcm[i * STRIDE + k].toDouble() / 32768.0
                energy += fr[k] * fr[k]
            }
            if (sqrt(energy / FRAME) >= 0.015) {
                var mean = 0.0
                for (k in 0 until FRAME) mean += fr[k]
                mean /= FRAME
                for (k in 0 until FRAME) fr[k] -= mean
                for (lag in 0 until FRAME) {
                    var s = 0.0
                    for (k in 0 until FRAME - lag) s += fr[k] * fr[k + lag]
                    ac[lag] = s
                }
                if (ac[0] > 0) {
                    var best = lo; var bestV = 0.0
                    for (lag in lo until minOf(hi, FRAME)) {
                        if (ac[lag] > bestV) { bestV = ac[lag]; best = lag }
                    }
                    if (bestV / ac[0] >= 0.30) f0s.add(SR.toDouble() / best)
                }
            }
            i += 2
        }
        if (f0s.size < 3) return null
        f0s.sort()
        return f0s[f0s.size / 2]
    }

    // --- enroll / verify ---------------------------------------------------
    data class Print(val centroid: DoubleArray, val threshold: Double,
                     val pitch: Double?, val samples: Int)

    fun enroll(samples: List<ShortArray>): Print? {
        val vecs = samples.mapNotNull { features(it) }
        if (vecs.size < 2) return null
        var worst = 1.0
        for (i in vecs.indices) for (j in vecs.indices) if (i != j) {
            worst = minOf(worst, dot(vecs[i], vecs[j]))
        }
        val thr = (worst - 0.10).coerceIn(0.50, 0.85)
        val centroid = DoubleArray(DIM)
        for (v in vecs) for (k in 0 until DIM) centroid[k] += v[k] / vecs.size
        var nrm = 0.0
        for (d in centroid) nrm += d * d
        nrm = sqrt(nrm)
        for (k in 0 until DIM) centroid[k] /= nrm
        val pitches = samples.mapNotNull { f0Median(it) }.sorted()
        val pitch = if (pitches.size >= 3) pitches[pitches.size / 2] else null
        return Print(centroid, thr, pitch, vecs.size)
    }

    fun score(pcm: ShortArray, print: Print): Double {
        val v = features(pcm) ?: return -1.0
        return dot(v, print.centroid)
    }

    fun verify(pcm: ShortArray, print: Print): Boolean =
        score(pcm, print) >= print.threshold

    fun ttsPitch(print: Print?, default: Double = 1.0): Double {
        val p = print?.pitch ?: return default
        return (p / 165.0).coerceIn(0.5, 2.0)
    }

    // --- persistence ---------------------------------------------------------
    fun printToJson(p: Print): String {
        val o = JSONObject()
        val c = JSONArray()
        for (d in p.centroid) c.put(Math.round(d * 1e6) / 1e6)
        o.put("centroid", c)
        o.put("threshold", Math.round(p.threshold * 1e3) / 1e3)
        if (p.pitch != null) o.put("pitch", Math.round(p.pitch * 10.0) / 10.0)
        o.put("samples", p.samples)
        return o.toString()
    }

    fun printFromJson(s: String): Print? = try {
        val o = JSONObject(s)
        val c = o.getJSONArray("centroid")
        val centroid = DoubleArray(c.length()) { i -> c.getDouble(i) }
        val pitch = if (o.has("pitch")) o.getDouble("pitch") else null
        Print(centroid, o.getDouble("threshold"), pitch, o.optInt("samples", 0))
    } catch (e: Exception) { null }

    private fun dot(a: DoubleArray, b: DoubleArray): Double {
        var s = 0.0
        for (i in a.indices) s += a[i] * b[i]
        return s.coerceIn(-1.0, 1.0)
    }
}
