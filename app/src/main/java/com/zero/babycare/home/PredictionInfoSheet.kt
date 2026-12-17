package com.zero.babycare.home

import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.zero.babycare.databinding.ItemPredictionInfoBinding
import com.zero.babycare.databinding.SheetPredictionInfoBinding
import com.zero.components.dialog.BabyCareDialogHandle
import com.zero.components.dialog.BabyCareSheet

/**
 * 点首页预测带弹出的说明面板：逐项写依据（「基于最近 10次记录」或按月龄）、规律稳定程度，
 * 底部说明预测只按记录推算、不是医疗建议。文案由首页按当前语言拼好传进来。
 */
class PredictionInfoSheet : BabyCareSheet() {

    data class Row(val label: String, @ColorInt val color: Int, val range: String, val basis: String)

    private var rows: List<Row>? = null

    override fun hasContent(): Boolean = rows != null

    override fun onCreateSheetView(inflater: LayoutInflater, container: ViewGroup): View {
        // 基类会把返回的视图包进拖动保护布局，内容只能在这里绑定，不能在 onViewCreated 里按根视图 bind。
        val binding = SheetPredictionInfoBinding.inflate(inflater, container, false)
        ViewCompat.setAccessibilityHeading(binding.tvPredictionSheetTitle, true)
        val context = binding.root.context
        rows.orEmpty().forEachIndexed { index, row ->
            if (index > 0) {
                // 两项之间 0.5dp 分隔线；面板本身是卡片底色，不再套分组底。
                binding.predictionInfoRows.addView(View(context).apply {
                    background = ContextCompat.getDrawable(context, com.zero.common.R.drawable.divider_separator)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    context.resources.getDimensionPixelSize(com.zero.common.R.dimen.separator_width)))
            }
            val item = ItemPredictionInfoBinding.inflate(inflater, binding.predictionInfoRows, true)
            item.vInfoDot.backgroundTintList = ColorStateList.valueOf(row.color)
            item.tvInfoLabel.text = row.label
            item.tvInfoRange.text = row.range
            item.tvInfoBasis.text = row.basis
        }
        return binding.root
    }

    companion object {
        fun show(context: Context, rows: List<Row>): BabyCareDialogHandle {
            val sheet = PredictionInfoSheet()
            sheet.rows = rows
            sheet.showIn(context)
            return sheet
        }
    }
}
