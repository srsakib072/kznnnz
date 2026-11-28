package com.tapdeck.remote

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/** Touchpad: 1 finger moves, tap = left click, 2-finger tap = right click, 2-finger drag = scroll. */
class PadView(
    ctx: Context,
    private val onMove: (Float, Float) -> Unit,
    private val onScroll: (Float) -> Unit,
    private val onTap: (Boolean) -> Unit
) : View(ctx) {
    private val d = resources.displayMetrics.density
    private var lx = 0f
    private var ly = 0f
    private var t0 = 0L
    private var moved = 0f
    private var fingers = 0
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF27414B.toInt() }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF7B909A.toInt(); textSize = 15f * d; textAlign = Paint.Align.CENTER
    }

    override fun onDraw(c: Canvas) {
        val step = 18f * d
        var y = step / 2
        while (y < height) {
            var x = step / 2
            while (x < width) { c.drawCircle(x, y, 1.2f * d, dot); x += step }
            y += step
        }
        c.drawText("Touchpad", width / 2f, height / 2f, txt)
    }

    private fun centroid(e: MotionEvent, skip: Int) {
        var sx = 0f
        var sy = 0f
        var n = 0
        for (i in 0 until e.pointerCount) if (i != skip) { sx += e.getX(i); sy += e.getY(i); n++ }
        if (n > 0) { lx = sx / n; ly = sy / n }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { t0 = e.eventTime; moved = 0f; fingers = 1; centroid(e, -1) }
            MotionEvent.ACTION_POINTER_DOWN -> { fingers = maxOf(fingers, e.pointerCount); centroid(e, -1) }
            MotionEvent.ACTION_POINTER_UP -> centroid(e, e.actionIndex)
            MotionEvent.ACTION_MOVE -> {
                val ox = lx
                val oy = ly
                centroid(e, -1)
                val dx = lx - ox
                val dy = ly - oy
                moved += abs(dx) + abs(dy)
                if (e.pointerCount > 1) onScroll(dy) else onMove(dx, dy)
            }
            MotionEvent.ACTION_UP -> {
                if (e.eventTime - t0 < 250 && moved < 10f * d) onTap(fingers > 1)
                fingers = 0
            }
        }
        return true
    }
}

/** Slim strip at the side of the keyboard: drag down = scroll down, drag up = scroll up. */
class StripView(ctx: Context, private val onDelta: (Float) -> Unit) : View(ctx) {
    private val d = resources.displayMetrics.density
    private var ly = 0f
    private val line = Paint().apply { color = 0xFF27414B.toInt(); strokeWidth = 2f * d }
    private val arrow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF7B909A.toInt(); textSize = 12f * d; textAlign = Paint.Align.CENTER
    }

    override fun onDraw(c: Canvas) {
        var y = 26f * d
        while (y < height - 22f * d) { c.drawLine(0f, y, width.toFloat(), y, line); y += 10f * d }
        c.drawText("▲", width / 2f, 18f * d, arrow)
        c.drawText("▼", width / 2f, height - 8f * d, arrow)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> ly = e.y
            MotionEvent.ACTION_MOVE -> { onDelta(e.y - ly); ly = e.y }
        }
        return true
    }
}
