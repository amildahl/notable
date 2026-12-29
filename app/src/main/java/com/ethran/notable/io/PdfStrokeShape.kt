package com.ethran.notable.io

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathSegment
import androidx.compose.ui.graphics.asComposePath
import com.artifex.mupdf.fitz.Matrix
import com.ethran.notable.data.db.Stroke
import com.ethran.notable.editor.drawing.StrokeRenderer
import com.ethran.notable.utils.AppResult
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * What a pen draws for a stroke, as the [operators] of a PDF content stream, without colour. [bounds] is where that is,
 * in the same coordinates; its top is its smaller y.
 */
internal class PdfStrokeShape private constructor(val operators: String, val bounds: RectF) {

    companion object {
        /**
         * Runs the pen of [stroke], which must be one that draws lines and shapes, not textures. [toPdf] leads from the
         * page's pixels to the PDF. Returns null if the pen draws nothing, or can't run on this device: the BOOX pens
         * need an ARM processor.
         */
        fun of(stroke: Stroke, renderer: StrokeRenderer, toPdf: Matrix): PdfStrokeShape? {
            val canvas = OperatorCanvas(toPdf)
            val result = try {
                renderer.drawStroke(canvas, stroke, Offset.Zero)
            } catch (_: LinkageError) {
                return null
            }
            if (result is AppResult.Error || canvas.operators.isEmpty()) return null
            return PdfStrokeShape(canvas.operators.toString(), canvas.bounds)
        }
    }
}

/** Writes down as PDF operators what is drawn on it. Knows only the two calls with which the pens draw shapes. */
private class OperatorCanvas(private val toPdf: Matrix) : Canvas() {
    val operators = StringBuilder()
    val bounds = RectF(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)

    // The page is shown at one scale in both directions, maybe rotated.
    private val scale = hypot(toPdf.a, toPdf.b)

    override fun drawPath(path: Path, paint: Paint) {
        if (path.isEmpty) return
        val reach = if (paint.style == Paint.Style.FILL) 0f else lineStyle(paint)
        for (segment in path.asComposePath()) {
            val at = segment.points
            when (segment.type) {
                PathSegment.Type.Move -> point(at[0], at[1], reach, "m")
                PathSegment.Type.Line -> point(at[2], at[3], reach, "l")
                PathSegment.Type.Quadratic -> {
                    // PDF has cubic curves only: their control points are two thirds of the way to the quadratic one.
                    point(at[0] + (at[2] - at[0]) * 2 / 3, at[1] + (at[3] - at[1]) * 2 / 3, reach)
                    point(at[4] + (at[2] - at[4]) * 2 / 3, at[5] + (at[3] - at[5]) * 2 / 3, reach)
                    point(at[4], at[5], reach, "c")
                }

                PathSegment.Type.Cubic -> {
                    point(at[2], at[3], reach)
                    point(at[4], at[5], reach)
                    point(at[6], at[7], reach, "c")
                }

                PathSegment.Type.Close -> operators.append("h\n")
                PathSegment.Type.Conic, PathSegment.Type.Done -> Unit // Conics come as quadratics.
            }
        }
        val evenOdd = if (path.fillType == Path.FillType.EVEN_ODD) "*" else ""
        operators.append(
            when (paint.style) {
                Paint.Style.STROKE -> "S\n"
                Paint.Style.FILL_AND_STROKE -> "B$evenOdd\n"
                else -> "f$evenOdd\n"
            }
        )
    }

    override fun drawLine(startX: Float, startY: Float, stopX: Float, stopY: Float, paint: Paint) {
        val reach = lineStyle(paint)
        point(startX, startY, reach, "m")
        point(stopX, stopY, reach, "l")
        operators.append("S\n")
    }

    /** Sets how lines are drawn, and returns how far they reach from their middle. */
    private fun lineStyle(paint: Paint): Float {
        val width = paint.strokeWidth * scale
        val cap = when (paint.strokeCap) {
            Paint.Cap.ROUND -> 1
            Paint.Cap.SQUARE -> 2
            else -> 0
        }
        val join = when (paint.strokeJoin) {
            Paint.Join.ROUND -> 1
            Paint.Join.BEVEL -> 2
            else -> 0
        }
        number(width)
        operators.append("w ").append(cap).append(" J ").append(join).append(" j\n")
        return width
    }

    private fun point(x: Float, y: Float, reach: Float, operator: String? = null) {
        val pdfX = toPdf.a * x + toPdf.c * y + toPdf.e
        val pdfY = toPdf.b * x + toPdf.d * y + toPdf.f
        bounds.left = minOf(bounds.left, pdfX - reach)
        bounds.top = minOf(bounds.top, pdfY - reach)
        bounds.right = maxOf(bounds.right, pdfX + reach)
        bounds.bottom = maxOf(bounds.bottom, pdfY + reach)
        number(pdfX)
        number(pdfY)
        if (operator != null) operators.append(operator).append('\n')
    }

    // In hundredths of a point, which are 0.0035 mm. By hand, as String.format takes most of the time of an export.
    private fun number(value: Float) {
        val hundredths = (value * 100).roundToInt()
        if (hundredths < 0) operators.append('-')
        val digits = abs(hundredths)
        operators.append(digits / 100).append('.').append(digits / 10 % 10).append(digits % 10).append(' ')
    }
}
