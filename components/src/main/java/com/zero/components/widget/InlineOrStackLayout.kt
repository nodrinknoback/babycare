package com.zero.components.widget

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import com.zero.components.R
import kotlin.math.max

/**
 * 一行放得下就并排、放不下就上下排的文字组：前面的子 View 依次靠起始边，最后一个靠结束边，按基线对齐；
 * 任何一个放不下完整文字时，全部改为从上到下、靠起始边排列。
 *
 * 用于大字号或窄屏时不能截断、不能拆字换行的信息行（首页状态卡顶行、单项预测带）。
 * 子 View 用 wrap_content；判断按每个子 View 不限宽时的完整宽度，所以不会出现省略号。
 */
class InlineOrStackLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ViewGroup(context, attrs) {

    private var inlineGap: Int
    private var stackGap: Int
    private var stacked = false

    init {
        val a = context.obtainStyledAttributes(attrs, R.styleable.InlineOrStackLayout)
        inlineGap = a.getDimensionPixelSize(R.styleable.InlineOrStackLayout_inlineGap, 0)
        stackGap = a.getDimensionPixelSize(R.styleable.InlineOrStackLayout_stackGap, 0)
        a.recycle()
    }

    /** 当前是否为上下排列，供读屏或测试判断 */
    val isStacked: Boolean get() = stacked

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val children = visibleChildren()
        val widthMode = MeasureSpec.getMode(widthMeasureSpec)
        val available = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val unbounded = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        children.forEach { measureChild(it, unbounded, unbounded) }
        val inlineWidth = children.sumOf { it.measuredWidth } + inlineGap * (children.size - 1).coerceAtLeast(0)
        stacked = widthMode != MeasureSpec.UNSPECIFIED && inlineWidth > available

        val height: Int
        val contentWidth: Int
        if (stacked) {
            // 上下排时每个子 View 限制在可用宽度内，文字自身可以换行。
            // measureChild 会再减去本布局的内边距，所以这里传整体宽度。
            val bounded = MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.AT_MOST)
            children.forEach { measureChild(it, bounded, unbounded) }
            height = children.sumOf { it.measuredHeight } + stackGap * (children.size - 1).coerceAtLeast(0)
            contentWidth = children.maxOfOrNull { it.measuredWidth } ?: 0
        } else {
            val (above, below) = baselineExtents(children)
            height = above + below
            contentWidth = inlineWidth
        }
        val measuredWidth = if (widthMode == MeasureSpec.EXACTLY) MeasureSpec.getSize(widthMeasureSpec)
            else resolveSize(contentWidth + paddingLeft + paddingRight, widthMeasureSpec)
        setMeasuredDimension(measuredWidth, resolveSize(height + paddingTop + paddingBottom, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val children = visibleChildren()
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        val innerStart = if (rtl) width - paddingRight else paddingLeft
        val innerEnd = if (rtl) paddingLeft else width - paddingRight
        fun place(child: View, startEdge: Int, top: Int) {
            val left = if (rtl) startEdge - child.measuredWidth else startEdge
            child.layout(left, top, left + child.measuredWidth, top + child.measuredHeight)
        }
        if (stacked) {
            var top = paddingTop
            children.forEach { child ->
                place(child, innerStart, top)
                top += child.measuredHeight + stackGap
            }
            return
        }
        val (above, _) = baselineExtents(children)
        fun topOf(child: View): Int = paddingTop + above - baselineOf(child)
        var cursor = innerStart
        children.forEachIndexed { index, child ->
            if (index == children.lastIndex && index > 0) {
                // 最后一个贴结束边。
                val startEdge = if (rtl) innerEnd + child.measuredWidth else innerEnd - child.measuredWidth
                place(child, startEdge, topOf(child))
            } else {
                place(child, cursor, topOf(child))
                cursor += if (rtl) -(child.measuredWidth + inlineGap) else child.measuredWidth + inlineGap
            }
        }
    }

    /** 并排时按基线对齐：返回基线以上和以下的最大高度 */
    private fun baselineExtents(children: List<View>): Pair<Int, Int> {
        var above = 0
        var below = 0
        children.forEach {
            val baseline = baselineOf(it)
            above = max(above, baseline)
            below = max(below, it.measuredHeight - baseline)
        }
        return above to below
    }

    /** 没有基线的子 View（如图标组）按垂直居中对齐到文字的中线附近 */
    private fun baselineOf(child: View): Int = child.baseline.takeIf { it >= 0 } ?: (child.measuredHeight / 2)

    override fun getBaseline(): Int {
        val first = visibleChildren().firstOrNull() ?: return -1
        val childBaseline = first.baseline
        return if (childBaseline < 0) -1 else first.top + childBaseline
    }

    private fun visibleChildren(): List<View> = (0 until childCount).map(::getChildAt).filter { it.visibility != GONE }

    override fun generateDefaultLayoutParams(): LayoutParams =
        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)

    override fun generateLayoutParams(attrs: AttributeSet?): LayoutParams = LayoutParams(context, attrs)

    override fun generateLayoutParams(p: LayoutParams?): LayoutParams = LayoutParams(p)

    override fun checkLayoutParams(p: LayoutParams?): Boolean = p != null
}
