package com.zero.babycare.home.record.solid

import android.content.Context
import android.os.Bundle
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.zero.babycare.databinding.ViewSolidFoodFormBinding
import com.zero.babydata.entity.FeedingRecord
import com.zero.babydata.entity.SolidFoodType
import com.zero.common.R as CommonR

/**
 * 辅食表单（方案「喂奶与睡眠 · 辅食、其他」）：9 大类横滑 chip → 选中后展开子类 chip →
 * 食物名称（只有需要写具体食物的子类才出现）、食用量（单位随子类：克 / 毫升 / 滴）、「首次尝试」开关。
 * 过敏提示沿用原来的三个条件：选了具体食物、打开了「首次尝试」、[SolidFoodType.isAllergenRisk] 为真。
 */
class SolidFoodFormView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    /** 保存时读取的内容；[subtype] 为空表示还没选种类。 */
    data class Values(val subtype: Int?, val foodName: String?, val amount: Int?, val firstTime: Boolean)

    private val binding = ViewSolidFoodFormBinding.inflate(LayoutInflater.from(context), this)
    private var category: Int? = null
    private var subtype: Int? = null
    private var programmatic = false

    /** 用户改了任何一项（用于返回时判断要不要提示放弃）。 */
    var onChanged: (() -> Unit)? = null

    init {
        orientation = VERTICAL
        CATEGORIES.forEach { (value, label) ->
            binding.solidCategoryChips.addView(chip(value, context.getString(label)))
        }
        binding.solidCategoryChips.setOnCheckedStateChangeListener { group, ids ->
            if (programmatic) return@setOnCheckedStateChangeListener
            selectCategory(ids.firstOrNull()?.let { group.findViewById<Chip>(it).tag as Int }, keepSubtype = false)
            changed()
        }
        binding.solidSubtypeChips.setOnCheckedStateChangeListener { group, ids ->
            if (programmatic) return@setOnCheckedStateChangeListener
            subtype = ids.firstOrNull()?.let { group.findViewById<Chip>(it).tag as Int }
            renderSubtype()
            changed()
        }
        binding.rowSolidName.editText.doAfterTextChanged { changed() }
        binding.rowSolidAmount.editText.doAfterTextChanged { changed() }
        binding.rowSolidFirstTime.onCheckedChange = {
            renderAllergen()
            changed()
        }
        ViewCompat.setAccessibilityLiveRegion(binding.tvSolidAllergen, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
    }

    fun values(): Values = Values(
        subtype = subtype,
        foodName = binding.rowSolidName.value?.toString()?.trim()?.takeIf { it.isNotEmpty() && binding.rowSolidName.visibility == View.VISIBLE },
        amount = binding.rowSolidAmount.value?.toString()?.toIntOrNull()?.takeIf { it > 0 },
        firstTime = binding.rowSolidFirstTime.isChecked
    )

    /** 编辑历史时按记录回填。 */
    fun fill(record: FeedingRecord) {
        programmatic = true
        val type = record.solidFoodType
        val recordCategory = type?.let { if (it == SolidFoodType.OTHER) SolidFoodType.CATEGORY_OTHER else SolidFoodType.getCategory(it) }
        checkByTag(binding.solidCategoryChips, recordCategory)
        selectCategory(recordCategory, keepSubtype = true, preferred = type)
        binding.rowSolidName.value = record.foodName.orEmpty()
        binding.rowSolidAmount.value = record.feedingAmount?.takeIf { it > 0 }?.toString().orEmpty()
        binding.rowSolidFirstTime.isChecked = record.isFirstTime
        renderAllergen()
        programmatic = false
    }

    fun saveState(): Bundle = bundleOf(
        STATE_CATEGORY to (category ?: 0),
        STATE_SUBTYPE to (subtype ?: 0),
        STATE_NAME to binding.rowSolidName.value?.toString().orEmpty(),
        STATE_AMOUNT to binding.rowSolidAmount.value?.toString().orEmpty(),
        STATE_FIRST to binding.rowSolidFirstTime.isChecked
    )

    fun restoreState(state: Bundle?) {
        state ?: return
        programmatic = true
        val savedCategory = state.getInt(STATE_CATEGORY).takeIf { it != 0 }
        checkByTag(binding.solidCategoryChips, savedCategory)
        selectCategory(savedCategory, keepSubtype = true, preferred = state.getInt(STATE_SUBTYPE).takeIf { it != 0 })
        binding.rowSolidName.value = state.getString(STATE_NAME)
        binding.rowSolidAmount.value = state.getString(STATE_AMOUNT)
        binding.rowSolidFirstTime.isChecked = state.getBoolean(STATE_FIRST)
        renderAllergen()
        programmatic = false
    }

    /** 选大类：「其他」直接要求写食物名称；其余展开子类 chip，默认选第一个（或 [preferred]）。 */
    private fun selectCategory(value: Int?, keepSubtype: Boolean, preferred: Int? = null) {
        category = value
        val group = binding.solidSubtypeChips
        val wasProgrammatic = programmatic
        programmatic = true
        group.removeAllViews()
        val subtypes = value?.takeIf { it != SolidFoodType.CATEGORY_OTHER }?.let(SolidFoodType::getSubtypes).orEmpty()
        subtypes.forEach { (type, label) -> group.addView(chip(type, context.getString(label))) }
        subtype = when {
            value == null -> null
            value == SolidFoodType.CATEGORY_OTHER -> SolidFoodType.OTHER
            keepSubtype && preferred != null && subtypes.any { it.first == preferred } -> preferred
            else -> subtypes.firstOrNull()?.first
        }
        checkByTag(group, subtype)
        programmatic = wasProgrammatic
        binding.solidSubtypeScroll.visibility = if (subtypes.isEmpty()) View.GONE else View.VISIBLE
        binding.solidRows.visibility = if (value == null) View.GONE else View.VISIBLE
        renderSubtype()
    }

    private fun renderSubtype() {
        val type = subtype
        binding.rowSolidName.visibility = if (type != null && SolidFoodType.requiresFoodName(type)) View.VISIBLE else View.GONE
        binding.rowSolidAmount.suffix = type?.let { context.getString(SolidFoodType.getDefaultUnitResId(it)) }
        renderAllergen()
    }

    private fun renderAllergen() {
        val type = subtype
        val show = type != null && binding.rowSolidFirstTime.isChecked && SolidFoodType.isAllergenRisk(type)
        binding.tvSolidAllergen.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun changed() {
        if (!programmatic) onChanged?.invoke()
    }

    private fun chip(value: Int, label: String) = Chip(context).apply {
        id = View.generateViewId()
        tag = value
        text = label
        isCheckable = true
    }

    private fun checkByTag(group: ChipGroup, value: Int?) {
        if (value == null) {
            group.clearCheck()
            return
        }
        for (index in 0 until group.childCount) {
            val chip = group.getChildAt(index) as Chip
            if (chip.tag == value) group.check(chip.id)
        }
    }

    private companion object {
        val CATEGORIES = listOf(
            SolidFoodType.CATEGORY_STAPLE to CommonR.string.solid_category_staple,
            SolidFoodType.CATEGORY_VEGETABLE to CommonR.string.solid_category_vegetable,
            SolidFoodType.CATEGORY_FRUIT to CommonR.string.solid_category_fruit,
            SolidFoodType.CATEGORY_PROTEIN to CommonR.string.solid_category_protein,
            SolidFoodType.CATEGORY_DAIRY to CommonR.string.solid_category_dairy,
            SolidFoodType.CATEGORY_DRINK to CommonR.string.solid_category_drink,
            SolidFoodType.CATEGORY_SUPPLEMENT to CommonR.string.solid_category_supplement,
            SolidFoodType.CATEGORY_SNACK to CommonR.string.solid_category_snack,
            SolidFoodType.CATEGORY_OTHER to CommonR.string.solid_category_other
        )
        const val STATE_CATEGORY = "solid_category"
        const val STATE_SUBTYPE = "solid_subtype"
        const val STATE_NAME = "solid_name"
        const val STATE_AMOUNT = "solid_amount"
        const val STATE_FIRST = "solid_first"
    }
}
