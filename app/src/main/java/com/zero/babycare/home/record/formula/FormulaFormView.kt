package com.zero.babycare.home.record.formula

import android.content.Context
import android.os.Bundle
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.view.updateLayoutParams
import com.google.android.material.chip.Chip
import com.zero.babycare.databinding.ViewFormulaFormBinding
import com.zero.babycare.home.record.RecordTimeText
import com.zero.babydata.domain.FormulaAmountHistory
import com.zero.common.R as CommonR
import com.zero.common.ext.setOnGuardedClickListener
import com.zero.common.util.UnitConfig
import java.util.concurrent.TimeUnit

/**
 * 配方奶表单：奶量步进（ml 每步 10、oz 每步 0.5，从上次奶量开始）+ 4 个常用量 + 快捷时间
 * 「现在 / 5 / 15 / 30分钟前」+「时间」「备注」两行 + 保存。
 *
 * 首页「+」的配方奶面板和喂奶页的配方奶态共用这一个组件（方案要求不做两套）。
 * 精确时间的滚轮由宿主弹出（宿主才有 DialogRestorer），选好后写回 [time]。
 * 状态用 [saveState] / [restoreState] 交给宿主随页面或面板重建保存。
 */
class FormulaFormView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    /** 所在表面：页面上用白卡片衬出各块；白色面板里奶量块不加底，时间和备注行用填充色分组。 */
    enum class Surface { PAGE, SHEET }

    /** 保存时交给宿主的内容；[amountMl] 已换回 ml，[time] 已把「现在」换成按下保存的时刻。 */
    data class Input(val amountMl: Int, val time: Long, val note: String)

    private val binding = ViewFormulaFormBinding.inflate(LayoutInflater.from(context), this)
    private val unit: String = UnitConfig.getFeedingUnit()
    private var amount: Double = FormulaAmountPolicy.initial(null, unit)
    private var presets: List<Double> = FormulaAmountPolicy.presets(null, unit)
    private var bound = false
    private var filling = false

    /** 编辑历史时的原奶量（ml）：没动过步进就原样保存，oz 换算的舍入不会悄悄改掉旧值。 */
    private var originalMl: Int? = null

    /** 快捷时间：0 为「现在」，5 / 15 / 30 为几分钟前；用滚轮选了精确时间时为 null。 */
    private var quickMinutes: Int? = 0

    /** 选定的时间；「现在」时为 null，保存那一刻才取当前时间。 */
    var time: Long? = null
        private set

    /** 点「时间」行：宿主弹出日期时间面板，选好后调用 [setExactTime]。 */
    var onTimeClick: (() -> Unit)? = null

    var onSave: ((Input) -> Unit)? = null

    /** 用户改了奶量、时间或备注（喂奶页据此判断返回时要不要提示放弃）。 */
    var onChanged: (() -> Unit)? = null

    init {
        orientation = VERTICAL
        setSurface(Surface.PAGE)
        binding.tvFormulaUnit.text = context.getString(UnitConfig.getFeedingUnitLabelResId())
        val stepText = context.getString(CommonR.string.value_with_unit_format,
            FormulaAmountPolicy.format(FormulaAmountPolicy.step(unit), unit), binding.tvFormulaUnit.text)
        binding.btnFormulaMinus.contentDescription = context.getString(CommonR.string.amount_decrease_format, stepText)
        binding.btnFormulaPlus.contentDescription = context.getString(CommonR.string.amount_increase_format, stepText)
        binding.btnFormulaMinus.setOnClickListener { setAmount(FormulaAmountPolicy.decrease(amount, unit)) }
        binding.btnFormulaPlus.setOnClickListener { setAmount(FormulaAmountPolicy.increase(amount, unit)) }
        // 步进后读屏念出新的奶量，不必再把焦点移回数字上。
        ViewCompat.setAccessibilityLiveRegion(binding.formulaAmountValue, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
        binding.rowFormulaTime.setOnClickListener { onTimeClick?.invoke() }
        binding.rowFormulaNote.editText.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) { if (!filling) onChanged?.invoke() }
        })
        binding.btnFormulaSave.setOnGuardedClickListener { submit() }
        buildTimeChips()
        renderPresets()
        renderAmount()
        renderTime()
    }

    fun setSurface(surface: Surface) {
        val block = binding.formulaAmountBlock
        if (surface == Surface.SHEET) {
            // 面板里奶量块不加底，也就不要卡片内边距，免得常用量下面空出一大块。
            block.background = null
            block.setPaddingRelative(0, resources.getDimensionPixelSize(CommonR.dimen.content_gap_large), 0, 0)
            binding.formulaRows.setBackgroundResource(CommonR.drawable.bg_fill_group)
        } else {
            val horizontal = resources.getDimensionPixelSize(CommonR.dimen.card_padding_compact)
            val vertical = resources.getDimensionPixelSize(CommonR.dimen.card_padding)
            block.setBackgroundResource(CommonR.drawable.bg_surface_card)
            block.setPaddingRelative(horizontal, vertical, horizontal, vertical)
            binding.formulaRows.setBackgroundResource(CommonR.drawable.bg_surface_group)
        }
    }

    /**
     * 填入历史奶量：常用量和步进起点。只在第一次（没有恢复过状态）时改步进的值，
     * 用户已经调过的奶量不会因为历史晚到而被覆盖。
     */
    fun bind(history: FormulaAmountHistory?) {
        presets = FormulaAmountPolicy.presets(history, unit)
        if (!bound) amount = FormulaAmountPolicy.initial(history, unit)
        bound = true
        renderPresets()
        renderAmount()
    }

    /** 滚轮选好的精确时间；快捷时间 chip 全部取消选中。 */
    fun setExactTime(time: Long) {
        this.time = time
        quickMinutes = null
        binding.formulaTimeChips.clearCheck()
        renderTime()
        onChanged?.invoke()
    }

    /** 喂奶页底部有统一的「保存」时隐藏表单自带的按钮，改用 [currentInput] 取值。 */
    fun setSaveButtonVisible(visible: Boolean) {
        binding.btnFormulaSave.visibility = if (visible) View.VISIBLE else View.GONE
    }

    /** 当前填写的内容；「现在」取调用这一刻的时间。 */
    fun currentInput(): Input = Input(originalMl ?: FormulaAmountPolicy.toStorage(amount, unit),
        time ?: System.currentTimeMillis(), binding.rowFormulaNote.value?.toString()?.trim().orEmpty())

    /** 编辑历史时按记录回填：奶量、精确时间（快捷 chip 不选）、备注。 */
    fun fill(amountMl: Int?, time: Long, note: String?) {
        filling = true
        amountMl?.takeIf { it > 0 }?.let { amount = FormulaAmountPolicy.fromStorage(it, unit) }
        originalMl = amountMl?.takeIf { it > 0 }
        bound = true
        this.time = time
        quickMinutes = null
        binding.formulaTimeChips.clearCheck()
        binding.rowFormulaNote.value = note.orEmpty()
        renderAmount()
        renderPresets()
        renderTime()
        filling = false
    }

    /** 当前要显示在滚轮上的时间：「现在」取当前时间。 */
    fun pickerInitialTime(): Long = time ?: System.currentTimeMillis()

    fun setSaving(saving: Boolean) {
        binding.btnFormulaSave.isEnabled = !saving
    }

    fun saveState(): Bundle = bundleOf(
        STATE_ORIGINAL_ML to (originalMl ?: 0),
        STATE_AMOUNT to amount,
        STATE_QUICK to (quickMinutes ?: -1),
        STATE_TIME to (time ?: 0L),
        STATE_NOTE to binding.rowFormulaNote.value?.toString().orEmpty(),
        STATE_BOUND to bound
    )

    fun restoreState(state: Bundle?) {
        state ?: return
        filling = true
        amount = state.getDouble(STATE_AMOUNT, amount)
        originalMl = state.getInt(STATE_ORIGINAL_ML).takeIf { it > 0 }
        bound = state.getBoolean(STATE_BOUND, bound)
        quickMinutes = state.getInt(STATE_QUICK, 0).takeIf { it >= 0 }
        time = state.getLong(STATE_TIME).takeIf { it > 0L }
        binding.rowFormulaNote.value = state.getString(STATE_NOTE)
        checkQuickChip()
        renderAmount()
        renderPresets()
        renderTime()
        filling = false
    }

    private fun submit() {
        onSave?.invoke(currentInput())
    }

    private fun setAmount(value: Double) {
        amount = value
        originalMl = null
        renderAmount()
        renderPresets()
        onChanged?.invoke()
    }

    private fun renderAmount() {
        val number = FormulaAmountPolicy.format(amount, unit)
        binding.tvFormulaAmount.text = number
        binding.formulaAmountValue.contentDescription = context.getString(CommonR.string.accessibility_pair_format,
            context.getString(CommonR.string.milk_amount),
            context.getString(CommonR.string.value_with_unit_format, number, binding.tvFormulaUnit.text))
        binding.btnFormulaMinus.isEnabled = FormulaAmountPolicy.canDecrease(amount, unit)
        binding.btnFormulaPlus.isEnabled = FormulaAmountPolicy.canIncrease(amount, unit)
    }

    /**
     * 常用量 chip：等宽一排，常用量变了才重建（重建会让读屏焦点丢失）；
     * 选中态随奶量变化单独刷新，当前奶量等于哪个就选中哪个。
     */
    private fun renderPresets() {
        val row = binding.formulaPresets
        if (row.tag != presets) {
            row.tag = presets
            row.removeAllViews()
            val gap = resources.getDimensionPixelSize(CommonR.dimen.content_gap_medium)
            presets.forEachIndexed { index, value ->
                val number = FormulaAmountPolicy.format(value, unit)
                val chip = Chip(context).apply {
                    text = number
                    tag = number
                    // Chip 固定文字靠起始边对齐，等宽时用 textAlignment 居中。
                    textAlignment = View.TEXT_ALIGNMENT_CENTER
                    isCheckable = true
                    contentDescription = context.getString(CommonR.string.value_with_unit_format, number, binding.tvFormulaUnit.text)
                    setOnClickListener { setAmount(value) }
                }
                row.addView(chip, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                if (index > 0) chip.updateLayoutParams<LayoutParams> { marginStart = gap }
            }
        }
        val current = FormulaAmountPolicy.format(amount, unit)
        for (index in 0 until row.childCount) {
            val chip = row.getChildAt(index) as Chip
            chip.isChecked = chip.tag == current
        }
    }

    private fun buildTimeChips() {
        val group = binding.formulaTimeChips
        QUICK_MINUTES.forEach { minutes ->
            group.addView(Chip(context).apply {
                id = View.generateViewId()
                tag = minutes
                text = if (minutes == 0) context.getString(CommonR.string.time_chip_now)
                    else context.getString(CommonR.string.relative_time_minutes_ago_format, minutes)
                isCheckable = true
                setOnClickListener { onQuickTime(minutes) }
            })
        }
        checkQuickChip()
    }

    private fun onQuickTime(minutes: Int) {
        quickMinutes = minutes
        time = if (minutes == 0) null else System.currentTimeMillis() - TimeUnit.MINUTES.toMillis(minutes.toLong())
        checkQuickChip()
        renderTime()
        onChanged?.invoke()
    }

    private fun checkQuickChip() {
        val group = binding.formulaTimeChips
        val selected = quickMinutes
        if (selected == null) {
            group.clearCheck()
            return
        }
        for (index in 0 until group.childCount) {
            val chip = group.getChildAt(index) as Chip
            if (chip.tag == selected) group.check(chip.id)
        }
    }

    private fun renderTime() {
        binding.rowFormulaTime.value = RecordTimeText.dayTime(context, time ?: System.currentTimeMillis())
    }

    private companion object {
        val QUICK_MINUTES = listOf(0, 5, 15, 30)
        const val STATE_AMOUNT = "formula_amount"
        const val STATE_ORIGINAL_ML = "formula_original_ml"
        const val STATE_QUICK = "formula_quick_minutes"
        const val STATE_TIME = "formula_time"
        const val STATE_NOTE = "formula_note"
        const val STATE_BOUND = "formula_bound"
    }
}
