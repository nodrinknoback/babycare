package com.zero.components.widget

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import androidx.core.content.res.use
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.customview.widget.ExploreByTouchHelper
import androidx.dynamicanimation.animation.SpringAnimation
import com.zero.common.ext.getThemeColor
import com.zero.components.R
import com.zero.components.base.DrawsOwnFocusRing
import com.zero.components.motion.BabyCareHaptics
import com.zero.components.motion.BabyCareMotion
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 分段控件：灰色轨道 + 浅色滑块，点按切换，滑块用 snappy 弹簧移动并给分段切换触感。
 *
 * - 选中段文字加粗，不只靠滑块颜色表达选中。
 * - 200% 字号下放不下时每段最多两行，控件随之增高；仍放不下的末尾省略。
 * - 读屏按单选组朗读每一段；外接键盘可用方向键移动、回车选中，焦点段画 2dp 主题色焦点环。
 *
 * XML：`app:segments` 指向 string-array，`app:selectedIndex` 给初始选中。
 */
class SegmentedControlView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr), DrawsOwnFocusRing {

    /** 用户点按切换后回调；代码里 [setSelectedIndex] 默认不回调。 */
    var onSegmentSelected: ((Int) -> Unit)? = null

    private var labels: List<CharSequence> = emptyList()
    /** 每段两份排版：常规字重给未选中段，加粗给选中段；StaticLayout 持有各自的画笔。 */
    private var regularLayouts: List<StaticLayout> = emptyList()
    private var selectedLayouts: List<StaticLayout> = emptyList()

    var selectedIndex: Int = 0
        private set

    /** 滑块位置，单位是段序号；动画中是小数。 */
    private var thumbPosition = 0f
    private var thumbAnimation: SpringAnimation? = null
    private var pressedIndex = NO_SEGMENT

    private val trackRadius = resources.getDimension(com.zero.common.R.dimen.radius_input)
    private val thumbRadius = resources.getDimension(com.zero.common.R.dimen.radius_segment_thumb)
    private val thumbInset = 2f * resources.displayMetrics.density
    private val trackMinHeight = resources.getDimensionPixelSize(com.zero.common.R.dimen.segmented_height)
    private val minTouchHeight = resources.getDimensionPixelSize(com.zero.common.R.dimen.min_touch_target)
    private val textHorizontalPadding = resources.getDimensionPixelSize(com.zero.common.R.dimen.content_gap_medium)
    private val textVerticalPadding = resources.getDimensionPixelSize(com.zero.common.R.dimen.content_gap_medium)
    private val separatorWidth = max(1f, resources.getDimension(com.zero.common.R.dimen.separator_width))
    private val focusRingWidth = resources.getDimension(com.zero.common.R.dimen.focus_ring_width)

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getThemeColor(com.zero.common.R.attr.colorFill)
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(com.zero.common.R.color.segment_thumb)
        // API 28 起硬件加速支持图形阴影；更早的版本不画，滑块靠底色差和加粗文字区分。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val density = resources.displayMetrics.density
            setShadowLayer(3f * density, 0f, 1f * density, context.getColor(com.zero.common.R.color.floating_shadow))
        }
    }
    private val separatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getThemeColor(com.zero.common.R.attr.colorSeparator)
        strokeWidth = separatorWidth
    }
    private val focusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = focusRingWidth
        color = context.getThemeColor(com.zero.common.R.attr.colorBrand)
    }
    private val regularTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = readTextSize(context)
        color = context.getThemeColor(com.zero.common.R.attr.colorTextPrimary)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val selectedTextPaint = TextPaint(regularTextPaint).apply {
        typeface = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(Typeface.DEFAULT, SELECTED_WEIGHT, false)
        } else {
            Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
    }

    private val trackRect = RectF()
    private val segmentRect = RectF()
    private val accessibilityHelper = SegmentAccessibilityHelper()

    init {
        isFocusable = true
        isClickable = true
        ViewCompat.setAccessibilityDelegate(this, accessibilityHelper)
        context.obtainStyledAttributes(attrs, R.styleable.SegmentedControlView, defStyleAttr, 0).use { array ->
            array.getTextArray(R.styleable.SegmentedControlView_segments)?.let { setSegments(it.toList()) }
            val initial = array.getInt(R.styleable.SegmentedControlView_selectedIndex, 0)
            setSelectedIndex(initial, animate = false)
        }
    }

    /** 设置各段文案（已本地化）；选中项超出范围时回到第一段。 */
    fun setSegments(segments: List<CharSequence>) {
        labels = segments
        if (selectedIndex !in labels.indices) {
            selectedIndex = 0
            thumbPosition = 0f
        }
        regularLayouts = emptyList()
        selectedLayouts = emptyList()
        accessibilityHelper.invalidateRoot()
        requestLayout()
        invalidate()
    }

    /**
     * 选中某一段。
     *
     * @param animate 滑块是否用弹簧移过去
     * @param notify 是否回调 [onSegmentSelected]；恢复状态时一般不回调
     */
    fun setSelectedIndex(index: Int, animate: Boolean = true, notify: Boolean = false) {
        if (labels.isEmpty()) {
            selectedIndex = index.coerceAtLeast(0)
            return
        }
        val target = index.coerceIn(0, labels.lastIndex)
        val changed = target != selectedIndex
        selectedIndex = target
        thumbAnimation?.cancel()
        if (animate && isLaidOut) {
            thumbAnimation = BabyCareMotion.springValue(
                context,
                thumbPosition,
                target.toFloat(),
                BabyCareMotion.Spring.SNAPPY
            ) { value ->
                thumbPosition = value
                invalidate()
            }
        } else {
            thumbPosition = target.toFloat()
            invalidate()
        }
        if (changed) {
            accessibilityHelper.invalidateRoot()
            if (notify) onSegmentSelected?.invoke(target)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        rebuildLayouts(width - paddingLeft - paddingRight)
        val textHeight = textHeight()
        val trackHeight = max(trackMinHeight, textHeight + textVerticalPadding * 2)
        // 轨道外上下各留一点，让整个控件的触控高度不少于 48dp。
        val desired = max(minTouchHeight, trackHeight + textVerticalPadding) + paddingTop + paddingBottom
        setMeasuredDimension(width, resolveSize(desired, heightMeasureSpec))
    }

    private fun rebuildLayouts(contentWidth: Int) {
        if (labels.isEmpty() || contentWidth <= 0) {
            regularLayouts = emptyList()
            selectedLayouts = emptyList()
            return
        }
        val textWidth = max(1, contentWidth / labels.size - textHorizontalPadding * 2)
        regularLayouts = labels.map { buildLayout(it, regularTextPaint, textWidth) }
        selectedLayouts = labels.map { buildLayout(it, selectedTextPaint, textWidth) }
    }

    private fun buildLayout(label: CharSequence, paint: TextPaint, width: Int): StaticLayout =
        StaticLayout.Builder.obtain(label, 0, label.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(MAX_LINES)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setIncludePad(false)
            .build()

    /** 取加粗排版的高度，选中后字变宽换行也不会让控件跳高。 */
    private fun textHeight(): Int =
        max(selectedLayouts.maxOfOrNull { it.height } ?: 0, regularLayouts.maxOfOrNull { it.height } ?: 0)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildLayouts(w - paddingLeft - paddingRight)
        computeTrackRect()
        accessibilityHelper.invalidateRoot()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (labels.isEmpty()) return
        computeTrackRect()
        canvas.drawRoundRect(trackRect, trackRadius, trackRadius, trackPaint)

        drawSeparators(canvas)
        // 滑块
        segmentRectAt(thumbPosition, segmentRect)
        segmentRect.inset(thumbInset, thumbInset)
        canvas.drawRoundRect(segmentRect, thumbRadius, thumbRadius, thumbPaint)

        labels.indices.forEach { index -> drawLabel(canvas, index) }

        val focused = accessibilityHelper.keyboardFocusedVirtualViewId
        if (focused != ExploreByTouchHelper.INVALID_ID && hasFocus()) {
            segmentRectAt(focused.toFloat(), segmentRect)
            segmentRect.inset(focusRingWidth / 2, focusRingWidth / 2)
            canvas.drawRoundRect(segmentRect, trackRadius, trackRadius, focusPaint)
        }
    }

    /** 相邻两段都没被滑块盖住时才画竖分隔线，和 iOS 一样贴着滑块的分隔线隐藏。 */
    private fun drawSeparators(canvas: Canvas) {
        if (labels.size < 2) return
        val lineHeight = trackRect.height() * SEPARATOR_HEIGHT_RATIO
        val top = trackRect.centerY() - lineHeight / 2
        for (boundary in 1 until labels.size) {
            val distance = abs(boundary - 0.5f - thumbPosition)
            if (distance < 1f) continue
            val x = segmentBoundaryX(boundary)
            canvas.drawLine(x, top, x, top + lineHeight, separatorPaint)
        }
    }

    private fun drawLabel(canvas: Canvas, index: Int) {
        val selected = index == selectedIndex
        val layout = (if (selected) selectedLayouts else regularLayouts).getOrNull(index) ?: return
        regularTextPaint.alpha = if (index == pressedIndex && !selected) PRESSED_TEXT_ALPHA else 255
        segmentRectAt(index.toFloat(), segmentRect)
        val left = segmentRect.centerX() - layout.width / 2f
        val top = segmentRect.centerY() - layout.height / 2f
        canvas.save()
        canvas.translate(left, top)
        layout.draw(canvas)
        canvas.restore()
        regularTextPaint.alpha = 255
    }

    private fun computeTrackRect() {
        val available = height - paddingTop - paddingBottom
        val trackHeight = max(trackMinHeight, textHeight() + textVerticalPadding * 2).coerceAtMost(available)
        val top = paddingTop + (available - trackHeight) / 2f
        trackRect.set(
            paddingLeft.toFloat(),
            top,
            (width - paddingRight).toFloat(),
            top + trackHeight
        )
    }

    private fun segmentWidth(): Float = trackRect.width() / labels.size.coerceAtLeast(1)

    private fun isRtl(): Boolean = layoutDirection == LAYOUT_DIRECTION_RTL

    /** 按段序号（可为小数）算出这一段在视图里的矩形，RTL 时第 0 段在右侧。 */
    private fun segmentRectAt(position: Float, out: RectF) {
        if (trackRect.isEmpty) computeTrackRect()
        val segmentWidth = segmentWidth()
        val left = if (isRtl()) {
            trackRect.right - (position + 1) * segmentWidth
        } else {
            trackRect.left + position * segmentWidth
        }
        out.set(left, trackRect.top, left + segmentWidth, trackRect.bottom)
    }

    private fun segmentBoundaryX(boundary: Int): Float {
        val offset = boundary * segmentWidth()
        return if (isRtl()) trackRect.right - offset else trackRect.left + offset
    }

    private fun segmentAt(x: Float, y: Float): Int {
        if (labels.isEmpty() || y < 0 || y > height) return NO_SEGMENT
        if (trackRect.isEmpty) computeTrackRect()
        val raw = ((x - trackRect.left) / segmentWidth()).toInt().coerceIn(0, labels.lastIndex)
        return if (isRtl()) labels.lastIndex - raw else raw
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled || labels.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressedIndex = segmentAt(event.x, event.y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val index = segmentAt(event.x, event.y)
                if (index != pressedIndex) {
                    pressedIndex = index
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                val index = segmentAt(event.x, event.y)
                pressedIndex = NO_SEGMENT
                if (index != NO_SEGMENT) selectByUser(index) else invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                pressedIndex = NO_SEGMENT
                invalidate()
            }
        }
        return true
    }

    private fun selectByUser(index: Int) {
        if (index == selectedIndex) {
            invalidate()
            return
        }
        BabyCareHaptics.perform(this, BabyCareHaptics.Moment.SEGMENT_TICK)
        setSelectedIndex(index, animate = true, notify = true)
        accessibilityHelper.sendEventForVirtualView(index, android.view.accessibility.AccessibilityEvent.TYPE_VIEW_CLICKED)
    }

    override fun dispatchHoverEvent(event: MotionEvent): Boolean =
        accessibilityHelper.dispatchHoverEvent(event) || super.dispatchHoverEvent(event)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        accessibilityHelper.dispatchKeyEvent(event) || super.dispatchKeyEvent(event)

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        accessibilityHelper.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        invalidate()
    }

    override fun onDetachedFromWindow() {
        thumbAnimation?.cancel()
        thumbAnimation = null
        super.onDetachedFromWindow()
    }

    /** 读屏把每一段当成单选按钮；整个控件是单选组。 */
    private inner class SegmentAccessibilityHelper : ExploreByTouchHelper(this@SegmentedControlView) {

        override fun getVirtualViewAt(x: Float, y: Float): Int {
            val index = segmentAt(x, y)
            return if (index == NO_SEGMENT) INVALID_ID else index
        }

        override fun getVisibleVirtualViews(virtualViewIds: MutableList<Int>) {
            labels.indices.forEach { virtualViewIds += it }
        }

        override fun onPopulateNodeForHost(node: AccessibilityNodeInfoCompat) {
            super.onPopulateNodeForHost(node)
            node.className = RADIO_GROUP_CLASS
            node.setCollectionInfo(
                AccessibilityNodeInfoCompat.CollectionInfoCompat.obtain(1, labels.size, false)
            )
        }

        override fun onPopulateNodeForVirtualView(virtualViewId: Int, node: AccessibilityNodeInfoCompat) {
            val label = labels.getOrNull(virtualViewId) ?: ""
            node.text = label
            node.className = RADIO_BUTTON_CLASS
            node.isCheckable = true
            node.isChecked = virtualViewId == selectedIndex
            node.isClickable = true
            node.isFocusable = true
            node.setCollectionItemInfo(
                AccessibilityNodeInfoCompat.CollectionItemInfoCompat.obtain(0, 1, virtualViewId, 1, false)
            )
            node.addAction(AccessibilityNodeInfoCompat.ACTION_CLICK)
            segmentRectAt(virtualViewId.toFloat(), segmentRect)
            val bounds = Rect(
                segmentRect.left.roundToInt(),
                segmentRect.top.roundToInt(),
                ceil(segmentRect.right).toInt(),
                ceil(segmentRect.bottom).toInt()
            )
            node.setBoundsInParent(bounds)
        }

        override fun onPerformActionForVirtualView(virtualViewId: Int, action: Int, arguments: Bundle?): Boolean {
            if (action != AccessibilityNodeInfoCompat.ACTION_CLICK) return false
            selectByUser(virtualViewId)
            return true
        }

        override fun onVirtualViewKeyboardFocusChanged(virtualViewId: Int, hasFocus: Boolean) {
            invalidate()
        }
    }

    private companion object {
        const val NO_SEGMENT = -1
        const val MAX_LINES = 2
        const val SELECTED_WEIGHT = 600
        const val PRESSED_TEXT_ALPHA = 128
        const val SEPARATOR_HEIGHT_RATIO = 0.45f
        const val RADIO_GROUP_CLASS = "android.widget.RadioGroup"
        const val RADIO_BUTTON_CLASS = "android.widget.RadioButton"

        /** 字号取 TextAppearance.BabyCare.Body2，和其他控件的二级文字同一档。 */
        fun readTextSize(context: Context): Float =
            context.obtainStyledAttributes(
                com.zero.common.R.style.TextAppearance_BabyCare_Body2,
                intArrayOf(android.R.attr.textSize)
            ).use {
                it.getDimension(
                    0,
                    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 15f, context.resources.displayMetrics)
                )
            }
    }
}
