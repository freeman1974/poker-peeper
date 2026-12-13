package zjh.vision

import kotlin.math.floor
import kotlin.math.round

internal data class VisionRegion(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun inset(margin: Int) = copy(left = left + margin, right = right - margin)
}

// OpenCV-style CLAHE: 8x8 tiles, clip limit 2, reflected padding and bilinear LUT interpolation.
internal fun enhanceContrast(luma: ByteArray, width: Int, height: Int): ByteArray {
    val tiles = 8
    val pad = width % tiles != 0 || height % tiles != 0
    val tileWidth = width / tiles + if (pad) 1 else 0
    val tileHeight = height / tiles + if (pad) 1 else 0
    val area = tileWidth * tileHeight
    val clip = maxOf(1, area / 128)
    fun reflect(index: Int, size: Int): Int {
        if (size == 1) return 0
        val period = 2L * (size - 1)
        val i = index % period
        return minOf(i, period - i).toInt()
    }
    val lut = Array(tiles * tiles) { tile ->
        val histogram = IntArray(256)
        val x0 = tile % tiles * tileWidth
        val y0 = tile / tiles * tileHeight
        for (y in y0 until y0 + tileHeight) {
            val row = reflect(y, height) * width
            for (x in x0 until x0 + tileWidth) histogram[luma[row + reflect(x, width)].toInt() and 255]++
        }
        var clipped = 0
        for (i in histogram.indices) {
            clipped += maxOf(0, histogram[i] - clip)
            histogram[i] = minOf(histogram[i], clip)
        }
        val residual = clipped % 256
        val step = 256 / maxOf(1, residual)
        for (i in 0 until residual) histogram[i * step]++
        var sum = 0
        IntArray(256) { i ->
            sum += histogram[i] + clipped / 256
            round(sum * (255.0f / area)).toInt().coerceIn(0, 255)
        }
    }
    val left = IntArray(width)
    val right = IntArray(width)
    val weight = FloatArray(width)
    for (x in 0 until width) {
        val tx = x * (1.0f / tileWidth) - 0.5f
        val i = floor(tx).toInt()
        left[x] = maxOf(i, 0)
        right[x] = minOf(i + 1, tiles - 1)
        weight[x] = tx - i
    }
    val result = ByteArray(luma.size)
    for (y in 0 until height) {
        val ty = y * (1.0f / tileHeight) - 0.5f
        val i = floor(ty).toInt()
        val top = maxOf(i, 0) * tiles
        val bottom = minOf(i + 1, tiles - 1) * tiles
        val wy = ty - i
        for (x in 0 until width) {
            val index = y * width + x
            val v = luma[index].toInt() and 255
            val wx = weight[x]
            val a = lut[top + left[x]][v] * (1 - wx) + lut[top + right[x]][v] * wx
            val b = lut[bottom + left[x]][v] * (1 - wx) + lut[bottom + right[x]][v] * wx
            result[index] = round(a * (1 - wy) + b * wy).toInt().toByte()
        }
    }
    return result
}

internal fun findCardRegion(gray: ByteArray, width: Int, height: Int): VisionRegion {
    val frame = VisionRegion(0, 0, width, height)
    val histogram = IntArray(256)
    for (pixel in gray) histogram[pixel.toInt() and 255]++
    val low = histogram.indexOfFirst { it != 0 }
    val high = histogram.indexOfLast { it != 0 }
    if (high == low) return frame
    val percentileIndex = (gray.size - 1) * 0.6
    var seen = 0
    var p0 = low
    var p1 = low
    for (i in low..high) {
        seen += histogram[i]
        if (seen > floor(percentileIndex)) {
            p0 = i
            p1 = if (seen > kotlin.math.ceil(percentileIndex)) i else (i + 1..high).first { histogram[it] > 0 }
            break
        }
    }
    fun normalize(v: Int) = round((v - low) * 255.0 / (high - low)).toInt()
    val threshold = maxOf(140, (normalize(p0) + (normalize(p1) - normalize(p0)) * (percentileIndex % 1)).toInt())
    val bright = BooleanArray(256) { normalize(it) > threshold }
    val mask = ByteArray(gray.size) { if (bright[gray[it].toInt() and 255]) 1 else 0 }
    val scratch = ByteArray(gray.size)

    // A rectangular 9x9 close is a separable dilation followed by erosion.
    fun pass(from: ByteArray, to: ByteArray, lines: Int, length: Int, stride: Int, dilation: Boolean) {
        for (line in 0 until lines) {
            val start = if (stride == 1) line * width else line
            var count = 0
            for (i in 0 until minOf(length, 4)) count += from[start + i * stride].toInt()
            for (i in 0 until length) {
                if (i + 4 < length) count += from[start + (i + 4) * stride].toInt()
                if (i - 5 >= 0) count -= from[start + (i - 5) * stride].toInt()
                val required = if (dilation) 1 else minOf(length, i + 5) - maxOf(0, i - 4)
                to[start + i * stride] = if (count >= required) 1 else 0
            }
        }
    }
    if (height > 1) {
        pass(mask, scratch, height, width, 1, true)
        pass(scratch, mask, width, height, width, true)
        pass(mask, scratch, height, width, 1, false)
        pass(scratch, mask, width, height, width, false)
    }

    // Use the largest 8-connected foreground component in place of contour area.
    val queue = IntArray(gray.size)
    var best = frame
    var bestSize = (gray.size * 0.02).toInt()
    for (start in mask.indices) {
        if (mask[start] == 0.toByte()) continue
        var head = 0
        var end = 1
        queue[0] = start
        mask[start] = 0
        var left = width
        var right = 0
        var top = height
        var bottom = 0
        while (head < end) {
            val index = queue[head++]
            val y = index / width
            val x = index % width
            left = minOf(left, x)
            right = maxOf(right, x)
            top = minOf(top, y)
            bottom = maxOf(bottom, y)
            for (ny in maxOf(0, y - 1)..minOf(height - 1, y + 1)) {
                for (nx in maxOf(0, x - 1)..minOf(width - 1, x + 1)) {
                    val next = ny * width + nx
                    if (mask[next] != 0.toByte()) {
                        queue[end++] = next
                        mask[next] = 0
                    }
                }
            }
        }
        if (end > bestSize) {
            bestSize = end
            best = VisionRegion(maxOf(0, left - 8), maxOf(0, top - 8), minOf(width, right + 9), minOf(height, bottom + 9))
        }
    }
    return best
}
