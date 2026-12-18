package com.zero.babycare.statistics.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import androidx.annotation.ColorInt
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import com.zero.babycare.R
import com.zero.babycare.statistics.model.BarSeriesUiModel
import com.zero.common.ext.getThemeColor
import com.zero.components.base.DrawsOwnFocusRing
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import com.zero.common.R as CommonR

/**
 * 统计柱状图：周 7 根、月按天、年 12 根按月（日均）。还没到的日子不画，记录为 0 的画一小截灰色。
 *
 * 点按一根柱子在上方显示气泡（「12月15日，7次 · 420 ml」），其余柱子变淡；再点一次或点空白处收起。
 * 每根柱子是一个读屏虚拟节点，朗读内容和气泡一致，键盘方向键可以逐根移动。
 */
class StatisticsBarChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs), DrawsOwnFocusRing {

    private var series: BarSeriesUiModel? = null
    private var selectedIndex = NONE

    private val barPaint = fillPaint(0)
    private val zeroPaint = fillPaint(getThemeColor(CommonR.attr.colorFill))
    private val gridPaint = fillPaint(getThemeColor(CommonR.attr.colorSeparator))
    private val bubblePaint = fillPaint(getThemeColor(CommonR.attr.colorFill))
    private val axisPaint = context.chartTextPaint(
        CommonR.style.TextAppearance_BabyCare_Caption, getThemeColor(CommonR.attr.colorTextHint)
    )
    private val bubbleTextPaint = context.chartTextPaint(
        CommonR.style.TextAppearance_BabyCare_Label, getThemeColor(CommonR.attr.colorTextPrimary)
    )
    private val focusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = resources.getDimension(CommonR.dimen.focus_ring_width)
        color = getThemeColor(CommonR.attr.colorBrand)
    }

    private val plotHeight = resources.getDimension(R.dimen.statistics_bar_plot_height)
    private val bubblePadding = resources.getDimension(CommonR.dimen.content_gap_medium)
    private val bubbleGap = resources.getDimension(CommonR.dimen.content_gap_small)
    // 大字号下按气泡文字行高自动增高气泡，防止文字上下裁切。
    private val bubbleHeight = max(
        resources.getDimension(R.dimen.statistics_bar_bubble_height),
        bubbleTextPaint.lineHeight() + bubbleGap * 2
    )
    private val maxBarWidth = resources.getDimension(R.dimen.statistics_bar_max_width)
    private val barRadius = resources.getDimension(R.dimen.statistics_bar_radius)
    private val minBarHeight = resources.getDimension(CommonR.dimen.dp_2)
    private val gridWidth = max(1f, resources.getDimension(CommonR.dimen.separator_width))
    private val axisGap = resources.getDimension(CommonR.dimen.content_gap_small)
    private val gutterGap = resources.getDimension(CommonR.dimen.content_gap_medium)

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private val rect = RectF()
    private val path = Path()
    private val accessibilityHelper = BarAccessibilityHelper()

    init {
        isFocusable = false
        ViewCompat.setAccessibilityDelegate(this, accessibilityHelper)
    }

    /** 换数据时收起气泡；同一组数据重绑（比如重新加载）保留选中的柱子。 */
    fun setSeries(series: BarSeriesUiModel, @ColorInt color: Int) {
        val previous = this.series
        if (previous == null || previous.metric != series.metric || previous.periodKey != series.periodKey ||
            previous.points.size != series.points.size || series.points.getOrNull(selectedIndex)?.value == null
        ) {
            selectedIndex = NONE
        }
        this.series = series
        isFocusable = series.points.any { it.value != null }
        barPaint.color = color
        accessibilityHelper.invalidateRoot()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        accessibilityHelper.invalidateRoot()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = paddingTop + paddingBottom + bubbleHeight + bubbleGap + plotHeight + axisGap + axisPaint.lineHeight()
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(height.toInt() + 1, heightMeasureSpec)
        )
    }

    // ==================== 几何 ====================

    private fun plotTop(): Float = paddingTop + bubbleHeight + bubbleGap

    private fun plotBottom(): Float = plotTop() + plotHeight

    /** 右侧留出纵轴刻度（上限和 0）的宽度，柱子不会压到刻度文字。 */
    private fun plotRight(): Float {
        val maxLabel = series?.maxLabel.orEmpty()
        val gutter = max(axisPaint.measureText(maxLabel), axisPaint.measureText(ZERO)) + gutterGap
        return width - paddingRight - gutter
    }

    private fun plotLeft(): Float = paddingLeft.toFloat()

    private fun slotWidth(): Float {
        val count = series?.points?.size ?: 0
        return if (count == 0) 0f else (plotRight() - plotLeft()) / count
    }

    private fun slotCenter(index: Int): Float = plotLeft() + slotWidth() * (index + 0.5f)

    private fun barWidth(): Float = min(slotWidth() * BAR_FILL, maxBarWidth).coerceAtLeast(minBarHeight)

    private fun slotBounds(index: Int): Rect {
        val left = plotLeft() + slotWidth() * index
        return Rect(left.toInt(), plotTop().toInt(), (left + slotWidth()).toInt(), plotBottom().toInt())
    }

    private fun indexAt(x: Float, y: Float): Int {
        val count = series?.points?.size ?: return NONE
        val slot = slotWidth()
        if (count == 0 || slot <= 0f || x < plotLeft() || x > plotRight() || y < plotTop() || y > plotBottom()) return NONE
        return ((x - plotLeft()) / slot).toInt().coerceIn(0, count - 1)
    }

    // ==================== 绘制 ====================

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val data = series ?: return
        val left = plotLeft()
        val right = plotRight()
        val top = plotTop()
        val bottom = plotBottom()
        if (right <= left) return
        // 上限线和 0 线，刻度写在右侧
        canvas.drawRect(left, top, right, top + gridWidth, gridPaint)
        canvas.drawRect(left, bottom - gridWidth, right, bottom, gridPaint)
        val labelX = right + gutterGap
        val centerOffset = (axisPaint.fontMetrics.ascent + axisPaint.fontMetrics.descent) / 2
        canvas.drawText(data.maxLabel, labelX, top - centerOffset, axisPaint)
        canvas.drawText(ZERO, labelX, bottom - centerOffset, axisPaint)

        val barWidth = barWidth()
        val radius = min(barRadius, barWidth / 2)
        data.points.forEachIndexed { index, point ->
            val value = point.value ?: return@forEachIndexed
            val center = slotCenter(index)
            val fraction = if (data.maxValue > 0f) (value / data.maxValue).coerceIn(0f, 1f) else 0f
            val barTop = min(bottom - fraction * plotHeight, bottom - minBarHeight)
            rect.set(center - barWidth / 2, barTop, center + barWidth / 2, bottom)
            val paint = if (value <= 0f) zeroPaint else barPaint
            paint.alpha = if (selectedIndex == NONE || selectedIndex == index) OPAQUE else DIMMED_ALPHA
            drawTopRoundedBar(canvas, rect, radius, paint)
            paint.alpha = OPAQUE
            if (index == accessibilityHelper.keyboardFocusedVirtualViewId) {
                val bounds = slotBounds(index)
                val inset = focusPaint.strokeWidth / 2
                rect.set(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset)
                canvas.drawRoundRect(rect, barRadius, barRadius, focusPaint)
            }
        }
        drawXLabels(canvas, data)
        if (selectedIndex != NONE) drawBubble(canvas, data)
    }

    /** 柱子只有顶端是圆角，底端贴着 0 线。 */
    private fun drawTopRoundedBar(canvas: Canvas, bar: RectF, radius: Float, paint: Paint) {
        val r = min(radius, bar.height())
        path.reset()
        path.addRoundRect(bar, floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f), Path.Direction.CW)
        canvas.drawPath(path, paint)
    }

    private fun drawXLabels(canvas: Canvas, data: BarSeriesUiModel) {
        val baseline = axisPaint.baselineBelow(plotBottom() + axisGap)
        val left = plotLeft()
        val right = plotRight()
        data.axisLabels.forEachIndexed { index, label ->
            if (label.isEmpty()) return@forEachIndexed
            val textWidth = axisPaint.measureText(label)
            val x = (slotCenter(index) - textWidth / 2).coerceInSafe(left, right - textWidth)
            canvas.drawText(label, x, baseline, axisPaint)
        }
    }

    /** 气泡画在图表上方预留的一行里，水平方向跟着柱子，靠边时收进视图内。 */
    private fun drawBubble(canvas: Canvas, data: BarSeriesUiModel) {
        val text = data.points.getOrNull(selectedIndex)?.bubbleText?.takeIf { it.isNotEmpty() } ?: return
        val available = (width - paddingLeft - paddingRight - bubblePadding * 2).coerceAtLeast(0f)
        val shown = android.text.TextUtils.ellipsize(text, bubbleTextPaint, available, android.text.TextUtils.TruncateAt.END).toString()
        val bubbleWidth = bubbleTextPaint.measureText(shown) + bubblePadding * 2
        val center = slotCenter(selectedIndex)
        val bubbleLeft = (center - bubbleWidth / 2).coerceInSafe(paddingLeft.toFloat(), width - paddingRight - bubbleWidth)
        val top = paddingTop.toFloat()
        rect.set(bubbleLeft, top, bubbleLeft + bubbleWidth, top + bubbleHeight)
        canvas.drawRoundRect(rect, bubbleHeight / 2, bubbleHeight / 2, bubblePaint)
        val baseline = top + bubbleHeight / 2 - (bubbleTextPaint.fontMetrics.ascent + bubbleTextPaint.fontMetrics.descent) / 2
        canvas.drawText(shown, bubbleLeft + bubblePadding, baseline, bubbleTextPaint)
        // 气泡到柱子之间一条细线，指明说的是哪一根
        canvas.drawRect(center - gridWidth / 2, top + bubbleHeight, center + gridWidth / 2, plotBottom(), gridPaint)
    }

    /** 极窄宽度或大字号下上限可能小于下限，避免 coerceIn 抛出 IllegalArgumentException。 */
    private fun Float.coerceInSafe(min: Float, max: Float): Float = if (max < min) min else coerceIn(min, max)

    // ==================== 触摸 ====================

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || series == null) return super.onTouchEvent(event)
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
        val point = series?.points?.getOrNull(index)
        selectedIndex = if (point?.value == null || index == selectedIndex) NONE else index
        invalidate()
        if (previous != NONE) accessibilityHelper.invalidateVirtualView(previous)
        if (selectedIndex != NONE) {
            accessibilityHelper.invalidateVirtualView(selectedIndex)
            accessibilityHelper.sendEventForVirtualView(selectedIndex, AccessibilityEvent.TYPE_VIEW_SELECTED)
        }
        return point?.value != null
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        accessibilityHelper.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        accessibilityHelper.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        accessibilityHelper.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
    }

    /** 每根有数据的柱子一个节点，读「12月15日，7次 · 420 ml」；点按和触摸一样显示气泡。 */
    private inner class BarAccessibilityHelper : ExploreByTouchHelper(this@StatisticsBarChartView) {

        override fun getVirtualViewAt(x: Float, y: Float): Int {
            val index = indexAt(x, y)
            return if (index != NONE && series?.points?.getOrNull(index)?.value != null) index else INVALID_ID
        }

        override fun getVisibleVirtualViews(virtualViewIds: MutableList<Int>) {
            series?.points?.forEachIndexed { index, point -> if (point.value != null) virtualViewIds.add(index) }
        }

        override fun onPopulateNodeForVirtualView(virtualViewId: Int, node: AccessibilityNodeInfoCompat) {
            val point = series?.points?.getOrNull(virtualViewId)
            if (point?.value == null) {
                node.contentDescription = ""
                node.setBoundsInParent(Rect())
                return
            }
            node.contentDescription = point.bubbleText
            node.className = "android.widget.Button"
            node.isFocusable = true
            node.isClickable = true
            node.isSelected = virtualViewId == selectedIndex
            node.setBoundsInParent(slotBounds(virtualViewId))
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
        }

        override fun onPerformActionForVirtualView(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean =
            action == AccessibilityNodeInfoCompat.ACTION_CLICK && toggle(virtualViewId)

        override fun onVirtualViewKeyboardFocusChanged(virtualViewId: Int, hasFocus: Boolean) {
            invalidate()
        }
    }

    private companion object {
        const val NONE = -1
        const val ZERO = "0"
        const val BAR_FILL = 0.56f
        const val OPAQUE = 255
        const val DIMMED_ALPHA = 89
    }
}
