package com.zero.components.dialog

import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.TextViewCompat
import com.zero.common.ext.getThemeColor
import com.zero.common.ext.getThemeDrawable
import com.zero.components.base.KeyboardFocusRing
import com.zero.components.motion.BabyCareHaptics
import com.zero.common.R as CommonR

/**
 * 长按菜单：在触发它的条目旁弹出一列动作（「编辑 / 删除」），不弹整页对话框（方案「提示框与操作菜单」）。
 *
 * 卡片底、16dp 圆角、浮层阴影；破坏性动作用危险色。点外面或按返回键关闭。
 * 菜单是一次性的，旋转重建后不恢复；页面在 onDestroyView 里调用返回值的 dismiss()。
 */
object BabyCareActionMenu {

    data class Item(val label: String, val destructive: Boolean = false, val onClick: () -> Unit)

    fun show(anchor: View, items: List<Item>): PopupWindow {
        val context = anchor.context
        val popup = PopupWindow(context)
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            minimumWidth = resources.getDimensionPixelSize(CommonR.dimen.action_menu_min_width)
            background = ContextCompat.getDrawable(context, CommonR.drawable.bg_surface_group)
            clipToOutline = true
        }
        items.forEach { item -> content.addView(row(context, item) { popup.dismiss(); item.onClick() }) }
        popup.contentView = content
        // 先量出宽度：PopupWindow 按 Gravity.END 对齐行尾时要用实际宽度，WRAP_CONTENT 会被推到屏幕边缘
        val maxWidth = anchor.rootView.width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels
        content.measure(
            View.MeasureSpec.makeMeasureSpec(maxWidth, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        popup.width = content.measuredWidth
        popup.height = ViewGroup.LayoutParams.WRAP_CONTENT
        popup.isFocusable = true
        popup.isOutsideTouchable = true
        // 阴影跟着内容的圆角轮廓走；窗口本身透明
        popup.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        popup.elevation = context.resources.getDimension(CommonR.dimen.floating_elevation)
        content.elevation = popup.elevation
        BabyCareHaptics.perform(anchor, BabyCareHaptics.Moment.LONG_PRESS)
        // 贴着条目底部、靠行尾弹出，放不下时 PopupWindow 自动翻到条目上方
        val overlap = context.resources.getDimensionPixelSize(CommonR.dimen.content_gap_medium)
        popup.showAsDropDown(anchor, -context.resources.getDimensionPixelSize(CommonR.dimen.page_horizontal_padding),
            -overlap, Gravity.END)
        (content.rootView as? ViewGroup)?.let { KeyboardFocusRing.install(it, context) }
        return popup
    }

    private fun row(context: Context, item: Item, onClick: () -> Unit): TextView = TextView(context).apply {
        TextViewCompat.setTextAppearance(this, CommonR.style.TextAppearance_BabyCare_Body1)
        setTextColor(context.getThemeColor(if (item.destructive) CommonR.attr.colorDanger else CommonR.attr.colorTextPrimary))
        text = item.label
        gravity = Gravity.CENTER_VERTICAL
        minHeight = resources.getDimensionPixelSize(CommonR.dimen.list_row_min_height)
        val horizontal = resources.getDimensionPixelSize(CommonR.dimen.page_horizontal_padding)
        setPaddingRelative(horizontal, 0, horizontal, 0)
        foreground = context.getThemeDrawable(android.R.attr.selectableItemBackground)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setOnClickListener { onClick() }
    }
}
