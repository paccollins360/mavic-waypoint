package com.mavicwaypoint

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View

class MapCompassView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    var heading: Float? = null
        set(value) {
            field = value
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arrow = Path()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(cx, cy) - 2f * resources.displayMetrics.density
        if (radius <= 0f) return

        paint.style = Paint.Style.FILL
        paint.color = Color.argb(190, 0, 15, 20)
        canvas.drawCircle(cx, cy, radius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f * resources.displayMetrics.density
        paint.color = Color.LTGRAY
        canvas.drawCircle(cx, cy, radius, paint)
        paint.strokeWidth = resources.displayMetrics.density
        paint.color = Color.DKGRAY
        canvas.drawCircle(cx, cy, radius * 0.65f, paint)

        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 11f * resources.displayMetrics.scaledDensity
        paint.color = Color.WHITE
        canvas.drawText("N", cx, cy - radius + paint.textSize, paint)

        val currentHeading = heading
        if (currentHeading == null) {
            canvas.drawText("--", cx, cy + paint.textSize / 3, paint)
        } else {
            canvas.save()
            canvas.rotate(currentHeading, cx, cy)
            arrow.reset()
            arrow.moveTo(cx, cy - radius * 0.52f)
            arrow.lineTo(cx - radius * 0.16f, cy + radius * 0.20f)
            arrow.lineTo(cx, cy + radius * 0.08f)
            arrow.lineTo(cx + radius * 0.16f, cy + radius * 0.20f)
            arrow.close()
            paint.color = Color.rgb(41, 182, 246)
            canvas.drawPath(arrow, paint)
            canvas.restore()
        }
    }
}
