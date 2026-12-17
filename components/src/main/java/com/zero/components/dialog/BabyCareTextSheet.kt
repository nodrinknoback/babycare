package com.zero.components.dialog

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.ViewCompat
import com.zero.components.R

/**
 * 长文本面板：隐私政策、开源许可这类整页阅读的说明。先停半屏，上拉到全高，正文在面板内滚动。
 *
 * 正文由调用方按当前语言准备好（许可原文保持英文）；面板只负责排版和滚动。
 */
class BabyCareTextSheet : BabyCareSheet() {

    private var title: CharSequence? = null
    private var body: CharSequence? = null

    override val detent: Detent get() = Detent.LARGE

    override fun hasContent(): Boolean = title != null && body != null

    override fun onCreateSheetView(inflater: LayoutInflater, container: ViewGroup): View {
        val root = inflater.inflate(R.layout.sheet_babycare_text, container, false)
        root.findViewById<TextView>(R.id.tv_text_sheet_title).apply {
            text = title
            ViewCompat.setAccessibilityHeading(this, true)
        }
        // 正文是 NestedScrollView：上推先把面板拉到全高再滚动正文，滚回顶部后下拉才收起面板（BottomSheetBehavior 的嵌套滚动）。
        root.findViewById<TextView>(R.id.tv_text_sheet_body).text = body
        return root
    }

    companion object {
        fun show(context: Context, title: CharSequence, body: CharSequence): BabyCareDialogHandle {
            val sheet = BabyCareTextSheet()
            sheet.title = title
            sheet.body = body
            sheet.showIn(context)
            return sheet
        }
    }
}
