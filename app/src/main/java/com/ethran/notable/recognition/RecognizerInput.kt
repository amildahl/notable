package com.ethran.notable.recognition

import com.ethran.notable.data.db.Stroke
import java.io.ByteArrayOutputStream

/** MyScript's on-screen recognizer, the one for freehand writing. */
internal const val RECOGNIZER_ON_SCREEN = "MS_ON_SCREEN"

/**
 * What the BOOX recognition service reads: its HWRInputProto message, written by hand, as neither the .proto nor a class
 * for it is published. The field numbers were worked out in github.com/jdkruzr/aragonite (GPL-3.0). A mistake here does
 * not fail loudly: the service just returns no text.
 */
internal object RecognizerInput {
    private const val WIRE_VARINT = 0
    private const val WIRE_LENGTH_DELIMITED = 2
    private const val WIRE_FIXED32 = 5

    private const val EVENT_DOWN = 0L
    private const val EVENT_MOVE = 1L
    private const val EVENT_UP = 2L
    private const val POINTER_PEN = 0L

    /** Between the points of a stroke that has no times. */
    private const val DEFAULT_POINT_INTERVAL_MS = 10L

    /** Fields: 1 language, 2 content type, 4 recognizer, 5 and 6 view size, 10 recognize text, 15 pointer events. */
    fun encode(chunk: InkChunk, viewWidth: Float, viewHeight: Float, language: String): ByteArray {
        val out = ByteArrayOutputStream()
        writeString(out, 1, language)
        writeString(out, 2, "Text")
        writeString(out, 4, RECOGNIZER_ON_SCREEN)
        writeFloat(out, 5, viewWidth)
        writeFloat(out, 6, viewHeight)
        writeInt(out, 10, 1)
        val event = ByteArrayOutputStream()
        for (stroke in chunk.strokes) {
            val hasTimes = stroke.points.firstOrNull()?.dt != null
            for (i in stroke.points.indices) {
                event.reset()
                val sinceStart = if (hasTimes) stroke.points.dtOrZero(i).toLong() else i * DEFAULT_POINT_INTERVAL_MS
                encodeEvent(event, chunk, stroke, i, time = stroke.createdAt.time + sinceStart)
                writeTag(out, 15, WIRE_LENGTH_DELIMITED)
                writeVarint(out, event.size().toLong())
                event.writeTo(out)
            }
        }
        return out.toByteArray()
    }

    /** Fields: 1 x, 2 y, 3 time (zigzag), 4 pressure, 5 pointer id (zigzag), 6 event type, 7 pointer type. */
    private fun encodeEvent(out: ByteArrayOutputStream, chunk: InkChunk, stroke: Stroke, i: Int, time: Long) {
        val points = stroke.points
        writeFloat(out, 1, points.x(i) - chunk.left)
        writeFloat(out, 2, points.y(i) - chunk.top)
        writeInt(out, 3, (time shl 1) xor (time shr 63))
        writeFloat(out, 4, points.pressureOrOne(i) / stroke.maxPressure.coerceAtLeast(1))
        writeInt(out, 5, 0)
        writeInt(out, 6, if (i == 0) EVENT_DOWN else if (i == points.lastIndex) EVENT_UP else EVENT_MOVE)
        writeInt(out, 7, POINTER_PEN)
    }

    private fun writeTag(out: ByteArrayOutputStream, field: Int, wireType: Int) =
        writeVarint(out, ((field shl 3) or wireType).toLong())

    private fun writeInt(out: ByteArrayOutputStream, field: Int, value: Long) {
        writeTag(out, field, WIRE_VARINT)
        writeVarint(out, value)
    }

    private fun writeFloat(out: ByteArrayOutputStream, field: Int, value: Float) {
        writeTag(out, field, WIRE_FIXED32)
        val bits = value.toRawBits()
        for (shift in 0..24 step 8) out.write(bits shr shift)
    }

    private fun writeString(out: ByteArrayOutputStream, field: Int, value: String) {
        val bytes = value.toByteArray()
        writeTag(out, field, WIRE_LENGTH_DELIMITED)
        writeVarint(out, bytes.size.toLong())
        out.write(bytes, 0, bytes.size)
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var rest = value
        while (rest and 0x7FL.inv() != 0L) {
            out.write((rest.toInt() and 0x7F) or 0x80)
            rest = rest ushr 7
        }
        out.write(rest.toInt())
    }
}
