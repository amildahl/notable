package com.ethran.notable.recognition

import com.ethran.notable.data.db.Stroke
import com.ethran.notable.data.db.StrokePoint
import com.ethran.notable.data.db.toStrokePoints
import com.ethran.notable.editor.utils.Pen
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.Date

/** Reads the message back as protobuf. A mistake in it would only show as pages without text, on a tablet. */
class RecognizerInputTest {

    /** The fields of a protobuf message: a Long, a Float, or the bytes of a string or message. */
    private fun decode(message: ByteArray): List<Pair<Int, Any>> {
        val input = ByteArrayInputStream(message)
        fun varint(): Long {
            var value = 0L
            var shift = 0
            while (true) {
                val byte = input.read()
                value = value or ((byte.toLong() and 0x7F) shl shift)
                if (byte < 0x80) return value
                shift += 7
            }
        }
        return buildList {
            while (input.available() > 0) {
                val tag = varint().toInt()
                val value: Any = when (tag and 7) {
                    0 -> varint()
                    2 -> input.readNBytes(varint().toInt())
                    5 -> Float.fromBits((0..24 step 8).fold(0) { bits, shift -> bits or (input.read() shl shift) })
                    else -> error("wire type ${tag and 7}")
                }
                add(tag shr 3 to value)
            }
        }
    }

    private fun stroke(vararg points: StrokePoint) = Stroke(
        size = 3f, pen = Pen.BALLPEN, pageId = "page", maxPressure = 1, createdAt = Date(1_755_500_000_000),
        top = points.minOf { it.y }, bottom = points.maxOf { it.y },
        left = points.minOf { it.x }, right = points.maxOf { it.x }, points = points.toList().toStrokePoints(),
    )

    @Test
    fun `the message has the view, and each point relative to the chunk`() {
        val written = stroke(
            StrokePoint(x = 210.5f, y = 5000f, pressure = 0.25f, dt = 0u),
            StrokePoint(x = 200f, y = 5010f, pressure = 0.5f, dt = 7u),
            StrokePoint(x = 230f, y = 5020f, pressure = 1f, dt = 300u),
        )
        val chunk = InkChunks.of(listOf(written), 1872f).single()

        val fields = decode(RecognizerInput.encode(chunk, 1404f, 1872f, "pl_PL"))

        assertEquals(
            listOf(1 to "pl_PL", 2 to "Text", 4 to "MS_ON_SCREEN", 5 to 1404f, 6 to 1872f, 10 to 1L),
            fields.dropLast(3).map { (field, value) -> field to if (value is ByteArray) value.decodeToString() else value }
        )
        fun event(x: Float, y: Float, time: Long, pressure: Float, type: Long) =
            listOf(1 to x, 2 to y, 3 to time * 2, 4 to pressure, 5 to 0L, 6 to type, 7 to 0L)
        assertEquals(
            listOf(
                event(10.5f, 0f, 1_755_500_000_000, 0.25f, type = 0),
                event(0f, 10f, 1_755_500_000_007, 0.5f, type = 1),
                event(30f, 20f, 1_755_500_000_300, 1f, type = 2),
            ),
            fields.takeLast(3).map { (field, value) -> assertEquals(15, field); decode(value as ByteArray) }
        )
    }

    @Test
    fun `a snippet needs all words, and shows the first`() {
        val text = "Buy oat milk " + "and more ".repeat(20) + "before Friday"
        assertEquals(null, snippet(text, listOf("milk", "Monday")))
        assertEquals("Buy oat milk and more", snippet(text, listOf("FRIDAY", "Milk"))!!.take(21))
        assertEquals("…", snippet(text, listOf("friday"))!!.take(1))
    }
}
