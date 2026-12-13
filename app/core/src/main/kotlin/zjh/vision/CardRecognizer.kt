package zjh.vision

import kotlin.math.floor
import kotlin.math.round
import kotlin.math.tan

data class DetectedCard(val label: String)

object CardRecognizer {
    /**
     * Reads unsigned, tightly packed, upright luma and returns strips in top-to-bottom order.
     * Invalid dimensions return no cards. Tilt and alternate orientations are tried on a miss.
     */
    fun recognize(luma: ByteArray, width: Int, height: Int): List<DetectedCard> {
        if (width < 30 || height < 1 || width.toLong() * height != luma.size.toLong()) return emptyList()
        val gray = enhanceContrast(luma, width, height)
        val frame = VisionRegion(0, 0, width, height)
        val roi = findCardRegion(gray, width, height)
        val decoder = BarcodeDecoder()

        // The common case needs only one horizontal profile per row. Widen the search
        // on a miss, rather than doing the Python exhaustive scan on every camera frame.
        for (region in listOf(roi.inset(20), roi, frame).distinct()) {
            val cards = scan(gray, width, height, region, decoder, recovery = false)
            if (cards.isNotEmpty()) return cards
        }
        for (region in listOf(roi.inset(10), roi, frame).distinct()) {
            val cards = scan(gray, width, height, region, decoder, recovery = true)
            if (cards.isNotEmpty()) return cards
        }
        return emptyList()
    }

    private fun scan(
        gray: ByteArray, width: Int, height: Int, region: VisionRegion,
        decoder: BarcodeDecoder, recovery: Boolean,
    ): List<DetectedCard> {
        val span = region.right - region.left
        if (span < 30) return emptyList()
        val windows = buildList {
            add(region.left until region.right)
            if (recovery) {
                for (offset in intArrayOf(0, 8, 15, 25)) {
                    val left = region.left + (span.toLong() * offset / 100).toInt()
                    for (fraction in intArrayOf(100, 70, 50)) {
                        val right = left + minOf(region.right - left, (span.toLong() * fraction / 100).toInt())
                        if (right - left >= 120) add(left until right)
                    }
                }
            }
        }.distinct()
        val slopes = if (recovery) listOf(0, -6, -4, -2, 2, 4, 6).map { angle ->
            val slope = tan(angle * kotlin.math.PI / 180)
            DoubleArray(span) { x -> round(x * slope * 32) / 32 }
        } else emptyList()
        val profile = DoubleArray(span)
        val cards = mutableListOf<DetectedCard>()
        var previousLabel: String? = null
        var previousY = -6
        for (y in region.top until region.bottom) {
            val currentRow = y * width
            val nextRow = minOf(y + 1, height - 1) * width
            for (i in 0 until span) {
                val x = region.left + i
                profile[i] = ((gray[currentRow + x].toInt() and 255) +
                    (gray[nextRow + x].toInt() and 255)) * 0.5
            }
            var best = decoder.decode(profile, 0, span, alternateOrientations = recovery)
            if (recovery && best == null) {
                for (band in 1..3) {
                    if (y + band > height) continue
                    for (i in 0 until span) {
                        var sum = 0
                        for (dy in 0 until band) sum += gray[(y + dy) * width + region.left + i].toInt() and 255
                        profile[i] = sum.toDouble() / band
                    }
                    for (window in windows) {
                        if (band == 2 && window == windows[0]) continue
                        val match = decoder.decode(profile, window.first - region.left, window.last + 1 - region.left, alternateOrientations = true)
                        if (match != null && match.betterScanThan(best)) best = match
                    }
                }
                for (offsets in slopes) {
                    for (i in 0 until span) {
                        val x = region.left + i
                        val row = floor(offsets[i]).toInt() + y
                        val fraction = offsets[i] - floor(offsets[i])
                        var sum = 0.0
                        for (dy in -1..1) {
                            val r = row + dy
                            val upper = if (r in 0 until height) gray[r * width + x].toInt() and 255 else 255
                            val lower = if (r + 1 in 0 until height) gray[(r + 1) * width + x].toInt() and 255 else 255
                            sum += upper + (lower - upper) * fraction
                        }
                        profile[i] = sum / 3
                    }
                    val match = decoder.decode(profile, 0, span, alternateOrientations = true)
                    if (match != null && match.betterScanThan(best)) best = match
                }
            }
            if (best != null) {
                val gap = if (recovery) 2 else 5
                if (best.label != previousLabel || y - previousY > gap) cards.add(DetectedCard(best.label))
                previousLabel = best.label
                previousY = y
            }
        }
        return cards
    }
}
