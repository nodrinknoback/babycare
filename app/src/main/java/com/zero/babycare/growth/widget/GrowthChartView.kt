package com.zero.babycare.growth.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.text.TextUtils
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import com.zero.babycare.R
import com.zero.babycare.growth.model.GrowthChartUiModel
import com.zero.babycare.statistics.widget.baselineBelow
import com.zero.babycare.statistics.widget.chartTextPaint
import com.zero.babycare.statistics.widget.fillPaint
import com.zero.babycare.statistics.widget.lineHeight
import com.zero.common.ext.getThemeColor
import com.zero.components.base.DrawsOwnFocusRing
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import com.zero.common.R as CommonR

/**
 * 成长曲线：WHO 百分位带（P3–P97 浅灰、P15–P85 深一层的灰、P50 中线）加宝宝的测量折线（成长类别色）。
 *
 * 横轴是月龄或日期，刻度写在下方；纵轴刻度写在右侧，最上面一格带单位。网格线画在百分位带下面，只在带外露出。
 * 点按一个测量点在上方显示气泡（「12月10日 · 6.8 kg · 约 P45」），再点一次或点空白处收起；
 * 每个测量点是一个读屏虚拟节点，键盘方向键可以逐点移动。
 */
class GrowthChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs), DrawsOwnFocusRing {

    private var chart: GrowthChartUiModel? = null
    private var selectedIndex = NONE

    private val lineWidth = resources.getDimension(R.dimen.growth_line_width)
    private val pointRadius = resources.getDimension(R.dimen.growth_point_radius)
    private val ringWidth = resources.getDimension(R.dimen.growth_point_ring)
    private val plotHeight = resources.getDimension(R.dimen.growth_chart_plot_height)
    private val minBubbleHeight = resources.getDimension(CommonR.dimen.dp_28)
    private val bubblePadding = resources.getDimension(CommonR.dimen.content_gap_medium)
    private val bubbleGap = resources.getDimension(CommonR.dimen.content_gap_small)
    private val gridWidth = max(1f, resources.getDimension(CommonR.dimen.separator_width))
    private val axisGap = resources.getDimension(CommonR.dimen.content_gap_small)
    private val gutterGap = resources.getDimension(CommonR.dimen.content_gap_medium)
    private val touchRadius = resources.getDimension(CommonR.dimen.min_touch_target) / 2

    private val growthColor = ContextCompat.getColor(context, CommonR.color.category_growth)
    private val outerBandPaint = fillPaint(getThemeColor(CommonR.attr.colorFill))
    private val innerBandPaint = fillPaint(getThemeColor(CommonR.attr.colorSeparator))
    private val gridPaint = fillPaint(getThemeColor(CommonR.attr.colorSeparator))
    private val medianPaint = strokePaint(getThemeColor(CommonR.attr.colorControlBorder),
        resources.getDimension(R.dimen.growth_median_width))
    private val linePaint = strokePaint(growthColor, lineWidth)
    private val pointPaint = fillPaint(growthColor)
    private val ringPaint = fillPaint(getThemeColor(CommonR.attr.colorSurface))
    private val bubblePaint = fillPaint(getThemeColor(CommonR.attr.colorFill))
    private val axisPaint = context.chartTextPaint(
        CommonR.style.TextAppearance_BabyCare_Caption, getThemeColor(CommonR.attr.colorTextHint)
    )
    private val bubbleTextPaint = context.chartTextPaint(
        CommonR.style.TextAppearance_BabyCare_Label, getThemeColor(CommonR.attr.colorTextPrimary)
    )
    // 大字号下按文字行高自动增高气泡，防止气泡文字上下裁切。
    private val bubbleHeight = max(minBubbleHeight, bubbleTextPaint.lineHeight() + bubbleGap * 2)
    private val focusPaint = strokePaint(getThemeColor(CommonR.attr.colorBrand),
        resources.getDimension(CommonR.dimen.focus_ring_width))

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private val rect = RectF()
    private val path = Path()
    private val accessibilityHelper = PointAccessibilityHelper()

    init {
        isFocusable = false
        ViewCompat.setAccessibilityDelegate(this, accessibilityHelper)
    }

    /** 换指标或数据变了收起气泡；同一组点重绑（比如重新加载）保留选中的点。 */
    fun setChart(chart: GrowthChartUiModel) {
        val previous = this.chart
        if (previous == null || previous.points.map { it.recordId } != chart.points.map { it.recordId } ||
            previous.yMin != chart.yMin || previous.yMax != chart.yMax
        ) {
            selectedIndex = NONE
        }
        this.chart = chart
        isFocusable = chart.points.isNotEmpty()
        contentDescription = chart.accessibilityText
        accessibilityHelper.invalidateRoot()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        accessibilityHelper.invalidateRoot()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = xLabelTop() + axisPaint.lineHeight() + paddingBottom
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(height.toInt() + 1, heightMeasureSpec)
        )
    }

    // ==================== 几何 ====================

    private fun plotTop(): Float = paddingTop + bubbleHeight + bubbleGap

    private fun plotBottom(): Float = plotTop() + plotHeight

    /** 纵轴刻度以网格线为中线，最下面一格会伸出半行；横轴文字从它下面开始，和右下角的「月龄」不打架。 */
    private fun xLabelTop(): Float = plotBottom() + axisPaint.lineHeight() / 2 + axisGap

    /** 左边留出半个测量点，出生时的点不会被切掉一半。 */
    private fun plotLeft(): Float = paddingLeft + pointRadius + ringWidth

    /** 右侧留出纵轴刻度和横轴名称的宽度。 */
    private fun plotRight(): Float {
        val data = chart ?: return width.toFloat()
        val labels = data.yTicks.map { it.label } + listOfNotNull(data.xTitle)
        val gutter = (labels.maxOfOrNull { axisPaint.measureText(it) } ?: 0f) + gutterGap
        return width - paddingRight - gutter
    }

    private fun xOf(data: GrowthChartUiModel, x: Float): Float {
        val span = (data.xMax - data.xMin).takeIf { it > 0f } ?: 1f
        return plotLeft() + (x - data.xMin) / span * (plotRight() - plotLeft())
    }

    private fun yOf(data: GrowthChartUiModel, y: Float): Float {
        val span = (data.yMax - data.yMin).takeIf { it > 0f } ?: 1f
        return plotBottom() - (y - data.yMin) / span * plotHeight
    }

    private fun pointBounds(index: Int): Rect {
        val data = chart ?: return Rect()
        val point = data.points.getOrNull(index) ?: return Rect()
        val cx = xOf(data, point.x)
        val cy = yOf(data, point.y)
        return Rect((cx - touchRadius).toInt(), (cy - touchRadius).toInt(), (cx + touchRadius).toInt(), (cy + touchRadius).toInt())
    }

    /** 离手指最近、且在半个触控目标以内的点。 */
    private fun indexAt(x: Float, y: Float): Int {
        val data = chart ?: return NONE
        var best = NONE
        var bestDistance = Float.MAX_VALUE
        data.points.forEachIndexed { index, point ->
            val distance = hypot(xOf(data, point.x) - x, yOf(data, point.y) - y)
            if (distance <= touchRadius && distance < bestDistance) {
                best = index
                bestDistance = distance
            }
        }
        return best
    }

    // ==================== 绘制 ====================

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val data = chart ?: return
        val left = plotLeft()
        val right = plotRight()
        if (right <= left) return
        drawGrid(canvas, data, left, right)
        drawBands(canvas, data)
        drawMeasurements(canvas, data)
        drawXAxis(canvas, data, left, right)
        if (selectedIndex != NONE) drawBubble(canvas, data)
    }

    private fun drawGrid(canvas: Canvas, data: GrowthChartUiModel, left: Float, right: Float) {
        val centerOffset = (axisPaint.fontMetrics.ascent + axisPaint.fontMetrics.descent) / 2
        data.yTicks.forEach { tick ->
            val y = yOf(data, tick.value)
            canvas.drawRect(left, y - gridWidth / 2, right, y + gridWidth / 2, gridPaint)
            canvas.drawText(tick.label, right + gutterGap, y - centerOffset, axisPaint)
        }
    }

    /** 外层带（P3–P97）、内层带（P15–P85）各是一个闭合区域，P50 一条线。 */
    private fun drawBands(canvas: Canvas, data: GrowthChartUiModel) {
        val bands = data.bands ?: return
        fillBetween(canvas, data, bands.xs, bands.p97, bands.p3, outerBandPaint)
        fillBetween(canvas, data, bands.xs, bands.p85, bands.p15, innerBandPaint)
        path.reset()
        bands.xs.forEachIndexed { index, x ->
            val px = xOf(data, x)
            val py = yOf(data, bands.p50[index])
            if (index == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        canvas.drawPath(path, medianPaint)
    }

    private fun fillBetween(canvas: Canvas, data: GrowthChartUiModel, xs: List<Float>, upper: List<Float>, lower: List<Float>, paint: Paint) {
        path.reset()
        xs.forEachIndexed { index, x ->
            val px = xOf(data, x)
            val py = yOf(data, upper[index])
            if (index == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        for (index in xs.indices.reversed()) path.lineTo(xOf(data, xs[index]), yOf(data, lower[index]))
        path.close()
        canvas.drawPath(path, paint)
    }

    /** 折线按时间先后连起来；点外圈一道卡片底色的环，压在折线和百分位带上也看得清。 */
    private fun drawMeasurements(canvas: Canvas, data: GrowthChartUiModel) {
        if (data.points.size > 1) {
            path.reset()
            data.points.forEachIndexed { index, point ->
                val px = xOf(data, point.x)
                val py = yOf(data, point.y)
                if (index == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            canvas.drawPath(path, linePaint)
        }
        val focused = accessibilityHelper.keyboardFocusedVirtualViewId
        data.points.forEachIndexed { index, point ->
            val px = xOf(data, point.x)
            val py = yOf(data, point.y)
            val radius = if (index == selectedIndex) pointRadius * SELECTED_SCALE else pointRadius
            canvas.drawCircle(px, py, radius + ringWidth, ringPaint)
            canvas.drawCircle(px, py, radius, pointPaint)
            if (index == focused) canvas.drawCircle(px, py, touchRadius - focusPaint.strokeWidth, focusPaint)
        }
    }

    private fun drawXAxis(canvas: Canvas, data: GrowthChartUiModel, left: Float, right: Float) {
        val baseline = axisPaint.baselineBelow(xLabelTop())
        data.xTicks.forEach { tick ->
            val textWidth = axisPaint.measureText(tick.label)
            val x = (xOf(data, tick.value) - textWidth / 2).coerceInSafe(paddingLeft.toFloat(), right - textWidth)
            canvas.drawText(tick.label, x, baseline, axisPaint)
        }
        data.xTitle?.let { canvas.drawText(it, right + gutterGap, baseline, axisPaint) }
    }

    /** 气泡画在图表上方预留的一行里，水平方向跟着点，靠边时收进视图内；一条细线连到点上。 */
    private fun drawBubble(canvas: Canvas, data: GrowthChartUiModel) {
        val point = data.points.getOrNull(selectedIndex) ?: return
        val available = (width - paddingLeft - paddingRight - bubblePadding * 2).coerceAtLeast(0f)
        val shown = TextUtils.ellipsize(point.description, bubbleTextPaint, available, TextUtils.TruncateAt.END).toString()
        val bubbleWidth = bubbleTextPaint.measureText(shown) + bubblePadding * 2
        val cx = xOf(data, point.x)
        val cy = yOf(data, point.y)
        val bubbleLeft = (cx - bubbleWidth / 2).coerceInSafe(paddingLeft.toFloat(), width - paddingRight - bubbleWidth)
        val top = paddingTop.toFloat()
        canvas.drawRect(cx - gridWidth / 2, top + bubbleHeight, cx + gridWidth / 2, cy - pointRadius * SELECTED_SCALE, gridPaint)
        rect.set(bubbleLeft, top, bubbleLeft + bubbleWidth, top + bubbleHeight)
        canvas.drawRoundRect(rect, bubbleHeight / 2, bubbleHeight / 2, bubblePaint)
        val baseline = top + bubbleHeight / 2 - (bubbleTextPaint.fontMetrics.ascent + bubbleTextPaint.fontMetrics.descent) / 2
        canvas.drawText(shown, bubbleLeft + bubblePadding, baseline, bubbleTextPaint)
    }

    /** 极窄宽度或超大字号下上限可能小于下限，避免 coerceIn 抛 IllegalArgumentException。 */
    private fun Float.coerceInSafe(min: Float, max: Float): Float = if (max < min) min else coerceIn(min, max)

    // ==================== 触摸 ====================

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || chart == null) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
            }
            MotionEvent.ACTION_UP -> if (abs(event.x - downX) <= touchSlop && abs(event.y - downY) <= touchSlop) {
                performClick()
                toggle(indexAt(event.x, event.y))
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun toggle(index: Int): Boolean {
        val previous = selectedIndex
        val exists = chart?.points?.getOrNull(index) != null
        selectedIndex = if (!exists || index == selectedIndex) NONE else index
        invalidate()
        if (previous != NONE) accessibilityHelper.invalidateVirtualView(previous)
        if (selectedIndex != NONE) {
            accessibilityHelper.invalidateVirtualView(selectedIndex)
            accessibilityHelper.sendEventForVirtualView(selectedIndex, AccessibilityEvent.TYPE_VIEW_SELECTED)
        }
        return exists
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        accessibilityHelper.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        accessibilityHelper.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        accessibilityHelper.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
    }

    /** 每个测量点一个节点，读「12月10日 · 6.8 kg · 约 P45」；点按和触摸一样显示气泡。 */
    private inner class PointAccessibilityHelper : ExploreByTouchHelper(this@GrowthChartView) {

        override fun getVirtualViewAt(x: Float, y: Float): Int = indexAt(x, y).takeIf { it != NONE } ?: INVALID_ID

        override fun getVisibleVirtualViews(virtualViewIds: MutableList<Int>) {
            chart?.points?.indices?.forEach { virtualViewIds.add(it) }
        }

        override fun onPopulateNodeForVirtualView(virtualViewId: Int, node: AccessibilityNodeInfoCompat) {
            val point = chart?.points?.getOrNull(virtualViewId)
            if (point == null) {
                node.contentDescription = ""
                node.setBoundsInParent(Rect())
                return
            }
            node.contentDescription = point.description
            node.className = "android.widget.Button"
            node.isFocusable = true
            node.isClickable = true
            node.isSelected = virtualViewId == selectedIndex
            node.setBoundsInParent(pointBounds(virtualViewId))
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
        }

        override fun onPerformActionForVirtualView(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean =
            action == AccessibilityNodeInfoCompat.ACTION_CLICK && toggle(virtualViewId)

        override fun onVirtualViewKeyboardFocusChanged(virtualViewId: Int, hasFocus: Boolean) {
            invalidate()
        }
    }

    private fun strokePaint(color: Int, width: Float): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = width
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    private companion object {
        const val NONE = -1
        const val SELECTED_SCALE = 1.4f
    }
}
