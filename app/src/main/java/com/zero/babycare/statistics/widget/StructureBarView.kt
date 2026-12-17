package com.zero.babycare.statistics.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.zero.babycare.R
import com.zero.common.R as CommonR

/**
 * 结构占比的横向堆叠条：每段按次数占宽，段与段之间留一道细缝，整条两端圆角。
 * 只是图例的图形化，名称、次数和占比都写在下面的图例行里，读屏跳过这条（不只靠颜色）。
 */
class StructureBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var segments: List<Pair<Int, Int>> = emptyList()
    private val paint = fillPaint(0)
    private val clip = Path()
    private val rect = RectF()
    private val barHeight = resources.getDimension(R.dimen.statistics_structure_bar_height)
    private val gap = resources.getDimension(CommonR.dimen.dp_2)

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** @param segments 次数到颜色（ColorInt），按图例顺序。 */
    fun setSegments(segments: List<Pair<Int, Int>>) {
        this.segments = segments.filter { it.first > 0 }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(barHeight.toInt() + paddingTop + paddingBottom, heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val total = segments.sumOf { it.first }
        if (total <= 0) return
        val left = paddingLeft.toFloat()
        val right = (width - paddingRight).toFloat()
        val top = paddingTop.toFloat()
        val bottom = top + barHeight
        val usable = right - left - gap * (segments.size - 1)
        clip.reset()
        clip.addRoundRect(left, top, right, bottom, barHeight / 2, barHeight / 2, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        var x = left
        segments.forEachIndexed { index, (count, color) ->
            val end = if (index == segments.lastIndex) right else x + usable * count / total
            paint.color = color
            rect.set(x, top, end, bottom)
            canvas.drawRect(rect, paint)
            x = end + gap
        }
        canvas.restore()
    }
}
