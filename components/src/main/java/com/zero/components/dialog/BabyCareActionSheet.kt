package com.zero.components.dialog

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.updateLayoutParams
import com.zero.components.R
import com.zero.components.motion.BabyCareHaptics
import com.zero.components.motion.BabyCareMotion
import com.zero.components.widget.CategoryIconView

/** 动作面板的一个选项：[label] 已本地化；[hint] 是选项下的一行小字（如「上次」），读屏会连同选项名一起读。 */
data class SheetAction<T>(
    val value: T,
    val label: String,
    val hint: String? = null,
    @DrawableRes val iconRes: Int = 0,
    val tone: CategoryIconView.Tone? = null
)

/**
 * 动作面板：点一个选项立即执行并关闭，没有「确定」。
 *
 * 给两步完成的高频操作用（首页「+」选左右侧开始喂奶、一键记尿布）。需要先选再确认的单选用 [BabyCareChoiceSheet]。
 * 下拉、返回或点外部关闭时什么都不做。
 */
class BabyCareActionSheet<T> : BabyCareSheet() {

    private class Spec<T>(
        val title: String,
        val actions: List<SheetAction<T>>,
        val columns: Int,
        val onSelected: (T) -> Unit
    )

    private var spec: Spec<T>? = null

    override val groupedSurface: Boolean get() = true

    override fun hasContent(): Boolean = spec != null

    override fun onCreateSheetView(inflater: LayoutInflater, container: ViewGroup): View =
        inflater.inflate(R.layout.sheet_babycare_action, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val spec = spec ?: return
        view.findViewById<TextView>(R.id.tv_action_title).apply {
            text = spec.title
            ViewCompat.setAccessibilityHeading(this, true)
        }
        val container = view.findViewById<LinearLayout>(R.id.action_container)
        ViewCompat.setAccessibilityPaneTitle(container, spec.title)
        val gap = resources.getDimensionPixelSize(com.zero.common.R.dimen.content_gap_medium)
        // 按列数排成网格；最后一行不足时用占位补齐，选项块保持同宽且同行等高、标题基线对齐。
        spec.actions.chunked(spec.columns).forEachIndexed { rowIndex, rowActions ->
            val rowHasHint = rowActions.any { !it.hint.isNullOrEmpty() }
            val row = LinearLayout(container.context).apply { orientation = LinearLayout.HORIZONTAL }
            container.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { if (rowIndex > 0) topMargin = gap })
            for (column in 0 until spec.columns) {
                val action = rowActions.getOrNull(column)
                val tile = if (action != null) createTile(row, action, rowHasHint, spec.onSelected)
                    else View(row.context).apply { layoutParams = LinearLayout.LayoutParams(0, 0, 1f) }
                row.addView(tile)
                tile.updateLayoutParams<LinearLayout.LayoutParams> {
                    if (action != null) height = LinearLayout.LayoutParams.MATCH_PARENT
                    if (column > 0) marginStart = gap
                }
            }
        }
    }

    private fun createTile(
        parent: ViewGroup,
        action: SheetAction<T>,
        reserveHintLine: Boolean,
        onSelected: (T) -> Unit
    ): View {
        val tile = LayoutInflater.from(parent.context).inflate(R.layout.item_babycare_action_tile, parent, false)
        tile.findViewById<TextView>(R.id.action_label).text = action.label
        tile.findViewById<TextView>(R.id.action_hint).apply {
            if (!action.hint.isNullOrEmpty()) {
                text = action.hint
                visibility = View.VISIBLE
            } else if (reserveHintLine) {
                text = "\u00A0"
                visibility = View.INVISIBLE
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            } else {
                text = null
                visibility = View.GONE
            }
        }
        if (action.iconRes != 0) {
            tile.findViewById<CategoryIconView>(R.id.action_icon).apply {
                visibility = View.VISIBLE
                setImageResource(action.iconRes)
                action.tone?.let { tone = it }
            }
        }
        tile.contentDescription = action.hint?.takeIf { it.isNotEmpty() }
            ?.let { tile.context.getString(com.zero.common.R.string.accessibility_pair_format, action.label, it) }
            ?: action.label
        ViewCompat.setAccessibilityDelegate(tile, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        })
        BabyCareMotion.attachPressFeedback(tile)
        tile.setOnClickListener {
            BabyCareHaptics.perform(tile, BabyCareHaptics.Moment.CONFIRM)
            // 先关面板再执行，执行里如果再弹面板或跳页不会叠在这个面板上。
            dismiss()
            onSelected(action.value)
        }
        return tile
    }

    companion object {
        /**
         * 弹出动作面板。
         *
         * @param context 页面或 Activity 的 Context，面板挂在它所属 Activity 上
         * @param columns 每行几个选项块：左右侧 2 列，尿布 4 种 2 列
         */
        fun <T> show(
            context: Context,
            title: String,
            actions: List<SheetAction<T>>,
            columns: Int = 2,
            onSelected: (T) -> Unit
        ): BabyCareDialogHandle {
            val sheet = BabyCareActionSheet<T>()
            sheet.spec = Spec(title, actions, columns.coerceAtLeast(1), onSelected)
            sheet.showIn(context)
            return sheet
        }
    }
}
