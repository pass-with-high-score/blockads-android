package app.pwhs.blockadstv.utils

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Zero-dependency CNGR v1 binary char n-gram linear classifier (Stage 1 of BlockAds AI v12).
 * Produces `features[24]` (`char_ngram_prob`) for the 25-feature BTRE v1 GBDT ensemble.
 */
class AiCharNgramModel private constructor(
    val nBuckets: Int,
    private val scale: Double,
    private val bias: Double,
    private val weights: ByteArray
) {
    private val mask: Int = nBuckets - 1

    fun score(rawDomain: String): Double {
        var d = rawDomain.trim().lowercase().trimEnd('.')
        if (d.startsWith("www.")) d = d.substring(4)
        if (d.isEmpty()) return 0.5

        val counts = HashMap<Int, Double>(64)
        val padded = "^$d$"
        val paddedLen = padded.length
        for (n in 3..5) {
            if (paddedLen >= n) {
                for (i in 0..paddedLen - n) {
                    accumulate(counts, padded.substring(i, i + n), 1.0)
                }
            }
        }

        val labels = d.split('.')
        val nLabels = labels.size
        for (pos in 0 until nLabels) {
            val lbl = labels[pos]
            val tag = when (pos) {
                nLabels - 1 -> "TLD:"
                nLabels - 2 -> "SLD:"
                else -> "SUB:"
            }
            accumulate(counts, tag + lbl, 1.5)
            for (tok in TOKEN_SPLIT_REGEX.split(lbl)) {
                if (tok.length >= 2) {
                    accumulate(counts, "${tag}TOK:$tok", 1.0)
                }
            }
        }

        var sumSq = 0.0
        for (v in counts.values) sumSq += v * v
        val norm = if (sumSq > 0.0) sqrt(sumSq) else 1.0

        var dot = 0.0
        for ((idx, v) in counts) {
            dot += (v / norm) * (weights[idx].toDouble() * scale)
        }
        val logit = dot + bias
        return if (logit >= 0.0) {
            1.0 / (1.0 + exp(-logit))
        } else {
            val ez = exp(logit)
            ez / (1.0 + ez)
        }
    }

    private fun accumulate(counts: HashMap<Int, Double>, token: String, weight: Double) {
        val h = fnv1a32(token)
        val idx = h and mask
        val signedWeight = if ((h and Int.MIN_VALUE) == 0) weight else -weight
        counts[idx] = (counts[idx] ?: 0.0) + signedWeight
    }

    companion object {
        private val TOKEN_SPLIT_REGEX = Regex("[-_0-9]+")

        internal fun fnv1a32(s: String): Int {
            var h = 0x811C9DC5.toInt() // 2166136261u
            val bytes = s.toByteArray(Charsets.UTF_8)
            for (b in bytes) {
                h = h xor (b.toInt() and 0xFF)
                h *= 0x01000193 // 16777619
            }
            return h
        }

        fun fromStream(input: InputStream): AiCharNgramModel {
            val bytes = input.readBytes()
            require(bytes.size >= 20) { "CNGR file too small (${bytes.size} bytes)" }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(
                buf.get() == 'C'.code.toByte() &&
                    buf.get() == 'N'.code.toByte() &&
                    buf.get() == 'G'.code.toByte() &&
                    buf.get() == 'R'.code.toByte()
            ) { "Invalid CNGR magic" }

            val version = buf.short.toInt() and 0xFFFF
            require(version == 1) { "Unsupported CNGR version: $version" }
            buf.short // reserved
            val nBuckets = buf.int
            require(nBuckets > 0 && (nBuckets and (nBuckets - 1)) == 0) {
                "CNGR n_buckets must be a positive power of 2: $nBuckets"
            }
            val scale = buf.float.toDouble()
            val bias = buf.float.toDouble()
            require(bytes.size >= 20 + nBuckets) {
                "CNGR weights truncated: expected ${20 + nBuckets} bytes, got ${bytes.size}"
            }
            val weights = ByteArray(nBuckets)
            buf.get(weights)
            return AiCharNgramModel(
                nBuckets = nBuckets,
                scale = scale,
                bias = bias,
                weights = weights
            )
        }
    }
}
