package zjh.vision

import java.io.File
import javax.imageio.ImageIO
import kotlin.math.roundToInt

// Standalone JVM self-test; optional arguments are existing JPEG fixtures to inspect.
fun main(args: Array<String>) {
    val ace = "10101" + "0010010100"
    val joker = "10101" + "001100110100"
    val two = "10101" + "00110010100"
    val width = 360
    val height = 100

    fun image() = ByteArray(width * height) { 225.toByte() }
    fun stripe(
        image: ByteArray, bits: String, y: Int, module: Int = 5, x: Int = 6,
        thickness: Int = 9, slope: Double = 0.0, inverted: Boolean = false,
    ) {
        for (i in 0 until bits.length * module) {
            val top = y + (i * slope).roundToInt()
            val dark = (bits[i / module] == '1') != inverted
            for (row in top until top + thickness) image[row * width + x + i] = if (dark) 25 else 225.toByte()
        }
    }
    fun expect(image: ByteArray, vararg labels: String) {
        val actual = CardRecognizer.recognize(image, width, height).map { it.label }
        check(actual == labels.toList()) { "Expected ${labels.toList()}, got $actual" }
    }

    expect(image())
    check(CardRecognizer.recognize(ByteArray(12), Int.MAX_VALUE, Int.MAX_VALUE).isEmpty())
    expect(image().also { stripe(it, ace, 20) }) // A single unit must not decode.
    expect(image().also {
        stripe(it, ace.repeat(4), 12)
        stripe(it, joker.repeat(4), 35)
        stripe(it, ace.repeat(4), 65)
    }, "A\u2666", "Red Joker", "A\u2666")
    expect(image().also { stripe(it, two.repeat(4), 20) }, "2\u2665")
    expect(ByteArray(width * height) { 30 }.also {
        for (row in 18 until 80) it.fill(225.toByte(), row * width + 20, row * width + 350)
        stripe(it, joker.repeat(3), 35, x = 42)
    }, "Red Joker")
    expect(image().also { stripe(it, joker.repeat(4).reversed(), 20) }, "Red Joker")
    expect(image().also { stripe(it, joker.repeat(4).reversed(), 20, thickness = 4, slope = 0.105, inverted = true) }, "Red Joker")

    for (path in args) {
        val image = ImageIO.read(File(path))
        val luma = ByteArray(image.width * image.height) { i ->
            val rgb = image.getRGB(i % image.width, i / image.width)
            (((rgb shr 16 and 255) * 299 + (rgb shr 8 and 255) * 587 + (rgb and 255) * 114 + 500) / 1000).toByte()
        }
        val start = System.nanoTime()
        val cards = CardRecognizer.recognize(luma, image.width, image.height)
        println("${File(path).name}: ${cards.map { it.label }} (${(System.nanoTime() - start) / 1_000_000} ms)")
    }
    println("Card recognizer self-test passed")
}
