package com.zora.camx7

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

class CameraGridView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xBFFFFFFF.toInt()
        strokeWidth = resources.displayMetrics.density
        style = Paint.Style.STROKE
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val thirdWidth = width / 3f
        val thirdHeight = height / 3f
        for (index in 1..2) {
            val x = thirdWidth * index
            val y = thirdHeight * index
            canvas.drawLine(x, 0f, x, height.toFloat(), linePaint)
            canvas.drawLine(0f, y, width.toFloat(), y, linePaint)
        }
    }
}
