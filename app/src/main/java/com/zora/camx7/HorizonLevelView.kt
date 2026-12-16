package com.zora.camx7

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.AttributeSet
import android.view.View
import kotlin.math.atan2

/** Sensor-based roll indicator. It uses the device accelerometer only; it does not claim to lock video. */
class HorizonLevelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs), SensorEventListener {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private var roll = 0f
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xF2FFFFFF.toInt()
        strokeWidth = 2.2f * resources.displayMetrics.density
        style = Paint.Style.STROKE
    }
    private val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFD66B.toInt()
        strokeWidth = 2f * resources.displayMetrics.density
        style = Paint.Style.STROKE
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 11f * resources.displayMetrics.scaledDensity
            textAlign = Paint.Align.CENTER
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        accelerometer?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    override fun onDetachedFromWindow() {
        sensorManager.unregisterListener(this)
        super.onDetachedFromWindow()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return
        val target = Math.toDegrees(atan2(event.values[0].toDouble(), event.values[1].toDouble())).toFloat()
        var delta = ((target - roll + 540f) % 360f) - 180f
        roll += delta * 0.18f
        invalidate()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val half = width.coerceAtMost(height) * 0.27f
        canvas.save()
        canvas.rotate(-roll, cx, cy)
        canvas.drawLine(cx - half, cy, cx + half, cy, linePaint)
        canvas.drawCircle(cx, cy, 7f * resources.displayMetrics.density, centerPaint)
        canvas.restore()
        val normalized = ((roll % 360f) + 360f) % 360f
        val signed = if (normalized > 180f) normalized - 360f else normalized
        canvas.drawText(String.format(java.util.Locale.US, "%+.1f°", signed), cx, cy + half + 28f * resources.displayMetrics.density, textPaint)
    }
}