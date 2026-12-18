package com.zero.babycare.statistics.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.customview.widget.ExploreByTouchHelper
import com.zero.babycare.R
import com.zero.babycare.statistics.model.ScheduleRowUiModel
import com.zero.common.ext.getThemeColor
import com.zero.components.base.DrawsOwnFocusRing
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import com.zero.common.R as CommonR

/**
 * 24 小时作息图：每行一个 24 小时窗口（日视图 1 行，周视图 7 行）。
 *
 * - 睡眠画实心圆角横条（夜醒的空档留白），喂奶画竖刻度，当前时刻画一条竖线；
 *   睡眠和喂奶靠形状区分，不只靠颜色，色觉障碍也分得清。
 * - 横轴起点（0 / 6 / 20 点）只改显示，窗口由 ViewModel 算好，这里按比例画。
 * - 每行是一个读屏虚拟节点（「周三，睡眠 13小时，喂奶 7次」），也能用键盘方向键移动；
 *   设置了 [onRowClick] 时，可点的行点按进入那一天。
 */
class ScheduleChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs), DrawsOwnFocusRing {

    /** 点某一行（只回调 openable 的行）；为空时整张图不可点。 */
    var onRowClick: ((LocalDate) -> Unit)? = null
        set(value) {
            field = value
            accessibilityHelper.invalidateRoot()
        }

    private var rows: List<ScheduleRowUiModel> = emptyList()
    private var startHour = 0
    private var showLabels = true

    private val labelPaint = context.chartTextPaint(
        CommonR.style.TextAppearance_BabyCare_Label, getThemeColor(CommonR.attr.colorTextSecondary)
    )
    private val axisPaint = context.chartTextPaint(
        CommonR.style.TextAppearance_BabyCare_Caption, getThemeColor(CommonR.attr.colorTextHint)
    )
    private val trackPaint = fillPaint(getThemeColor(CommonR.attr.colorFill))
    private val sleepPaint = fillPaint(ContextCompat.getColor(context, CommonR.color.category_sleep))
    private val feedingPaint = fillPaint(ContextCompat.getColor(context, CommonR.color.category_feeding))
    private val tickOutlinePaint = fillPaint(getThemeColor(CommonR.attr.colorSurface))
    private val nowPaint = fillPaint(getThemeColor(CommonR.attr.colorTextPrimary))
    private val pressedPaint = fillPaint(
        ColorUtils.setAlphaComponent(getThemeColor(CommonR.attr.colorTextPrimary), PRESSED_ALPHA)
    )
    private val focusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = resources.getDimension(CommonR.dimen.focus_ring_width)
        color = getThemeColor(CommonR.attr.colorBrand)
    }

    // 200% 大字号下按行标签行高自适应放大行轨高度，防止相邻两行文字撞在一起。
    private val weekTrackHeight = max(
        resources.getDimension(R.dimen.statistics_schedule_track_height),
        labelPaint.lineHeight()
    )
    private val dayTrackHeight = resources.getDimension(R.dimen.statistics_schedule_day_track_height)
    private val rowGap = resources.getDimension(R.dimen.statistics_schedule_row_gap)
    private val trackRadius = resources.getDimension(R.dimen.statistics_schedule_track_radius)
    private val tickWidth = resources.getDimension(R.dimen.statistics_schedule_tick_width)
    private val tickOverhang = resources.getDimension(R.dimen.statistics_schedule_tick_overhang)
    private val nowOverhang = resources.getDimension(R.dimen.statistics_schedule_now_overhang)
    private val nowWidth = resources.getDimension(CommonR.dimen.dp_2)
    private val outlineWidth = resources.getDimension(CommonR.dimen.dp_1)
    private val minSpanWidth = resources.getDimension(CommonR.dimen.dp_2)
    private val labelGap = resources.getDimension(CommonR.dimen.content_gap_medium)
    private val axisGap = resources.getDimension(CommonR.dimen.content_gap_small)

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var pressedRow = NO_ROW
    private var downX = 0f
    private var downY = 0f
    private val rect = RectF()

    private val accessibilityHelper = RowAccessibilityHelper()

    init {
        isFocusable = false
        ViewCompat.setAccessibilityDelegate(this, accessibilityHelper)
    }

    /**
     * @param dayMode 日视图：只有一行、不写行标签，横条更高。
     */
    fun setRows(rows: List<ScheduleRowUiModel>, startHour: Int, dayMode: Boolean) {
        val sizeChanged = rows.size != this.rows.size || dayMode == showLabels
        this.rows = rows
        this.startHour = startHour
        this.showLabels = !dayMode
        isFocusable = rows.isNotEmpty()
        pressedRow = NO_ROW
        accessibilityHelper.invalidateRoot()
        if (sizeChanged) requestLayout()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        accessibilityHelper.invalidateRoot()
    }

    private val trackHeight: Float get() = if (showLabels) weekTrackHeight else dayTrackHeight

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val count = rows.size.coerceAtLeast(1)
        val content = nowOverhang * 2 + count * trackHeight + (count - 1) * rowGap + axisGap + axisPaint.lineHeight()
        val height = paddingTop + paddingBottom + content.toInt() + 1
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(height, heightMeasureSpec)
        )
    }

    // ==================== 几何 ====================

    private fun labelColumnWidth(): Float {
        if (!showLabels) return 0f
        return (rows.maxOfOrNull { labelPaint.measureText(it.label) } ?: 0f) + labelGap
    }

    private fun trackLeft(): Float = paddingLeft + labelColumnWidth()

    private fun trackRight(): Float = (width - paddingRight).toFloat()

    private fun rowTop(index: Int): Float = paddingTop + nowOverhang + index * (trackHeight + rowGap)

    /** 一行的命中区：整行宽度，上下各占一半行距，行与行之间没有空隙。 */
    private fun rowBounds(index: Int): Rect {
        val top = rowTop(index) - rowGap / 2
        return Rect(paddingLeft, top.toInt(), width - paddingRight, (top + trackHeight + rowGap).toInt())
    }

    private fun rowAt(y: Float): Int {
        if (rows.isEmpty()) return NO_ROW
        val index = ((y - paddingTop - nowOverhang + rowGap / 2) / (trackHeight + rowGap)).toInt()
        return if (index in rows.indices && y >= rowTop(0) - rowGap / 2) index else NO_ROW
    }

    private fun xOf(row: ScheduleRowUiModel, time: Long): Float {
        val left = trackLeft()
        val span = (row.window.end - row.window.start).coerceAtLeast(1L)
        val fraction = ((time - row.window.start).toFloat() / span).coerceIn(0f, 1f)
        return left + (trackRight() - left) * fraction
    }

    // ==================== 绘制 ====================

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val left = trackLeft()
        val right = trackRight()
        if (right <= left) return
        rows.forEachIndexed { index, row ->
            val top = rowTop(index)
            val bottom = top + trackHeight
            if (index == pressedRow) {
                val bounds = rowBounds(index)
                rect.set(bounds)
                canvas.drawRoundRect(rect, trackRadius, trackRadius, pressedPaint)
            }
            if (showLabels) {
                val baseline = top + trackHeight / 2 - (labelPaint.fontMetrics.ascent + labelPaint.fontMetrics.descent) / 2
                canvas.drawText(row.label, paddingLeft.toFloat(), baseline, labelPaint)
            }
            rect.set(left, top, right, bottom)
            canvas.drawRoundRect(rect, trackRadius, trackRadius, trackPaint)
            row.sleeps.forEach { span ->
                val start = xOf(row, span.start)
                val end = max(xOf(row, span.end), start + minSpanWidth)
                rect.set(start, top, min(end, right), bottom)
                val radius = min(trackRadius, rect.width() / 2)
                canvas.drawRoundRect(rect, radius, radius, sleepPaint)
            }
            row.feedings.forEach { time ->
                val center = xOf(row, time)
                // 刻度外圈描一圈卡片色，压在睡眠横条上也能看清
                rect.set(center - tickWidth / 2 - outlineWidth, top - tickOverhang - outlineWidth,
                    center + tickWidth / 2 + outlineWidth, bottom + tickOverhang + outlineWidth)
                canvas.drawRoundRect(rect, rect.width() / 2, rect.width() / 2, tickOutlinePaint)
                rect.set(center - tickWidth / 2, top - tickOverhang, center + tickWidth / 2, bottom + tickOverhang)
                canvas.drawRoundRect(rect, tickWidth / 2, tickWidth / 2, feedingPaint)
            }
            row.now?.let { now ->
                val x = xOf(row, now)
                rect.set(x - nowWidth / 2, top - nowOverhang, x + nowWidth / 2, bottom + nowOverhang)
                canvas.drawRoundRect(rect, nowWidth / 2, nowWidth / 2, nowPaint)
            }
            if (index == accessibilityHelper.keyboardFocusedVirtualViewId) {
                val bounds = rowBounds(index)
                val inset = focusPaint.strokeWidth / 2
                rect.set(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset)
                canvas.drawRoundRect(rect, trackRadius, trackRadius, focusPaint)
            }
        }
        drawAxis(canvas, left, right)
    }

    /** 横轴 5 个刻度：起点、+6、+12、+18 小时和终点；0 点起时终点写「24」。 */
    private fun drawAxis(canvas: Canvas, left: Float, right: Float) {
        if (rows.isEmpty()) return
        val top = rowTop(rows.lastIndex) + trackHeight + nowOverhang + axisGap
        val baseline = axisPaint.baselineBelow(top)
        for (step in 0..AXIS_STEPS) {
            val hour = (startHour + step * HOURS_PER_STEP) % HOURS_PER_DAY
            val text = if (step == AXIS_STEPS && hour == 0) HOURS_PER_DAY.toString() else hour.toString()
            val textWidth = axisPaint.measureText(text)
            val x = left + (right - left) * step / AXIS_STEPS
            val drawX = when (step) {
                0 -> x
                AXIS_STEPS -> x - textWidth
                else -> x - textWidth / 2
            }
            canvas.drawText(text, drawX, baseline, axisPaint)
        }
    }

    // ==================== 触摸 ====================

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (onRowClick == null || !isEnabled) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                pressedRow = rowAt(event.y).takeIf { it != NO_ROW && rows[it].openable } ?: NO_ROW
                invalidate()
                return pressedRow != NO_ROW
            }
            MotionEvent.ACTION_MOVE -> if (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop) {
                clearPressed()
            }
            MotionEvent.ACTION_UP -> {
                val row = pressedRow
                clearPressed()
                if (row != NO_ROW) {
                    performClick()
                    openRow(row)
                }
            }
            MotionEvent.ACTION_CANCEL -> clearPressed()
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()

    private fun clearPressed() {
        if (pressedRow == NO_ROW) return
        pressedRow = NO_ROW
        invalidate()
    }

    private fun openRow(index: Int): Boolean {
        val row = rows.getOrNull(index)?.takeIf { it.openable } ?: return false
        val listener = onRowClick ?: return false
        listener(row.date)
        return true
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        accessibilityHelper.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        accessibilityHelper.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        accessibilityHelper.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
    }

    /** 每一行一个节点：读出这一天的睡眠总时长和喂奶次数；能进入那一天时带「查看这一天」动作。 */
    private inner class RowAccessibilityHelper : ExploreByTouchHelper(this@ScheduleChartView) {

        override fun getVirtualViewAt(x: Float, y: Float): Int = rowAt(y).takeIf { it != NO_ROW } ?: INVALID_ID

        override fun getVisibleVirtualViews(virtualViewIds: MutableList<Int>) {
            virtualViewIds.addAll(rows.indices)
        }

        override fun onPopulateNodeForHost(node: AccessibilityNodeInfoCompat) {
            node.setCollectionInfo(AccessibilityNodeInfoCompat.CollectionInfoCompat.obtain(rows.size, 1, false))
        }

        override fun onPopulateNodeForVirtualView(virtualViewId: Int, node: AccessibilityNodeInfoCompat) {
            val row = rows.getOrNull(virtualViewId)
            if (row == null) {
                node.contentDescription = ""
                node.setBoundsInParent(Rect())
                return
            }
            val clickable = onRowClick != null && row.openable
            node.contentDescription = row.accessibilityText
            node.className = if (clickable) "android.widget.Button" else View::class.java.name
            node.setBoundsInParent(rowBounds(virtualViewId))
            node.isFocusable = true
            node.setCollectionItemInfo(
                AccessibilityNodeInfoCompat.CollectionItemInfoCompat.obtain(virtualViewId, 1, 0, 1, false)
            )
            if (clickable) {
                node.isClickable = true
                node.addAction(AccessibilityActionCompat(
                    AccessibilityNodeInfoCompat.ACTION_CLICK, context.getString(CommonR.string.statistics_open_day)
                ))
            }
        }

        override fun onPerformActionForVirtualView(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean =
            action == AccessibilityNodeInfoCompat.ACTION_CLICK && openRow(virtualViewId)

        override fun onVirtualViewKeyboardFocusChanged(virtualViewId: Int, hasFocus: Boolean) {
            invalidate()
        }
    }

    private companion object {
        const val NO_ROW = -1
        const val AXIS_STEPS = 4
        const val HOURS_PER_STEP = 6
        const val HOURS_PER_DAY = 24
        const val PRESSED_ALPHA = 0x14
    }
}
