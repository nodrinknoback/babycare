package com.zero.babycare.debug

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetDragHandleView
import com.zero.components.dialog.BabyCareSheet

/**
 * 展示页专用：[BabyCareSheet.Detent.LARGE] 的长内容面板，先停半屏、上拉到全高，
 * 内容滚到顶后继续下拉会带动面板（不登记拖动保护）。
 */
class ShowcaseLongSheet : BabyCareSheet() {

    private var ready = false

    override val detent: Detent get() = Detent.LARGE

    override fun hasContent(): Boolean = ready

    override fun onCreateSheetView(inflater: LayoutInflater, container: ViewGroup): View {
        val context = inflater.context
        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        root.addView(BottomSheetDragHandleView(context))
        val header = inflater.inflate(com.zero.components.R.layout.view_sheet_header, root, false)
        root.addView(header)
        bindHeader(root, "半屏面板（LARGE）", onCancel = null, onConfirm = {})
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val padding = resources.getDimensionPixelSize(com.zero.common.R.dimen.page_horizontal_padding)
        repeat(ROW_COUNT) { index ->
            list.addView(TextView(context).apply {
                setTextAppearance(com.zero.common.R.style.TextAppearance_BabyCare_Body1)
                text = "第 ${index + 1} 行：上拉到全高，滚到顶后下拉回半屏"
                minHeight = resources.getDimensionPixelSize(com.zero.common.R.dimen.list_row_min_height)
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(padding, 0, padding, 0)
            })
        }
        root.addView(
            NestedScrollView(context).apply {
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(list)
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        return root
    }

    private fun present(context: Context) {
        ready = true
        showIn(context)
    }

    companion object {
        private const val ROW_COUNT = 30

        fun show(context: Context) = ShowcaseLongSheet().present(context)
    }
}
