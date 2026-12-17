package com.zero.components.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.ViewOutlineProvider
import androidx.recyclerview.widget.RecyclerView
import com.zero.common.ext.getThemeColor
import com.zero.components.R
import kotlin.math.max

/**
 * 分组列表（iOS 的 inset grouped）：同组相邻的行画在同一张圆角卡片上，组内行之间画缩进的 0.5dp 分隔线。
 *
 * - [groupKeyOf] 返回行所属的组；返回 null 的行（组标题、说明文字）不画卡片，原样摆放。
 * - 所有行左右各缩进页面边距，组标题自带 16dp 内边距，正好和卡片里的行内容对齐。
 * - 两组之间、组标题之前留 24dp；组标题和它下面的组之间由标题自己的 6dp 底边距隔开。
 * - 首尾行按位置裁切圆角（Outline），行自己的按压水波纹不会画出卡片。
 *
 * 行的背景应当透明，按压反馈用 `?attr/selectableItemBackground`。数据变化后若首尾行变了，调用
 * RecyclerView.invalidateItemDecorations()。
 */
class GroupedInsetDecoration(
    context: Context,
    private val groupKeyOf: (position: Int) -> Any?,
    private val separatorInsetOf: (position: Int) -> Int = {
        context.resources.getDimensionPixelSize(com.zero.common.R.dimen.page_horizontal_padding)
    },
    /** 卡片离列表左右边的距离：列表铺满屏宽时是页面边距；放进已有页面边距的内容列（备份页）时传 0。 */
    private val horizontalInset: Int = context.resources.getDimensionPixelSize(com.zero.common.R.dimen.page_horizontal_padding)
) : RecyclerView.ItemDecoration() {

    /** 行在组里的位置，决定圆角和分隔线。 */
    enum class Position { SINGLE, FIRST, MIDDLE, LAST }

    private val groupSpacing = context.resources.getDimensionPixelSize(com.zero.common.R.dimen.group_spacing)
    private val radius = context.resources.getDimension(com.zero.common.R.dimen.radius_group)
    private val separatorHeight = max(1f, context.resources.getDimension(com.zero.common.R.dimen.separator_width))

    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getThemeColor(com.zero.common.R.attr.colorSurface)
    }
    private val separatorPaint = Paint().apply {
        color = context.getThemeColor(com.zero.common.R.attr.colorSeparator)
    }
    private val outlines = Position.entries.associateWith { GroupOutline(it, radius) }
    private val path = Path()
    private val rect = RectF()
    private val radii = FloatArray(8)

    override fun getItemOffsets(outRect: Rect, view: View, parent: RecyclerView, state: RecyclerView.State) {
        val position = parent.getChildAdapterPosition(view)
        if (position == RecyclerView.NO_POSITION) return
        outRect.left = horizontalInset
        outRect.right = horizontalInset
        if (position == 0) return
        val key = groupKeyOf(position)
        val previousKey = groupKeyOf(position - 1)
        outRect.top = when {
            // 组标题、说明文字前面留组间距
            key == null -> if (previousKey == null) 0 else groupSpacing
            // 同组内部紧挨着
            key == previousKey -> 0
            // 上一行是这组的标题：标题自带底边距
            previousKey == null -> 0
            // 两组直接相邻（没有标题）
            else -> groupSpacing
        }
    }

    override fun onDraw(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        val itemCount = state.itemCount
        for (index in 0 until parent.childCount) {
            val child = parent.getChildAt(index)
            val position = parent.getChildAdapterPosition(child)
            if (position == RecyclerView.NO_POSITION) continue
            val key = groupKeyOf(position) ?: continue
            val groupPosition = positionInGroup(position, key, itemCount)
            applyClip(child, groupPosition)
            drawCard(canvas, child, groupPosition)
            if (groupPosition == Position.FIRST || groupPosition == Position.MIDDLE) {
                drawSeparator(canvas, parent, child, position)
            }
        }
    }

    /** 根据前后行是否同组判断位置。 */
    fun positionInGroup(position: Int, key: Any, itemCount: Int): Position {
        val sameAsPrevious = position > 0 && groupKeyOf(position - 1) == key
        val sameAsNext = position < itemCount - 1 && groupKeyOf(position + 1) == key
        return when {
            sameAsPrevious && sameAsNext -> Position.MIDDLE
            sameAsPrevious -> Position.LAST
            sameAsNext -> Position.FIRST
            else -> Position.SINGLE
        }
    }

    private fun drawCard(canvas: Canvas, child: View, groupPosition: Position) {
        val top = child.top + child.translationY
        val bottom = child.bottom + child.translationY
        rect.set(child.left.toFloat(), top, child.right.toFloat(), bottom)
        val topRadius = if (groupPosition == Position.FIRST || groupPosition == Position.SINGLE) radius else 0f
        val bottomRadius = if (groupPosition == Position.LAST || groupPosition == Position.SINGLE) radius else 0f
        radii.fill(0f)
        radii[0] = topRadius; radii[1] = topRadius; radii[2] = topRadius; radii[3] = topRadius
        radii[4] = bottomRadius; radii[5] = bottomRadius; radii[6] = bottomRadius; radii[7] = bottomRadius
        path.reset()
        path.addRoundRect(rect, radii, Path.Direction.CW)
        cardPaint.alpha = (child.alpha * 255).toInt()
        canvas.drawPath(path, cardPaint)
    }

    private fun drawSeparator(canvas: Canvas, parent: RecyclerView, child: View, position: Int) {
        val inset = separatorInsetOf(position)
        val bottom = child.bottom + child.translationY
        val rtl = parent.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val left = if (rtl) child.left.toFloat() else child.left + inset.toFloat()
        val right = if (rtl) child.right - inset.toFloat() else child.right.toFloat()
        canvas.drawRect(left, bottom - separatorHeight, right, bottom, separatorPaint)
    }

    /** 只在位置变化时换 Outline，避免每帧触发重建。 */
    private fun applyClip(child: View, groupPosition: Position) {
        if (child.getTag(R.id.tag_grouped_inset_position) == groupPosition) return
        child.setTag(R.id.tag_grouped_inset_position, groupPosition)
        child.outlineProvider = outlines.getValue(groupPosition)
        child.clipToOutline = true
    }

    /**
     * 只圆上面或下面两个角：把圆角矩形向另一侧伸出一个半径，多出的两个圆角落在视图外。
     * Outline 的圆角矩形在所有版本都能裁切，任意 Path 要到 API 33。
     */
    private class GroupOutline(private val position: Position, private val radius: Float) : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            val extra = radius.toInt() + 1
            when (position) {
                Position.SINGLE -> outline.setRoundRect(0, 0, view.width, view.height, radius)
                Position.FIRST -> outline.setRoundRect(0, 0, view.width, view.height + extra, radius)
                Position.LAST -> outline.setRoundRect(0, -extra, view.width, view.height, radius)
                Position.MIDDLE -> outline.setRect(0, 0, view.width, view.height)
            }
        }
    }
}
