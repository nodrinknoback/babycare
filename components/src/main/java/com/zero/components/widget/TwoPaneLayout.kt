package com.zero.components.widget

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import com.zero.components.R
import kotlin.math.max

/**
 * 宽窗口的两栏容器：自己的可用宽度够时左右排（起始栏占 [startPaneRatio]，默认 42%），不够时上下排。
 *
 * - 按自己的实际宽度判断，不看窗口宽度：抽屉常驻（≥840dp）时侧栏占掉 280dp，同样的窗口留给页面的宽度更窄，
 *   用窗口限定符会把两栏挤得太窄。
 * - 只放两个子 View（起始栏、结束栏），一般是纵向 LinearLayout。某一栏没有可见内容（自己 GONE，
 *   或里面的子 View 全是 GONE）时当作不存在，另一栏占满整行，不留一块空白栏。
 * - 读屏和焦点顺序始终是起始栏在前；RTL 下起始栏在右边。子 View 只有上下 margin 生效。
 */
class TwoPaneLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ViewGroup(context, attrs) {

    private val minTwoPaneWidth: Int
    private val paneGap: Int
    private val startPaneRatio: Float

    /** 上一次测量的结果是左右两栏 */
    var isTwoPane: Boolean = false
        private set

    init {
        val density = resources.displayMetrics.density
        val array = context.obtainStyledAttributes(attrs, R.styleable.TwoPaneLayout)
        try {
            minTwoPaneWidth = array.getDimensionPixelSize(
                R.styleable.TwoPaneLayout_minTwoPaneWidth, (DEFAULT_MIN_TWO_PANE_WIDTH_DP * density).toInt()
            )
            paneGap = array.getDimensionPixelSize(
                R.styleable.TwoPaneLayout_paneGap,
                resources.getDimensionPixelSize(com.zero.common.R.dimen.group_spacing)
            )
            startPaneRatio = array.getFloat(R.styleable.TwoPaneLayout_startPaneRatio, DEFAULT_START_RATIO)
                .coerceIn(0.1f, 0.9f)
        } finally {
            array.recycle()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val panes = visiblePanes()
        hideEmptyPanes(panes)
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val horizontalPadding = paddingLeft + paddingRight
        val verticalPadding = paddingTop + paddingBottom
        val inner = (MeasureSpec.getSize(widthMeasureSpec) - horizontalPadding).coerceAtLeast(0)
        isTwoPane = widthMode != MeasureSpec.UNSPECIFIED && panes.size == 2 && inner >= minTwoPaneWidth

        var contentWidth = 0
        var contentHeight = 0
        if (isTwoPane) {
            val startWidth = ((inner - paneGap) * startPaneRatio).toInt()
            val endWidth = inner - paneGap - startWidth
            measurePane(panes[0], startWidth, heightMeasureSpec, verticalPadding)
            measurePane(panes[1], endWidth, heightMeasureSpec, verticalPadding)
            contentWidth = inner
            contentHeight = max(outerHeight(panes[0]), outerHeight(panes[1]))
        } else {
            panes.forEach { pane ->
                if (widthMode == MeasureSpec.UNSPECIFIED) {
                    pane.measure(
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                        childHeightSpec(pane, heightMeasureSpec, verticalPadding)
                    )
                } else {
                    measurePane(pane, inner, heightMeasureSpec, verticalPadding)
                }
                contentWidth = max(contentWidth, pane.measuredWidth)
                contentHeight += outerHeight(pane)
            }
        }
        val measuredWidth = if (widthMode == MeasureSpec.UNSPECIFIED) contentWidth + horizontalPadding
            else MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(measuredWidth, resolveSize(contentHeight + verticalPadding, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val panes = visiblePanes()
        // 没有可见内容的栏在 onLayout 阶段归零，不在 onMeasure 中调用 layout。
        (0 until childCount).map(::getChildAt).filter { it.visibility != GONE && it !in panes }.forEach { empty ->
            empty.layout(0, 0, 0, 0)
        }
        if (isTwoPane && panes.size == 2) {
            val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
            val start = panes[0]
            val end = panes[1]
            layoutPane(start, if (rtl) width - paddingRight - start.measuredWidth else paddingLeft, paddingTop)
            layoutPane(end, if (rtl) paddingLeft else width - paddingRight - end.measuredWidth, paddingTop)
        } else {
            var y = paddingTop
            panes.forEach { pane ->
                layoutPane(pane, paddingLeft, y)
                y += outerHeight(pane)
            }
        }
    }

    /** 可见的栏：自己可见、并且（是容器时）里面至少有一个可见的子 View */
    private fun visiblePanes(): List<View> = (0 until childCount).map(::getChildAt).filter { pane ->
        pane.visibility != GONE && (pane !is ViewGroup || (0 until pane.childCount).any { pane.getChildAt(it).visibility != GONE })
    }

    /** 没有可见内容的栏不参与测量，测量为 0 大小，具体 layout 归零留在 onLayout 执行。 */
    private fun hideEmptyPanes(visible: List<View>) {
        (0 until childCount).map(::getChildAt).filter { it.visibility != GONE && it !in visible }.forEach { empty ->
            empty.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.EXACTLY))
        }
    }

    private fun measurePane(pane: View, width: Int, heightMeasureSpec: Int, verticalPadding: Int) {
        pane.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            childHeightSpec(pane, heightMeasureSpec, verticalPadding)
        )
    }

    private fun childHeightSpec(pane: View, heightMeasureSpec: Int, verticalPadding: Int): Int {
        val params = pane.layoutParams as MarginLayoutParams
        return getChildMeasureSpec(heightMeasureSpec, verticalPadding + params.topMargin + params.bottomMargin, params.height)
    }

    private fun layoutPane(pane: View, x: Int, y: Int) {
        val top = y + (pane.layoutParams as MarginLayoutParams).topMargin
        pane.layout(x, top, x + pane.measuredWidth, top + pane.measuredHeight)
    }

    private fun outerHeight(pane: View): Int {
        val params = pane.layoutParams as MarginLayoutParams
        return pane.measuredHeight + params.topMargin + params.bottomMargin
    }

    override fun generateDefaultLayoutParams(): LayoutParams =
        MarginLayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)

    override fun generateLayoutParams(attrs: AttributeSet?): LayoutParams = MarginLayoutParams(context, attrs)

    override fun generateLayoutParams(params: LayoutParams?): LayoutParams = when (params) {
        is MarginLayoutParams -> MarginLayoutParams(params)
        null -> generateDefaultLayoutParams()
        else -> MarginLayoutParams(params)
    }

    override fun checkLayoutParams(params: LayoutParams?): Boolean = params is MarginLayoutParams

    override fun shouldDelayChildPressedState(): Boolean = false

    private companion object {
        const val DEFAULT_MIN_TWO_PANE_WIDTH_DP = 600
        const val DEFAULT_START_RATIO = 0.42f
    }
}
