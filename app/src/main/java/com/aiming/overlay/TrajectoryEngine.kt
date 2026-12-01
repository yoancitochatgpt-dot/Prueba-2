package com.aiming.overlay

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

data class AimLines(
    val cueBall: PointF?,
    val firstHit: PointF?,
    val bounceHit: PointF?,
    val thirdLineEnd: PointF?
)

object TrajectoryEngine {

    fun detectCueBall(
        bitmap: Bitmap,
        tableLeft: Float,
        tableTop: Float,
        tableRight: Float,
        tableBottom: Float
    ): PointF? {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return null

        val startX = (tableLeft * w).toInt().coerceIn(0, w - 1)
        val endX = (tableRight * w).toInt().coerceIn(startX + 1, w)
        val startY = (tableTop * h).toInt().coerceIn(0, h - 1)
        val endY = (tableBottom * h).toInt().coerceIn(startY + 1, h)

        var sumX = 0.0
        var sumY = 0.0
        var count = 0

        val step = max(2, min(w, h) / 180)
        for (y in startY until endY step step) {
            for (x in startX until endX step step) {
                val px = bitmap.getPixel(x, y)
                val r = Color.red(px)
                val g = Color.green(px)
                val b = Color.blue(px)

                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val isWhite = r > 225 && g > 225 && b > 225 && (maxC - minC) < 28

                if (isWhite) {
                    sumX += x
                    sumY += y
                    count++
                }
            }
        }

        if (count < 4) return null
        return PointF((sumX / count).toFloat(), (sumY / count).toFloat())
    }

    fun computeLines(
        cueBall: PointF?,
        angleDeg: Float,
        tableLeft: Float,
        tableTop: Float,
        tableRight: Float,
        tableBottom: Float,
        ballRadius: Float = 18f
    ): AimLines {
        if (cueBall == null) {
            return AimLines(null, null, null, null)
        }

        val leftBound = tableLeft + ballRadius
        val rightBound = tableRight - ballRadius
        val topBound = tableTop + ballRadius
        val bottomBound = tableBottom - ballRadius

        if (rightBound <= leftBound || bottomBound <= topBound) {
            return AimLines(cueBall, null, null, null)
        }

        val rad = Math.toRadians(angleDeg.toDouble())
        var dx = cos(rad).toFloat()
        var dy = sin(rad).toFloat()

        if (abs(dx) < 1e-4f) dx = 1e-4f
        if (abs(dy) < 1e-4f) dy = 1e-4f

        val firstHit = intersectRayWithBox(cueBall.x, cueBall.y, dx, dy, leftBound, topBound, rightBound, bottomBound)
            ?: return AimLines(cueBall, null, null, null)

        var rdx = dx
        var rdy = dy
        val eps = 1.5f
        if (abs(firstHit.x - leftBound) <= eps || abs(firstHit.x - rightBound) <= eps) {
            rdx = -dx
        }
        if (abs(firstHit.y - topBound) <= eps || abs(firstHit.y - bottomBound) <= eps) {
            rdy = -dy
        }

        val bounceHit = intersectRayWithBox(firstHit.x, firstHit.y, rdx, rdy, leftBound, topBound, rightBound, bottomBound)

        val perpX = -dy * 24f
        val perpY = dx * 24f
        val thirdStartX = (cueBall.x + perpX).coerceIn(leftBound, rightBound)
        val thirdStartY = (cueBall.y + perpY).coerceIn(topBound, bottomBound)
        val thirdEnd = intersectRayWithBox(thirdStartX, thirdStartY, dx, dy, leftBound, topBound, rightBound, bottomBound)

        return AimLines(
            cueBall = cueBall,
            firstHit = firstHit,
            bounceHit = bounceHit,
            thirdLineEnd = thirdEnd
        )
    }

    private fun intersectRayWithBox(
        ox: Float,
        oy: Float,
        dx: Float,
        dy: Float,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ): PointF? {
        var tMin = Float.POSITIVE_INFINITY

        if (dx > 0f) {
            val t = (right - ox) / dx
            if (t > 0f && t < tMin) tMin = t
        } else if (dx < 0f) {
            val t = (left - ox) / dx
            if (t > 0f && t < tMin) tMin = t
        }

        if (dy > 0f) {
            val t = (bottom - oy) / dy
            if (t > 0f && t < tMin) tMin = t
        } else if (dy < 0f) {
            val t = (top - oy) / dy
            if (t > 0f && t < tMin) tMin = t
        }

        if (!tMin.isFinite() || tMin <= 0f) return null
        return PointF(ox + dx * tMin, oy + dy * tMin)
    }
}
