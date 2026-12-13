package com.omer.obdariza

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View

/** Sade çizgi grafik: her seri kendi 0..maks ölçeğinde çizilir. */
class LineChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    data class Series(val label: String, val color: Int, val points: List<Pair<Long, Double>>)

    private var series: List<Series> = emptyList()
    private val density = resources.displayMetrics.density

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val gridPaint = Paint().apply {
        color = Color.argb(40, 128, 128, 128)
        strokeWidth = 1f * density
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 12f * density
    }

    fun setSeries(s: List<Series>) {
        series = s
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (180 * density).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val top = 20f * density
        val h = height - top
        for (i in 0..4) {
            val y = top + h * i / 4
            canvas.drawLine(0f, y, width.toFloat(), y, gridPaint)
        }
        val tMax = series.flatMap { it.points }.maxOfOrNull { it.first }?.coerceAtLeast(1) ?: return
        var legendX = 0f
        for (s in series) {
            val vMax = s.points.maxOfOrNull { it.second }?.takeIf { it > 0 } ?: 1.0
            val path = Path()
            s.points.forEachIndexed { i, (t, v) ->
                val x = width * t.toFloat() / tMax
                val y = top + h - (h * (v / vMax)).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            linePaint.color = s.color
            canvas.drawPath(path, linePaint)
            textPaint.color = s.color
            val legend = "${s.label} (maks ${"%.0f".format(vMax)})"
            canvas.drawText(legend, legendX, 14f * density, textPaint)
            legendX += textPaint.measureText(legend) + 16f * density
        }
    }
}
