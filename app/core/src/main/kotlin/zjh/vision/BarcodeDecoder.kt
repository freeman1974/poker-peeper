package zjh.vision

import kotlin.math.abs
import kotlin.math.round

internal class BarcodeDecoder {
    data class Match(val label: String, val repeats: Int, val score: Double, val inverted: Boolean, val reversed: Boolean, val module: Double) {
        fun betterScanThan(other: Match?) = other == null || repeats > other.repeats ||
            repeats == other.repeats && (reversed != other.reversed && !reversed || reversed == other.reversed && score > other.score)

        fun betterDecodeThan(other: Match?): Boolean {
            if (other == null) return true
            if (repeats != other.repeats) return repeats > other.repeats
            val canonical = !inverted && !reversed
            if (canonical != (!other.inverted && !other.reversed)) return canonical
            val rounded = round(score * 10000)
            val previous = round(other.score * 10000)
            return if (rounded != previous) rounded > previous else abs(module - 13) < abs(other.module - 13)
        }
    }

    private var trend = DoubleArray(0)
    private var smooth = DoubleArray(0)
    private var binary = IntArray(0)
    private var sums = IntArray(0)
    private var packed = LongArray(0)
    private var runs = IntArray(0)
    private val bits = StringBuilder()
    private val correlation = DoubleArray(600)

    fun decode(profile: DoubleArray, start: Int, end: Int, alternateOrientations: Boolean): Match? {
        val size = end - start
        if (size < 30) return null
        if (trend.size < size) {
            trend = DoubleArray(size)
            smooth = DoubleArray(size)
            binary = IntArray(size)
            sums = IntArray(size + 1)
            packed = LongArray((size - 1) / 64 + 2)
            runs = IntArray(size)
        }
        var darkest = 255.0
        var brightest = 0.0
        for (i in start until end) {
            darkest = minOf(darkest, profile[i])
            brightest = maxOf(brightest, profile[i])
        }
        // CLAHE can introduce faint horizontal variations even on a blank row.
        if (brightest - darkest < 12) return null
        var total = 0.0
        for (i in 0 until 15) total += profile[start + i]
        for (i in 0 until size) {
            if (i + 15 < size) total += profile[start + i + 15]
            if (i >= 16) total -= profile[start + i - 16]
            trend[i] = profile[start + i] - total / 31
        }
        var low = Double.POSITIVE_INFINITY
        var high = Double.NEGATIVE_INFINITY
        for (i in 0 until size) {
            val value = (trend[i] + (if (i > 0) trend[i - 1] else 0.0) +
                (if (i < size - 1) trend[i + 1] else 0.0)) / 3
            smooth[i] = value
            low = minOf(low, value)
            high = maxOf(high, value)
        }
        // The threshold is the midpoint between the converged two intensity clusters.
        if (high - low < 1e-6) return null
        for (iteration in 0 until 30) {
            val mid = (low + high) / 2
            var below = 0.0
            var above = 0.0
            var count = 0
            for (i in 0 until size) {
                val value = smooth[i]
                if (value <= mid) { below += value; count++ } else above += value
            }
            if (count == 0 || count == size) break
            val l = below / count
            val h = above / (size - count)
            val done = abs(l - low) < 1e-6 && abs(h - high) < 1e-6
            low = l
            high = h
            if (done) break
        }
        val threshold = (low + high) / 2
        var best: Match? = null
        for (polarity in 0..if (alternateOrientations) 1 else 0) {
            val inverted = polarity != 0
            var first = size
            var last = -1
            for (i in 0 until size) {
                val mark = if (inverted) smooth[i] > threshold else smooth[i] < threshold
                binary[i] = if (mark) 1 else 0
                if (mark) {
                    first = minOf(first, i)
                    last = i
                }
            }
            val length = last - first + 1
            if (length < 30) continue
            var runCount = 0
            var runStart = first
            for (i in first + 1..last) {
                if (binary[i] != binary[i - 1]) {
                    runs[runCount++] = i - runStart
                    runStart = i
                }
            }
            runs[runCount++] = last + 1 - runStart
            if (runCount < 10) continue
            val estimate = estimateModule(runCount)
            val period = dominantPeriod(first, length)
            val modules = doubleArrayOf(estimate - 1, estimate - 0.5, estimate - 0.25, estimate,
                estimate + 0.25, estimate + 0.5, estimate + 1, period / 15, period / 16, period / 17)
            modules.sort()
            var previousModule = 0.0
            for (module in modules) {
                if (module !in 1.0..60.0 || module - previousModule <= 0.1) continue
                previousModule = module
                bits.setLength(0)
                for (i in 0 until runCount) {
                    val bit = if (i % 2 == 0) '1' else '0'
                    repeat(maxOf(1, round(runs[i] / module).toInt())) { bits.append(bit) }
                }
                if (bits.length < 30) continue
                for (direction in 0..if (alternateOrientations) 1 else 0) {
                    val reversed = direction != 0
                    if (reversed) bits.reverse()
                    var anchor = bits.indexOf(PREFIX)
                    while (anchor >= 0 && anchor + 30 <= bits.length) {
                        for (unitLength in 15..17) {
                            if (anchor + 2 * unitLength > bits.length) break
                            val unit = bits.substring(anchor, anchor + unitLength)
                            val label = labels[unit] ?: continue
                            var repeats = 1
                            var next = bits.indexOf(unit, anchor + unitLength)
                            while (next >= 0) {
                                repeats++
                                next = bits.indexOf(unit, next + unitLength)
                            }
                            if (repeats < 2) continue
                            var matches = 0
                            for (i in anchor until bits.length) {
                                if (bits[i] == unit[(i - anchor) % unitLength]) matches++
                            }
                            val score = matches.toDouble() / (bits.length - anchor)
                            if (score < 0.90) continue
                            val match = Match(label, repeats, score, inverted, reversed, module)
                            if (match.betterDecodeThan(best)) best = match
                        }
                        anchor = bits.indexOf(PREFIX, anchor + 1)
                    }
                }
            }
        }
        return best
    }

    private fun estimateModule(count: Int): Double {
        val sorted = runs.copyOf(count)
        sorted.sort()
        val limit = maxOf(6.0 * (sorted[count / 2] + sorted[(count - 1) / 2]) / 2, 40.0)
        var size = count
        while (sorted[size - 1] > limit) size--
        fun percentile(p: Double): Double {
            val index = (size - 1) * p
            val i = index.toInt()
            return sorted[i] + (sorted[minOf(i + 1, size - 1)] - sorted[i]) * (index - i)
        }
        val lo = maxOf(1.0, percentile(0.05) * 0.5)
        val hi = maxOf(lo + 1, percentile(0.95) * 1.2)
        var distinct = 0
        val weights = IntArray(size)
        for (i in 0 until size) {
            val length = sorted[i]
            if (distinct == 0 || sorted[distinct - 1] != length) sorted[distinct++] = length
            weights[distinct - 1]++
        }
        fun search(from: Double, to: Double, steps: Int): Double {
            var best = from
            var bestError = Double.POSITIVE_INFINITY
            for (i in 0 until steps) {
                val module = from + (to - from) * i / (steps - 1)
                var error = 0.0
                for (j in 0 until distinct) {
                    val value = sorted[j] / module
                    error += weights[j] * abs(value - maxOf(1.0, round(value)))
                }
                if (error < bestError) { bestError = error; best = module }
            }
            return best
        }
        val coarse = search(lo, hi, 60)
        val span = maxOf(0.2, (hi - lo) / 20)
        return search(maxOf(lo, coarse - span), minOf(hi, coarse + span), 40)
    }

    // Autocorrelation of the mean-centered binary signal. Pack the binary dot
    // product so each popcount handles up to 64 samples.
    private fun dominantPeriod(start: Int, length: Int): Double {
        if (length < 40) return 0.0
        val words = (length - 1) / 64 + 1
        packed.fill(0, 0, words + 1)
        for (i in 0 until length) {
            val bit = binary[start + i]
            packed[i / 64] = packed[i / 64] or (bit.toLong() shl (i % 64))
            sums[i + 1] = sums[i] + bit
        }
        val mean = sums[length].toDouble() / length
        val energy = sums[length] * (1 - mean)
        if (energy <= 0) return 0.0
        val hi = minOf(600, length - 2)
        var maximum = 20
        for (lag in 20 until hi) {
            var overlap = 0
            val shift = lag % 64
            for (i in 0..((length - lag - 1) / 64)) {
                val j = i + lag / 64
                val shifted = (packed[j] ushr shift) or (if (shift == 0) 0 else packed[j + 1] shl (64 - shift))
                overlap += java.lang.Long.bitCount(packed[i] and shifted)
            }
            correlation[lag] = (overlap - mean * (sums[length - lag] + sums[length] - sums[lag]) +
                (length - lag) * mean * mean) / energy
            if (correlation[lag] > correlation[maximum]) maximum = lag
        }
        var peak = -1
        for (i in 21 until hi - 1) {
            if (correlation[i] >= correlation[i - 1] && correlation[i] >= correlation[i + 1] &&
                (peak < 0 || correlation[i] >= correlation[peak])) peak = i
        }
        if (peak < 0) return maximum.toDouble()
        val cutoff = maxOf(0.35, 0.75 * correlation[peak])
        for (i in 21 until hi - 1) {
            if (correlation[i] >= cutoff && correlation[i] >= correlation[i - 1] && correlation[i] >= correlation[i + 1]) return i.toDouble()
        }
        return peak.toDouble()
    }

    private companion object {
        const val PREFIX = "10101"

        // Spades, hearts, diamonds, clubs. Keep the first label if a code is shared.
        val labels = buildMap {
            val ranks = listOf("A", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K")
            val suits = "\u2660\u2665\u2666\u2663"
            val codes = listOf(
                "0010100100 0010110100 0010010100 0011010100",
                "00110110100 00110010100 10101001100 10101101100",
                "100110101100 100110100100 100110110100 100110010100",
                "100101100100 100100110100 100100001100 100100101100",
                "101100100100 101100110100 100101001100 100101101100",
                "101101001100 101101101100 101101100100 101100101100",
                "101011001100 101001001100 101001101100 101001100100",
                "10010100100 10010110100 10010010100 10011010100",
                "10110101100 10110100100 10110110100 10110010100",
                "10101100100 10100101100 10100100100 10100110100",
                "00100100100 00100110100 00110101100 00110100100",
                "00101001100 00101101100 00101100100 00100101100",
                "1010100100 1010110100 1010010100 1011010100",
            )
            for ((i, row) in codes.withIndex()) {
                for ((j, code) in row.split(' ').withIndex()) {
                    val unit = PREFIX + code
                    if (unit !in this) put(unit, ranks[i] + suits[j])
                }
            }
            put(PREFIX + "001100110100", "Red Joker")
            put(PREFIX + "001100100100", "Black Joker")
        }
    }
}
