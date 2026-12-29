package com.ethran.notable.editor.utils

import com.ethran.notable.data.db.Stroke

/**
 * A quarter turn or a flip. The point ([x], [y]) from its middle goes to ([xx]·x + [xy]·y, [yx]·x + [yy]·y), with y
 * pointing down.
 */
enum class StrokeTurn(val xx: Int, val xy: Int, val yx: Int, val yy: Int) {
    CLOCKWISE(0, -1, 1, 0),
    LEFT_TO_RIGHT(-1, 0, 0, 1),
    TOP_TO_BOTTOM(1, 0, 0, -1),
}

/** [stroke] after [turn] around the point ([aroundX], [aroundY]) of its page. */
fun turnStroke(stroke: Stroke, turn: StrokeTurn, aroundX: Float, aroundY: Float): Stroke {
    val dx = aroundX - (turn.xx * aroundX + turn.xy * aroundY)
    val dy = aroundY - (turn.yx * aroundX + turn.yy * aroundY)
    fun x(x: Float, y: Float) = turn.xx * x + turn.xy * y + dx
    fun y(x: Float, y: Float) = turn.yx * x + turn.yy * y + dy

    // Two opposite corners stay opposite, though not the same ones.
    val x1 = x(stroke.left, stroke.top)
    val x2 = x(stroke.right, stroke.bottom)
    val y1 = y(stroke.left, stroke.top)
    val y2 = y(stroke.right, stroke.bottom)
    return stroke.copy(
        points = stroke.points.turned(turn, dx, dy),
        left = minOf(x1, x2), right = maxOf(x1, x2), top = minOf(y1, y2), bottom = maxOf(y1, y2),
    )
}
