package com.aiming.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class OverlayCanvasView(context: Context) : View(context) {

    var tableRectNorm = RectF(0.12f, 0.22f, 0.88f, 0.78f)
    var aimAngleDeg: Float = 0f
    var calibrationMode: Boolean = false
    var onAngleChanged: ((Float) -> Unit)? = null

    private var lines: AimLines = AimLines(null, null, null, null)
    private var activeCornerIndex: Int = -1

    private val directPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 5f
        style = Paint.Style.STROKE
    }

    private val bouncePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E5FF")
        strokeWidth = 4f
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(18f, 12f), 0f)
    }

    private val thirdLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFD54F")
        strokeWidth = 3.5f
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(12f, 12f), 0f)
    }

    private val targetPointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF5252")
        style = Paint.Style.FILL
    }

    private val tableBoxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8000E676")
        strokeWidth = 4f
        style = Paint.Style.STROKE
    }

    private val cornerHandlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00E676")
        style = Paint.Style.FILL
    }

    fun updateLines(newLines: AimLines) {
        lines = newLines
        postInvalidateOnAnimation()
    }

    private fun tableRectPx(): RectF {
        val w = width.toFloat()
        val h = height.toFloat()
        return RectF(
            tableRectNorm.left * w,
            tableRectNorm.top * h,
            tableRectNorm.right * w,
            tableRectNorm.bottom * h
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        val box = tableRectPx()

        if (calibrationMode) {
            canvas.drawRect(box, tableBoxPaint)
            val corners = arrayOf(
                PointF(box.left, box.top),
                PointF(box.right, box.top),
                PointF(box.right, box.bottom),
                PointF(box.left, box.bottom)
            )
            for (c in corners) {
                canvas.drawCircle(c.x, c.y, 24f, cornerHandlePaint)
            }
        }

        val cue = lines.cueBall ?: return
        val first = lines.firstHit ?: return

        canvas.drawLine(cue.x, cue.y, first.x, first.y, directPaint)
        canvas.drawCircle(first.x, first.y, 12f, targetPointPaint)

        val bounce = lines.bounceHit
        if (bounce != null) {
            canvas.drawLine(first.x, first.y, bounce.x, bounce.y, bouncePaint)
            canvas.drawCircle(bounce.x, bounce.y, 9f, bouncePaint)
        }

        val thirdEnd = lines.thirdLineEnd
        if (thirdEnd != null) {
            val rad = Math.toRadians(aimAngleDeg.toDouble())
            val perpX = (-sin(rad) * 24f).toFloat()
            val perpY = (cos(rad) * 24f).toFloat()
            canvas.drawLine(cue.x + perpX, cue.y + perpY, thirdEnd.x, thirdEnd.y, thirdLinePaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!calibrationMode) return false
        if (width <= 0 || height <= 0) return false

        val box = tableRectPx()
        val corners = arrayOf(
            PointF(box.left, box.top),
            PointF(box.right, box.top),
            PointF(box.right, box.bottom),
            PointF(box.left, box.bottom)
        )

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activeCornerIndex = -1
                for (i in corners.indices) {
                    val dx = event.x - corners[i].x
                    val dy = event.y - corners[i].y
                    if (dx * dx + dy * dy <= 56f * 56f) {
                        activeCornerIndex = i
                        return true
                    }
                }
                val cue = lines.cueBall
                if (cue != null) {
                    val deg = Math.toDegrees(atan2((event.y - cue.y).toDouble(), (event.x - cue.x).toDouble())).toFloat()
                    aimAngleDeg = deg
                    onAngleChanged?.invoke(deg)
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (activeCornerIndex != -1) {
                    val nx = (event.x / width.toFloat()).coerceIn(0.02f, 0.98f)
                    val ny = (event.y / height.toFloat()).coerceIn(0.02f, 0.98f)
                    when (activeCornerIndex) {
                        0 -> {
                            tableRectNorm.left = nx.coerceAtMost(tableRectNorm.right - 0.15f)
                            tableRectNorm.top = ny.coerceAtMost(tableRectNorm.bottom - 0.15f)
                        }
                        1 -> {
                            tableRectNorm.right = nx.coerceAtLeast(tableRectNorm.left + 0.15f)
                            tableRectNorm.top = ny.coerceAtMost(tableRectNorm.bottom - 0.15f)
                        }
                        2 -> {
                            tableRectNorm.right = nx.coerceAtLeast(tableRectNorm.left + 0.15f)
                            tableRectNorm.bottom = ny.coerceAtLeast(tableRectNorm.top + 0.15f)
                        }
                        3 -> {
                            tableRectNorm.left = nx.coerceAtMost(tableRectNorm.right - 0.15f)
                            tableRectNorm.bottom = ny.coerceAtLeast(tableRectNorm.top + 0.15f)
                        }
                    }
                    invalidate()
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeCornerIndex = -1
                return true
            }
        }
        return false
    }
}
