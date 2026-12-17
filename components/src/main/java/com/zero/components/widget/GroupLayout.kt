package com.zero.components.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout
import androidx.core.content.res.use
import com.zero.common.ext.getThemeColor
import com.zero.components.R
import kotlin.math.max

/**
 * 静态分组卡片：设置、宝宝资料、备份这类不用 RecyclerView 的分组列表。
 *
 * - 卡片底色 + 分组圆角，行的前景水波纹按圆角裁剪；卡片不加描边。
 * - 只在相邻的可见行之间画 0.5dp 分隔线，从文字处开始（[separatorInset]，RTL 时从右侧缩进）；
 *   某一行隐藏时不会留下多余的线，页面不用手动维护分隔线 View。
 */
class GroupLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val separatorPaint = Paint().apply {
        color = context.getThemeColor(com.zero.common.R.attr.colorSeparator)
    }
    private val separatorHeight = max(1f, resources.getDimension(com.zero.common.R.dimen.separator_width))

    /** 分隔线起点到卡片起始边的距离，默认与行内文字对齐（行的水平内边距）。 */
    var separatorInset: Int = resources.getDimensionPixelSize(com.zero.common.R.dimen.page_horizontal_padding)
        set(value) {
            field = value
            invalidate()
        }

    init {
        orientation = VERTICAL
        setBackgroundResource(com.zero.common.R.drawable.bg_surface_group)
        clipToOutline = true
        context.obtainStyledAttributes(attrs, R.styleable.GroupLayout, defStyleAttr, 0).use { array ->
            separatorInset = array.getDimensionPixelSize(R.styleable.GroupLayout_separatorInset, separatorInset)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        val left = if (rtl) 0f else separatorInset.toFloat()
        val right = if (rtl) (width - separatorInset).toFloat() else width.toFloat()
        var hasVisibleAbove = false
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            if (child.visibility == View.GONE) continue
            if (hasVisibleAbove) {
                val top = child.top.toFloat()
                canvas.drawRect(left, top, right, top + separatorHeight, separatorPaint)
            }
            hasVisibleAbove = true
        }
    }
}
