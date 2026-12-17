package com.zero.babycare.home.record.formula

import android.content.Context
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import com.zero.babycare.databinding.ViewAmountStepperRowBinding
import com.zero.common.R as CommonR
import com.zero.common.util.UnitConfig

/**
 * 紧凑单行奶量步进（混合喂养，方案「配方奶与混合」）：默认 0，可随时加减；
 * 步长和上限与配方奶表单一致（[FormulaAmountPolicy]），只是能减到 0。放在分组卡片里当一行用。
 */
class AmountStepperRowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val binding = ViewAmountStepperRowBinding.inflate(LayoutInflater.from(context), this)
    private val unit: String = UnitConfig.getFeedingUnit()
    private val unitLabel = context.getString(UnitConfig.getFeedingUnitLabelResId())

    /** 显示单位下的奶量。 */
    var amount: Double = 0.0
        set(value) {
            field = value
            render()
        }

    var onChanged: (() -> Unit)? = null

    /** 编辑历史时的原奶量（ml）：没动过就原样保存，oz 换算的舍入不会改掉旧值。 */
    var originalMl: Int? = null
        private set

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = resources.getDimensionPixelSize(CommonR.dimen.list_row_min_height)
        val horizontal = resources.getDimensionPixelSize(CommonR.dimen.page_horizontal_padding)
        val vertical = resources.getDimensionPixelSize(CommonR.dimen.content_gap_small)
        // 步进按钮四周有 3dp 透明 inset：行尾留 12dp，圆的外沿离卡片边约 15dp，和行首文字的 16dp 对称。
        setPaddingRelative(horizontal, vertical, resources.getDimensionPixelSize(CommonR.dimen.content_gap_large), vertical)
        val stepText = context.getString(CommonR.string.value_with_unit_format,
            FormulaAmountPolicy.format(FormulaAmountPolicy.step(unit), unit), unitLabel)
        binding.btnStepperMinus.contentDescription = context.getString(CommonR.string.amount_decrease_format, stepText)
        binding.btnStepperPlus.contentDescription = context.getString(CommonR.string.amount_increase_format, stepText)
        binding.btnStepperMinus.setOnClickListener { step(FormulaAmountPolicy.decrease(amount, unit, floor = 0.0)) }
        binding.btnStepperPlus.setOnClickListener { step(FormulaAmountPolicy.increase(amount, unit, floor = 0.0)) }
        ViewCompat.setAccessibilityLiveRegion(binding.tvStepperValue, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
        render()
    }

    /** 保存用：换回 ml；0 表示没填。 */
    fun amountMl(): Int? = originalMl ?: amount.takeIf { it > 0.0 }?.let { FormulaAmountPolicy.toStorage(it, unit) }

    /** 编辑历史回填、重建恢复。 */
    fun setAmountMl(ml: Int?) {
        amount = ml?.takeIf { it > 0 }?.let { FormulaAmountPolicy.fromStorage(it, unit) } ?: 0.0
        originalMl = ml?.takeIf { it > 0 }
    }

    private fun step(value: Double) {
        originalMl = null
        amount = value
        onChanged?.invoke()
    }

    private fun render() {
        val text = context.getString(CommonR.string.value_with_unit_format, FormulaAmountPolicy.format(amount, unit), unitLabel)
        binding.tvStepperValue.text = text
        binding.tvStepperValue.contentDescription = context.getString(CommonR.string.accessibility_pair_format,
            context.getString(CommonR.string.milk_amount), text)
        binding.btnStepperMinus.isEnabled = FormulaAmountPolicy.canDecrease(amount, unit, floor = 0.0)
        binding.btnStepperPlus.isEnabled = FormulaAmountPolicy.canIncrease(amount, unit)
    }
}
