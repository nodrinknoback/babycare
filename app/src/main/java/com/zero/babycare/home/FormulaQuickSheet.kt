package com.zero.babycare.home

import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import com.zero.babycare.databinding.SheetFormulaQuickBinding
import com.zero.babycare.home.record.formula.FormulaFormView
import com.zero.babydata.domain.FormulaAmountHistory
import com.zero.common.R as CommonR
import com.zero.components.dialog.BabyCareDateTimeSheet
import com.zero.components.dialog.BabyCareDialogHandle
import com.zero.components.dialog.BabyCareSheet
import com.zero.components.dialog.DateTimeMode

/**
 * 首页「+」的配方奶面板：上次喂的是配方奶时，「+」打开它补记一瓶（预填上次奶量，点「保存」即记下）。
 * 表单是和喂奶页共用的 [FormulaFormView]；保存后面板收起，首页出现「已记录 配方奶 120 ml · 撤销」。
 * 表单内容和时间滚轮是否开着由 [state] 交给页面的 DialogRestorer，旋转后原样回来。
 */
class FormulaQuickSheet : BabyCareSheet() {

    private class Spec(
        val history: FormulaAmountHistory?,
        val restored: Bundle?,
        val onSave: (FormulaFormView.Input) -> Unit
    )

    private var spec: Spec? = null
    private var binding: SheetFormulaQuickBinding? = null
    private var timePicker: BabyCareDialogHandle? = null

    override fun hasContent(): Boolean = spec != null

    override fun onCreateSheetView(inflater: LayoutInflater, container: ViewGroup): View {
        val spec = requireNotNull(spec)
        val binding = SheetFormulaQuickBinding.inflate(inflater, container, false)
        this.binding = binding
        ViewCompat.setAccessibilityHeading(binding.tvFormulaTitle, true)
        ViewCompat.setAccessibilityPaneTitle(binding.root, getString(CommonR.string.feeding_type_formula))
        with(binding.formulaForm) {
            setSurface(FormulaFormView.Surface.SHEET)
            bind(spec.history)
            spec.restored?.getBundle(ARG_FORM)?.let(::restoreState)
            onTimeClick = { openTimePicker() }
            onSave = { input ->
                // 先关面板再保存：胶囊提示出现在首页上，不被面板挡住。
                dismiss()
                spec.onSave(input)
            }
        }
        if (spec.restored?.getBoolean(ARG_PICKING) == true) {
            binding.root.post { if (isOpen) openTimePicker() }
        }
        return binding.root
    }

    private fun openTimePicker() {
        val form = binding?.formulaForm ?: return
        val now = System.currentTimeMillis()
        timePicker?.dismiss()
        timePicker = BabyCareDateTimeSheet.show(
            context = requireContext(),
            title = getString(CommonR.string.select_time),
            initialTime = form.pickerInitialTime(),
            mode = DateTimeMode.DAY_CHIP_TIME,
            maxTime = now,
            onConfirm = { picked -> binding?.formulaForm?.setExactTime(picked) }
        )
    }

    /** 交给 DialogRestorer：表单内容、时间滚轮是否开着。 */
    fun state(): Bundle = bundleOf(
        ARG_FORM to binding?.formulaForm?.saveState(),
        ARG_PICKING to (timePicker?.isOpen == true)
    )

    override fun onDestroyView() {
        binding = null
        super.onDestroyView()
    }

    override fun onDismiss(dialog: DialogInterface) {
        timePicker?.dismiss()
        timePicker = null
        super.onDismiss(dialog)
    }

    companion object {
        private const val ARG_FORM = "formula_form"
        private const val ARG_PICKING = "formula_picking"

        /**
         * @param state 上次 [state] 保存的内容；首次打开传 null
         * @param history 近 30 天的奶量与上次奶量，决定常用量和步进起点
         */
        fun show(
            context: Context,
            state: Bundle?,
            history: FormulaAmountHistory?,
            onSave: (FormulaFormView.Input) -> Unit
        ): FormulaQuickSheet {
            val sheet = FormulaQuickSheet()
            sheet.spec = Spec(history, state, onSave)
            sheet.showIn(context)
            return sheet
        }
    }
}
