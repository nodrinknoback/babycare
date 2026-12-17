package com.zero.babycare.home.record.formula

import com.zero.babydata.domain.FormulaAmountHistory
import com.zero.common.util.UnitConfig
import com.zero.common.util.UnitConverter
import kotlin.math.roundToInt

/**
 * 配方奶奶量步进的规则（方案「喂奶与睡眠 · 配方奶与混合」）：
 * - ml 每步 10 ml，oz 每步 0.5 oz；数值都按「显示单位」计算，保存时再换回 ml。
 * - 起点是上次的奶量；oz 下换算后对齐到 0.5，免得出现 4.06 这种步进不齐的数。
 * - 常用量取近 30 天出现最多的 4 个（次数相同取最近用过的），不足 4 个用默认量补齐，从小到大排。
 */
object FormulaAmountPolicy {

    private const val ML_STEP = 10.0
    private const val OZ_STEP = 0.5
    private const val PRESET_COUNT = 4
    private val ML_DEFAULTS = listOf(60.0, 90.0, 120.0, 150.0)
    private val OZ_DEFAULTS = listOf(2.0, 3.0, 4.0, 5.0)
    private const val ML_DEFAULT_START = 120.0
    private const val OZ_DEFAULT_START = 4.0
    private const val ML_MAX = 500.0
    private const val OZ_MAX = 17.0

    fun step(unit: String): Double = if (unit == UnitConfig.FEEDING_UNIT_OZ) OZ_STEP else ML_STEP

    /** 最小一步，奶量不会减到 0：配方奶记录没有「0 ml」。 */
    fun min(unit: String): Double = step(unit)

    fun max(unit: String): Double = if (unit == UnitConfig.FEEDING_UNIT_OZ) OZ_MAX else ML_MAX

    /** 步进起点：上次奶量；从没记过时 120 ml / 4 oz。 */
    fun initial(history: FormulaAmountHistory?, unit: String): Double =
        history?.lastMl?.let { toDisplay(it, unit) }?.let { clamp(it, unit) }
            ?: if (unit == UnitConfig.FEEDING_UNIT_OZ) OZ_DEFAULT_START else ML_DEFAULT_START

    /** 4 个常用量（显示单位，从小到大）。 */
    fun presets(history: FormulaAmountHistory?, unit: String): List<Double> {
        // recentMl 新的在前：groupBy 保留首次出现的顺序，所以次数相同时最近用过的排前面。
        val frequent = history?.recentMl.orEmpty()
            .map { toDisplay(it, unit) }
            .filter { it in min(unit)..max(unit) }
            .groupBy { it }
            .entries
            .sortedByDescending { it.value.size }
            .map { it.key }
            .take(PRESET_COUNT)
        val defaults = if (unit == UnitConfig.FEEDING_UNIT_OZ) OZ_DEFAULTS else ML_DEFAULTS
        return (frequent + defaults.filter { it !in frequent }).take(PRESET_COUNT).sorted()
    }

    /** [floor] 是能减到的最小值：配方奶最少一步；混合喂养的奶量可以是 0（还没喂瓶）。 */
    fun increase(value: Double, unit: String, floor: Double = min(unit)): Double =
        clamp(alignToStep(value, unit) + step(unit), unit, floor)

    fun decrease(value: Double, unit: String, floor: Double = min(unit)): Double {
        val aligned = alignToStep(value, unit)
        // 不在步长上的值（如上次记了 125 ml）先落到下面最近的一格，再继续按步长减。
        val next = if (aligned < value) aligned else aligned - step(unit)
        return clamp(next, unit, floor)
    }

    fun canIncrease(value: Double, unit: String): Boolean = value < max(unit)

    fun canDecrease(value: Double, unit: String, floor: Double = min(unit)): Boolean = value > floor

    /** 存储的 ml 换成显示单位（编辑历史回填用）；oz 下对齐到 0.5。 */
    fun fromStorage(ml: Int, unit: String): Double = toDisplay(ml, unit)

    fun toStorage(value: Double, unit: String): Int = UnitConverter.feedingToStorage(value, unit)

    /** 「120」「4.5」：数字部分，单位另外显示。 */
    fun format(value: Double, unit: String): String = UnitConverter.formatFeedingAmount(value, unit)

    private fun toDisplay(ml: Int, unit: String): Double {
        val value = UnitConverter.feedingToDisplay(ml, unit)
        // ml 保留原值（125 ml 照样显示 125）；oz 对齐到 0.5。
        return if (unit == UnitConfig.FEEDING_UNIT_OZ) (value / OZ_STEP).roundToInt() * OZ_STEP else value
    }

    /** 不在步长上的值先向下取到最近一格，再加一步：125 ml 按「+」到 130，不到 135。 */
    private fun alignToStep(value: Double, unit: String): Double {
        val step = step(unit)
        return kotlin.math.floor(value / step + 1e-9) * step
    }

    private fun clamp(value: Double, unit: String, floor: Double = min(unit)): Double = value.coerceIn(floor, max(unit))
}
