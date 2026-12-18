package com.zero.babycare.home.record.event

import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.TextViewCompat
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.gson.Gson
import com.zero.babycare.databinding.SheetEventFormBinding
import com.zero.babycare.home.record.RecordNumberInput
import com.zero.babycare.home.record.RecordTimeText
import com.zero.babydata.domain.MedicineUnit
import com.zero.babydata.entity.CustomEventData
import com.zero.babydata.entity.DiaperData
import com.zero.babydata.entity.EventExtraData
import com.zero.babydata.entity.EventRecord
import com.zero.babydata.entity.EventType
import com.zero.babydata.entity.GrowthData
import com.zero.babydata.entity.MedicineData
import com.zero.babydata.entity.MilestoneData
import com.zero.babydata.entity.SymptomData
import com.zero.babydata.entity.TemperatureData
import com.zero.babydata.entity.VaccineData
import com.zero.common.ext.getThemeColor
import com.zero.common.ext.setOnGuardedClickListener
import com.zero.common.util.UnitConfig
import com.zero.common.util.UnitConverter
import com.zero.components.dialog.BabyCareChoiceSheet
import com.zero.components.dialog.BabyCareDateTimeSheet
import com.zero.components.dialog.BabyCareDialogHandle
import com.zero.components.dialog.BabyCareSheet
import com.zero.components.dialog.ChoiceOption
import com.zero.components.dialog.DateTimeMode
import com.zero.components.motion.BabyCareHaptics
import com.zero.components.widget.FormRowView
import com.zero.common.R as CommonR
import kotlin.math.ceil
import kotlin.math.floor

/**
 * 「其他记录」的小表单面板：体温、用药、疫苗、就医、症状、体重 / 身高 / 头围、里程碑，
 * 不计时的护理和其他（剪指甲、护肤、鼻耳护理、拍嗝、哭闹、吐奶、自定义），以及尿布的颜色、性状和量。
 *
 * - 顶部「标题 + 现在 ›」改发生时间（里程碑改日期）；数值和必填项打开即聚焦键盘，每个输入框都配 imeOptions。
 * - 「保存」先在面板里校验必填项（错误写在行下），通过后面板收起，宿主写入并显示「已记录 … · 撤销」。
 * - 编辑历史时底部多一个红色「删除记录」：不确认，靠胶囊提示撤销。
 * - 修改时没动过的扩展数据原样保留（旧版本或导入带来的字段不会因为编辑丢失）。
 * - 表单内容、时间、折叠区和打开中的选择面板由 [state] 交给宿主的 DialogRestorer，旋转后原样回来。
 */
class EventFormSheet : BabyCareSheet() {

    /** 打开表单的参数：事件类型、编辑的原记录、预设时间、上次同类记录。能放进 Bundle，重建时用同一份。 */
    class Form private constructor(
        val type: Int,
        val original: EventRecord?,
        val presetTime: Long?,
        val previous: EventRecord?
    ) {
        fun toBundle(): Bundle = Bundle().apply {
            putInt(ARG_TYPE, type)
            original?.let { putString(ARG_ORIGINAL, gson.toJson(it)) }
            presetTime?.let { putLong(ARG_PRESET_TIME, it) }
            previous?.let { putString(ARG_PREVIOUS, gson.toJson(it)) }
        }

        companion object {
            /** 新增：[presetTime] 为空表示「现在」；[previous] 给「上次 6.6 kg」和默认测温部位、用药单位。 */
            fun create(type: Int, presetTime: Long?, previous: EventRecord?) = Form(type, null, presetTime, previous)

            fun edit(record: EventRecord) = Form(record.type, record.copy(), null, null)

            fun from(bundle: Bundle?): Form? {
                if (bundle == null || !bundle.containsKey(ARG_TYPE)) return null
                return Form(
                    bundle.getInt(ARG_TYPE),
                    bundle.getString(ARG_ORIGINAL)?.let { gson.fromJson(it, EventRecord::class.java) },
                    if (bundle.containsKey(ARG_PRESET_TIME)) bundle.getLong(ARG_PRESET_TIME) else null,
                    bundle.getString(ARG_PREVIOUS)?.let { gson.fromJson(it, EventRecord::class.java) }
                )
            }
        }
    }

    /** [onSave] 拿到的记录：新增时 eventId 为 0、babyId 由宿主填；修改时是原记录改过的副本。 */
    class Callbacks(val onSave: (EventRecord) -> Unit, val onDelete: (EventRecord) -> Unit)

    private enum class Field { VALUE, LOCATION, NAME, DOSAGE, UNIT, DOSE, SITE, CLINIC, BATCH, DESCRIPTION, NOTE }

    private var form: Form? = null
    private var callbacks: Callbacks? = null
    private var restored: Bundle? = null
    private var binding: SheetEventFormBinding? = null

    private var type = 0

    /** 选定的发生时间；新增且没改过时为空，保存那一刻取当前时间。 */
    private var time: Long? = null
    private var location = TemperatureData.LOCATION_EAR
    private var medicineUnit: String? = null
    private var consistency: String? = null
    private var stoolColor: String? = null
    private var urineAmount: String? = null
    private var moreOpen = false
    private val rows = linkedMapOf<Field, FormRowView>()
    private var numberInput: RecordNumberInput? = null
    private var picker: BabyCareDialogHandle? = null
    private var pickerKind: String? = null
    private var autoFocusPending = false

    override fun hasContent(): Boolean = form != null && callbacks != null

    override fun onCreateSheetView(inflater: LayoutInflater, container: ViewGroup): View {
        val form = requireNotNull(form)
        val binding = SheetEventFormBinding.inflate(inflater, container, false)
        this.binding = binding
        val restored = restored
        type = restored?.getInt(STATE_TYPE, form.type) ?: form.type
        time = if (restored != null) restored.getLong(STATE_TIME, NO_TIME).takeIf { it != NO_TIME }
            else form.original?.time ?: form.presetTime
        listOf(binding.groupMain, binding.groupMore, binding.groupNote).forEach {
            it.setBackgroundResource(CommonR.drawable.bg_fill_group)
        }
        bindTitle()
        binding.btnFormTime.setOnClickListener { openTimePicker() }
        binding.btnFormMore.setOnClickListener {
            moreOpen = !moreOpen
            renderMore()
            if (moreOpen) firstEmptyInput(binding.groupMore)?.let(::focus)
        }
        buildFields()
        prefill(form)
        restored?.let(::applyRestored)
        if (EventType.isDiaper(type)) bindDiaper()
        renderTime()
        renderMore()
        renderHint()
        binding.btnFormDelete.isVisible = form.original != null
        binding.btnFormSave.setOnGuardedClickListener { save() }
        binding.btnFormDelete.setOnGuardedClickListener {
            val original = form.original ?: return@setOnGuardedClickListener
            val callbacks = callbacks ?: return@setOnGuardedClickListener
            dismiss()
            callbacks.onDelete(original)
        }
        // 新增时直接把键盘给到第一个要填的格子；编辑和重建后不抢焦点。
        autoFocusPending = restored == null && form.original == null && autoFocusField() != null
        restored?.getString(STATE_PICKING)?.let { kind -> binding.root.post { if (isOpen) openPicker(kind) } }
        return binding.root
    }

    override fun onStart() {
        super.onStart()
        if (!autoFocusPending) return
        autoFocusPending = false
        val row = autoFocusField()?.let(rows::get) ?: return
        focus(row)
    }

    private fun bindTitle() {
        val binding = binding ?: return
        val subtype = EventSubtype.fromType(type)
        val title = when {
            EventType.isDiaper(type) -> getString(CommonR.string.diaper)
            subtype != null -> getString(subtype.nameResId)
            else -> getString(CommonR.string.event_category_other)
        }
        binding.tvFormTitle.text = title
        ViewCompat.setAccessibilityHeading(binding.tvFormTitle, true)
        ViewCompat.setAccessibilityPaneTitle(binding.root, title)
    }

    // ==================== 字段 ====================

    /** 按类型建行：主分组放必填和数值，「补充信息」折叠区放次要字段，最后是备注（就医的备注就是「医嘱」）。 */
    private fun buildFields() {
        val binding = binding ?: return
        val main = binding.groupMain
        val more = binding.groupMore
        when {
            type == EventType.HEALTH_TEMPERATURE -> {
                inputRow(main, Field.VALUE, CommonR.string.temperature_value, CommonR.string.field_required, DECIMAL, MAX_NUMBER)
                    .suffix = getString(CommonR.string.temperature_unit)
                selectRow(main, Field.LOCATION, CommonR.string.temperature_location_label) { openPicker(PICK_LOCATION) }
            }
            EventType.isGrowth(type) -> {
                val name = EventSubtype.fromType(type)?.nameResId ?: CommonR.string.event_category_growth
                inputRow(main, Field.VALUE, name, CommonR.string.field_required, DECIMAL, MAX_NUMBER).suffix = growthUnitLabel()
            }
            type == EventType.HEALTH_MEDICINE -> {
                inputRow(main, Field.NAME, CommonR.string.medicine_name, CommonR.string.field_required, TEXT, MAX_NAME)
                inputRow(main, Field.DOSAGE, CommonR.string.medicine_dosage, CommonR.string.field_optional, DECIMAL, MAX_NUMBER)
                selectRow(main, Field.UNIT, CommonR.string.medicine_unit) { openPicker(PICK_UNIT) }
            }
            type == EventType.HEALTH_VACCINE -> {
                inputRow(main, Field.NAME, CommonR.string.vaccine_name, CommonR.string.field_required, TEXT, MAX_NAME)
                inputRow(main, Field.DOSE, CommonR.string.vaccine_dose, CommonR.string.field_optional, NUMBER, MAX_NUMBER)
                inputRow(more, Field.SITE, CommonR.string.vaccine_site, CommonR.string.vaccine_site_hint, TEXT, MAX_NAME)
                inputRow(more, Field.CLINIC, CommonR.string.vaccine_clinic, CommonR.string.field_optional, TEXT, MAX_NAME)
                inputRow(more, Field.BATCH, CommonR.string.vaccine_batch, CommonR.string.field_optional, TEXT, MAX_NAME)
            }
            type == EventType.HEALTH_SYMPTOM ->
                inputRow(main, Field.DESCRIPTION, CommonR.string.symptom_description, CommonR.string.field_required, TEXT, MAX_TEXT)
            type == EventType.MILESTONE_CUSTOM ->
                inputRow(main, Field.NAME, CommonR.string.milestone_name, CommonR.string.field_required, TEXT, MAX_NAME)
            type == EventType.OTHER_CUSTOM -> {
                inputRow(main, Field.NAME, CommonR.string.custom_event_name, CommonR.string.custom_event_hint, TEXT, MAX_NAME)
                inputRow(main, Field.DESCRIPTION, CommonR.string.custom_event_description, CommonR.string.field_optional, TEXT, MAX_TEXT)
            }
        }
        if (EventType.isMilestone(type)) {
            // 里程碑：描述和备注都收在「补充信息」里，打开只看到日期和「保存」。
            inputRow(more, Field.DESCRIPTION, CommonR.string.field_description, CommonR.string.milestone_description_hint, TEXT, MAX_TEXT)
            inputRow(more, Field.NOTE, CommonR.string.note, CommonR.string.field_optional, TEXT, MAX_TEXT)
        } else {
            val label = if (type == EventType.HEALTH_DOCTOR) CommonR.string.doctor_advice else CommonR.string.note
            inputRow(binding.groupNote, Field.NOTE, label, CommonR.string.field_optional, TEXT, MAX_TEXT)
        }
        rows[Field.VALUE]?.editText?.addTextChangedListener(afterChanged { renderHint() })
        binding.groupMain.isVisible = binding.groupMain.childCount > 0
        binding.btnFormMore.isVisible = binding.groupMore.childCount > 0
    }

    private fun inputRow(group: LinearLayout, field: Field, labelRes: Int, hintRes: Int, inputType: Int, maxLength: Int): FormRowView {
        val row = FormRowView(group.context).apply {
            label = getString(labelRes)
            setMode(FormRowView.Mode.INPUT)
            hint = getString(hintRes)
            editText.inputType = inputType
            editText.filters = arrayOf(InputFilter.LengthFilter(maxLength))
            editText.addTextChangedListener(afterChanged { setError(null) })
        }
        group.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        rows[field] = row
        return row
    }

    private fun selectRow(group: LinearLayout, field: Field, labelRes: Int, onClick: () -> Unit): FormRowView {
        val row = FormRowView(group.context).apply {
            label = getString(labelRes)
            setMode(FormRowView.Mode.SELECT)
            hint = getString(CommonR.string.field_optional)
            setOnClickListener { onClick() }
        }
        group.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        rows[field] = row
        return row
    }

    /** 编辑时按原记录回填；新增时测温部位、用药单位沿用上次。 */
    private fun prefill(form: Form) {
        val original = form.original
        val previousExtra = form.previous?.let { EventExtraData.parse(it.type, it.extraData) }
        (previousExtra as? TemperatureData)?.let { location = it.location }
        (previousExtra as? MedicineData)?.unit?.let { medicineUnit = MedicineUnit.canonicalValue(it) }
        numberInput = when {
            type == EventType.HEALTH_TEMPERATURE -> RecordNumberInput(TEMPERATURE_UNIT)
            EventType.isGrowth(type) -> RecordNumberInput(growthUnit())
            else -> null
        }
        if (original == null) return
        setText(Field.NOTE, original.note)
        when (val extra = EventExtraData.parse(original.type, original.extraData)) {
            is TemperatureData -> {
                location = extra.location
                val text = UnitConverter.formatDecimal(extra.value)
                setText(Field.VALUE, text)
                numberInput = RecordNumberInput(TEMPERATURE_UNIT).withOriginal(text, extra.value)
            }
            is GrowthData -> {
                val unit = growthUnit()
                val display = if (type == EventType.GROWTH_WEIGHT) UnitConverter.weightToDisplay(extra.value, extra.unit, unit)
                    else UnitConverter.heightToDisplay(extra.value, extra.unit, unit)
                val text = UnitConverter.formatDecimal(display)
                setText(Field.VALUE, text)
                // 没改过的数值按原值原单位保存，换算和舍入不会悄悄改掉旧记录。
                numberInput = RecordNumberInput(unit).withOriginal(text, extra.value, extra.unit)
            }
            is MedicineData -> {
                setText(Field.NAME, extra.name)
                setText(Field.DOSAGE, extra.dosage)
                medicineUnit = extra.unit
            }
            is VaccineData -> {
                setText(Field.NAME, extra.name)
                setText(Field.DOSE, extra.dose?.toString())
                setText(Field.SITE, extra.site)
                setText(Field.CLINIC, extra.clinic)
                setText(Field.BATCH, extra.batchNumber)
            }
            is SymptomData -> setText(Field.DESCRIPTION, extra.description)
            is MilestoneData -> {
                setText(Field.NAME, extra.name)
                setText(Field.DESCRIPTION, extra.description)
            }
            is CustomEventData -> {
                setText(Field.NAME, extra.name)
                setText(Field.DESCRIPTION, extra.description)
            }
            is DiaperData -> {
                consistency = extra.consistency
                stoolColor = extra.color
                urineAmount = extra.urineAmount
            }
            else -> Unit
        }
        // 折叠区里已经有内容时直接展开，编辑时看得到。
        moreOpen = listOf(Field.SITE, Field.CLINIC, Field.BATCH).any { text(it).isNotEmpty() } ||
            (EventType.isMilestone(type) && (text(Field.DESCRIPTION).isNotEmpty() || text(Field.NOTE).isNotEmpty()))
    }

    private fun applyRestored(state: Bundle) {
        state.getBundle(STATE_ROWS)?.let { values -> rows.forEach { (field, row) ->
            if (row.mode == FormRowView.Mode.INPUT && values.containsKey(field.name)) row.value = values.getString(field.name)
        } }
        location = state.getString(STATE_LOCATION) ?: location
        medicineUnit = state.getString(STATE_UNIT)
        consistency = state.getString(STATE_CONSISTENCY)
        stoolColor = state.getString(STATE_COLOR)
        urineAmount = state.getString(STATE_URINE)
        moreOpen = state.getBoolean(STATE_MORE)
    }

    private fun setText(field: Field, value: String?) {
        rows[field]?.value = value.orEmpty()
    }

    private fun text(field: Field): String = rows[field]?.value?.toString()?.trim().orEmpty()

    private fun autoFocusField(): Field? = when {
        type == EventType.HEALTH_TEMPERATURE || EventType.isGrowth(type) -> Field.VALUE
        type == EventType.HEALTH_MEDICINE || type == EventType.HEALTH_VACCINE ||
            type == EventType.MILESTONE_CUSTOM || type == EventType.OTHER_CUSTOM -> Field.NAME
        type == EventType.HEALTH_SYMPTOM -> Field.DESCRIPTION
        else -> null
    }

    // ==================== 尿布 ====================

    private fun bindDiaper() {
        val binding = binding ?: return
        binding.chipsDiaperType.isVisible = true
        DIAPER_TYPES.forEach { diaperType ->
            val label = if (diaperType == EventType.DIAPER_DRY) getString(CommonR.string.diaper_quick_dry)
                else EventSubtype.fromType(diaperType)?.let { getString(it.nameResId) }.orEmpty()
            binding.chipsDiaperType.addView(chip(label, diaperType, checked = diaperType == type))
        }
        binding.chipsDiaperType.setOnCheckedStateChangeListener { group, ids ->
            val picked = ids.firstOrNull()?.let { group.findViewById<Chip>(it)?.tag as? Int } ?: return@setOnCheckedStateChangeListener
            type = picked
            renderDiaper()
        }
        bindOptions(binding.chipsConsistency, CONSISTENCY_OPTIONS, consistency) { consistency = it }
        bindOptions(binding.chipsColor, COLOR_OPTIONS, stoolColor) { stoolColor = it }
        bindOptions(binding.chipsUrine, URINE_OPTIONS, urineAmount) { urineAmount = it }
        listOf(binding.tvConsistencyLabel, binding.tvColorLabel, binding.tvUrineLabel).forEach {
            ViewCompat.setAccessibilityHeading(it, true)
        }
        renderDiaper()
    }

    /** 单选 chip：再点一下已选的取消选择（不填）；库里有、但这里没列出的旧值不选中也不会被清掉。 */
    private fun bindOptions(group: ChipGroup, options: List<Pair<String, Int>>, selected: String?, onChange: (String?) -> Unit) {
        group.isSingleSelection = true
        options.forEach { (code, labelRes) -> group.addView(chip(getString(labelRes), code, checked = code == selected)) }
        group.setOnCheckedStateChangeListener { chipGroup, ids ->
            onChange(ids.firstOrNull()?.let { chipGroup.findViewById<Chip>(it)?.tag as? String })
        }
    }

    private fun chip(label: String, tag: Any, checked: Boolean): Chip = Chip(requireContext()).apply {
        id = View.generateViewId()
        text = label
        this.tag = tag
        isCheckable = true
        isChecked = checked
    }

    private fun renderDiaper() {
        val binding = binding ?: return
        val stool = type == EventType.DIAPER_DIRTY || type == EventType.DIAPER_MIXED
        val urine = type == EventType.DIAPER_WET || type == EventType.DIAPER_MIXED
        binding.diaperDetails.isVisible = stool || urine
        listOf(binding.tvConsistencyLabel, binding.chipsConsistency, binding.tvColorLabel, binding.chipsColor)
            .forEach { it.isVisible = stool }
        binding.tvUrineLabel.isVisible = urine
        binding.chipsUrine.isVisible = urine
    }

    private fun diaperData(original: EventRecord?): DiaperData? {
        val stool = type == EventType.DIAPER_DIRTY || type == EventType.DIAPER_MIXED
        val urine = type == EventType.DIAPER_WET || type == EventType.DIAPER_MIXED
        val originalDesc = (original?.let { EventExtraData.parse(it.type, it.extraData) } as? DiaperData)?.abnormalDesc
        val pickedConsistency = consistency.takeIf { stool }
        val pickedColor = stoolColor.takeIf { stool }
        val pickedUrine = urineAmount.takeIf { urine }
        if (pickedConsistency == null && pickedColor == null && pickedUrine == null && originalDesc == null) return null
        return DiaperData(color = pickedColor, consistency = pickedConsistency, urineAmount = pickedUrine,
            abnormal = pickedUrine == DiaperData.URINE_AMOUNT_MUCH, abnormalDesc = originalDesc)
    }

    // ==================== 时间与选择面板 ====================

    private fun renderTime() {
        val binding = binding ?: return
        val now = System.currentTimeMillis()
        val value = time
        val text = when {
            EventType.isMilestone(type) -> RecordTimeText.day(requireContext(), value ?: now)
            value == null -> getString(CommonR.string.time_chip_now)
            else -> RecordTimeText.dayTime(requireContext(), value)
        }
        binding.btnFormTime.text = text
        binding.btnFormTime.contentDescription = getString(CommonR.string.accessibility_pair_format,
            getString(CommonR.string.record_time_label), text)
    }

    private fun openTimePicker() = openPicker(PICK_TIME)

    private fun openPicker(kind: String) {
        val context = context ?: return
        picker?.dismiss()
        pickerKind = kind
        picker = when (kind) {
            PICK_TIME -> {
                val now = System.currentTimeMillis()
                val milestone = EventType.isMilestone(type)
                BabyCareDateTimeSheet.show(
                    context = context,
                    title = getString(if (milestone) CommonR.string.select_date else CommonR.string.select_time),
                    initialTime = time ?: now,
                    mode = if (milestone) DateTimeMode.DATE else DateTimeMode.DAY_CHIP_TIME,
                    maxTime = now,
                    onConfirm = { picked ->
                        time = picked
                        renderTime()
                    }
                )
            }
            PICK_LOCATION -> BabyCareChoiceSheet.show(
                context = context,
                title = getString(CommonR.string.temperature_location_label),
                options = LOCATION_OPTIONS.map { (code, labelRes) -> ChoiceOption(code, getString(labelRes)) },
                selectedValue = location,
                onSelected = { picked ->
                    location = picked
                    renderSelects()
                    renderHint()
                }
            )
            PICK_UNIT -> BabyCareChoiceSheet.show(
                context = context,
                title = getString(CommonR.string.medicine_unit),
                options = MedicineUnit.entries.map { unit ->
                    ChoiceOption(unit.code, MedicineUnitText.label(unit.code, ::getString).orEmpty())
                },
                selectedValue = MedicineUnit.canonicalValue(medicineUnit),
                onSelected = { picked ->
                    medicineUnit = picked
                    renderSelects()
                }
            )
            else -> null
        }
    }

    private fun renderSelects() {
        rows[Field.LOCATION]?.value = LOCATION_OPTIONS.firstOrNull { it.first == location }?.let { getString(it.second) } ?: location
        rows[Field.UNIT]?.value = MedicineUnitText.label(medicineUnit, ::getString)
    }

    private fun renderMore() {
        val binding = binding ?: return
        renderSelects()
        val hasMore = binding.groupMore.childCount > 0
        binding.groupMore.isVisible = hasMore && moreOpen
        binding.btnFormMore.setIconResource(if (moreOpen) CommonR.drawable.ic_sym_chevron_up else CommonR.drawable.ic_sym_chevron_down)
        ViewCompat.setStateDescription(binding.btnFormMore,
            getString(if (moreOpen) CommonR.string.state_expanded else CommonR.string.state_collapsed))
        // 症状只留一个文字框；旧记录本来就有备注时才把备注行显示出来。
        val noteRow = binding.groupNote.childCount > 0
        val symptomWithoutNote = type == EventType.HEALTH_SYMPTOM && form?.original?.note.isNullOrBlank()
        binding.groupNote.isVisible = noteRow && !symptomWithoutNote
        linkImeChain()
    }

    /**
     * 数值下面的一行：体温只在不正常时显示状态词和图标（高烧危险色，偏低和低烧提醒色）；
     * 新增体重、身高、头围时显示「上次 6.6 kg · 11月20日」。
     */
    private fun renderHint() {
        val binding = binding ?: return
        val hint = binding.tvFormHint
        if (type == EventType.HEALTH_TEMPERATURE) {
            val status = text(Field.VALUE).toDoubleOrNull()?.let { EventTemperatureStatusResolver.resolve(it, location) }
            if (status == null || status == EventTemperatureStatus.Normal) {
                hint.isVisible = false
                return
            }
            val color = requireContext().getThemeColor(
                if (status == EventTemperatureStatus.HighFever) CommonR.attr.colorDanger else CommonR.attr.colorWarning)
            hint.text = getString(status.labelResId)
            hint.setTextColor(color)
            val iconSize = resources.getDimensionPixelSize(CommonR.dimen.icon_size_small)
            val icon = ContextCompat.getDrawable(requireContext(),
                if (status == EventTemperatureStatus.HighFever) CommonR.drawable.ic_sym_triangle_exclamation_point
                else CommonR.drawable.ic_sym_circle_exclamation_point)?.apply { setBounds(0, 0, iconSize, iconSize) }
            hint.setCompoundDrawablesRelative(icon, null, null, null)
            TextViewCompat.setCompoundDrawableTintList(hint, ColorStateList.valueOf(color))
            ViewCompat.setAccessibilityLiveRegion(hint, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)
            hint.isVisible = true
            return
        }
        val previous = form?.previous?.takeIf { EventType.isGrowth(type) && form?.original == null }
        val data = previous?.let { EventExtraData.parse(it.type, it.extraData) as? GrowthData }
        if (previous == null || data == null) {
            hint.isVisible = false
            return
        }
        val unit = growthUnit()
        val display = if (type == EventType.GROWTH_WEIGHT) UnitConverter.weightToDisplay(data.value, data.unit, unit)
            else UnitConverter.heightToDisplay(data.value, data.unit, unit)
        val value = getString(CommonR.string.value_with_unit_format, UnitConverter.formatDecimal(display), growthUnitLabel())
        hint.text = getString(CommonR.string.last_value_format,
            getString(CommonR.string.dot_pair_format, value, RecordTimeText.day(requireContext(), previous.time)))
        hint.setTextColor(requireContext().getThemeColor(CommonR.attr.colorTextSecondary))
        hint.setCompoundDrawablesRelative(null, null, null, null)
        hint.isVisible = true
    }

    /** 可见输入框按顺序串起来：前面的「下一项」跳到下一个格子，最后一个「完成」收起键盘。 */
    private fun linkImeChain() {
        val inputs = rows.values.filter { it.mode == FormRowView.Mode.INPUT && it.visibleInForm() }
        inputs.forEachIndexed { index, row ->
            val next = inputs.getOrNull(index + 1)
            row.editText.imeOptions = if (next == null) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT
            row.editText.nextFocusForwardId = next?.editText?.id ?: View.NO_ID
        }
    }

    /** 还没挂到窗口上时 View.isShown 为 false，这里按到面板根部的各层可见性判断。 */
    private fun FormRowView.visibleInForm(): Boolean {
        var view: View? = this
        val root = binding?.root
        while (view != null && view !== root) {
            if (view.visibility != View.VISIBLE) return false
            view = view.parent as? View
        }
        return true
    }

    private fun firstEmptyInput(group: LinearLayout): FormRowView? = (0 until group.childCount)
        .mapNotNull { group.getChildAt(it) as? FormRowView }
        .firstOrNull { it.mode == FormRowView.Mode.INPUT && it.value.isNullOrEmpty() }

    private fun focus(row: FormRowView) {
        row.editText.requestFocus()
        row.editText.setSelection(row.editText.text?.length ?: 0)
        val window = dialog?.window ?: return
        WindowCompat.getInsetsController(window, row.editText).show(WindowInsetsCompat.Type.ime())
    }

    // ==================== 保存 ====================

    private fun save() {
        val record = buildRecord() ?: return
        val callbacks = callbacks ?: return
        dialog?.window?.let { WindowCompat.getInsetsController(it, it.decorView).hide(WindowInsetsCompat.Type.ime()) }
        // 先关面板再保存：胶囊提示出现在页面上，不被面板挡住。
        dismiss()
        callbacks.onSave(record)
    }

    /** 校验并组装记录；必填项没填时把错误写在行下、把焦点移过去，返回 null。 */
    private fun buildRecord(): EventRecord? {
        val form = form ?: return null
        rows.values.forEach { it.setError(null) }
        val original = form.original
        val extra: EventExtraData? = when {
            EventType.isDiaper(type) -> diaperData(original)
            type == EventType.HEALTH_TEMPERATURE -> {
                val value = numberInput?.number(text(Field.VALUE))
                    ?: return fail(Field.VALUE, CommonR.string.temperature_value_required)
                if (value !in MIN_TEMPERATURE_C..MAX_TEMPERATURE_C) {
                    return fail(Field.VALUE, rangeMessage(MIN_TEMPERATURE_C, MAX_TEMPERATURE_C))
                }
                TemperatureData(value, location)
            }
            EventType.isGrowth(type) -> {
                val growth = numberInput?.growth(text(Field.VALUE))
                    ?: return fail(Field.VALUE, CommonR.string.event_value_required)
                if (!isValidGrowthMeasurement(type, growth)) {
                    return fail(Field.VALUE, growthRangeMessage())
                }
                growth
            }
            type == EventType.HEALTH_MEDICINE -> MedicineData(
                text(Field.NAME).ifEmpty { return fail(Field.NAME, CommonR.string.medicine_name_hint) },
                text(Field.DOSAGE).ifEmpty { null }, medicineUnit)
            type == EventType.HEALTH_VACCINE -> VaccineData(
                name = text(Field.NAME).ifEmpty { return fail(Field.NAME, CommonR.string.vaccine_name_hint) },
                dose = text(Field.DOSE).toIntOrNull()?.takeIf { it > 0 },
                site = text(Field.SITE).ifEmpty { null },
                batchNumber = text(Field.BATCH).ifEmpty { null },
                clinic = text(Field.CLINIC).ifEmpty { null })
            type == EventType.HEALTH_SYMPTOM ->
                SymptomData(text(Field.DESCRIPTION).ifEmpty { return fail(Field.DESCRIPTION, CommonR.string.symptom_hint) })
            EventType.isMilestone(type) -> MilestoneData(
                name = if (type == EventType.MILESTONE_CUSTOM)
                    text(Field.NAME).ifEmpty { return fail(Field.NAME, CommonR.string.milestone_name_hint) } else null,
                description = text(Field.DESCRIPTION).ifEmpty { null },
                isFirst = true)
            type == EventType.OTHER_CUSTOM -> {
                val name = text(Field.NAME)
                val description = text(Field.DESCRIPTION)
                if (name.isEmpty() && description.isEmpty()) return fail(Field.NAME, CommonR.string.custom_event_required)
                CustomEventData(name.ifEmpty { null }, description.ifEmpty { null })
            }
            else -> null
        }
        val sameType = original != null && original.type == type
        val extraJson = when {
            // 没有表单的类型（就医、护理、其他）和没改过的内容保留原文，旧字段不丢。
            sameType && !hasEditableExtra(type) -> original!!.extraData
            sameType && extra == EventExtraData.parse(type, original!!.extraData) -> original.extraData
            else -> extra?.toJson().orEmpty()
        }
        val now = System.currentTimeMillis()
        return (original?.copy() ?: EventRecord(createdAt = now)).copy(
            type = type,
            time = time ?: now,
            note = text(Field.NOTE)
        ).also { it.extraData = extraJson }
    }

    private fun fail(field: Field, messageRes: Int): EventRecord? = fail(field, getString(messageRes))

    private fun fail(field: Field, message: String): EventRecord? {
        val row = rows[field] ?: return null
        BabyCareHaptics.perform(row, BabyCareHaptics.Moment.REJECT)
        if (binding?.groupMore?.let { row.parent === it } == true && !moreOpen) {
            moreOpen = true
            renderMore()
        }
        row.setError(message)
        focus(row)
        return null
    }

    /** 校验成长测量值处于合理生理范围，防止 0 或极端误输入污染成长曲线纵轴与 WHO 百分位。 */
    private fun isValidGrowthMeasurement(eventType: Int, data: GrowthData): Boolean {
        if (!data.value.isFinite() || data.value <= 0.0) return false
        val range = growthRange(eventType) ?: return true
        return convertGrowth(eventType, data.value, data.unit, standardGrowthUnit(eventType)) in range
    }

    /** 成长测量的合理范围，按标准单位（体重 kg，身长、头围 cm）。 */
    private fun growthRange(eventType: Int): ClosedFloatingPointRange<Double>? = when (eventType) {
        EventType.GROWTH_WEIGHT -> MIN_WEIGHT_KG..MAX_WEIGHT_KG
        EventType.GROWTH_HEIGHT -> MIN_HEIGHT_CM..MAX_HEIGHT_CM
        EventType.GROWTH_HEAD -> MIN_HEAD_CM..MAX_HEAD_CM
        else -> null
    }

    private fun standardGrowthUnit(eventType: Int): String =
        if (eventType == EventType.GROWTH_WEIGHT) UnitConfig.WEIGHT_UNIT_KG else UnitConfig.HEIGHT_UNIT_CM

    private fun convertGrowth(eventType: Int, value: Double, fromUnit: String, toUnit: String): Double =
        if (eventType == EventType.GROWTH_WEIGHT) UnitConverter.weightToDisplay(value, fromUnit, toUnit)
        else UnitConverter.heightToDisplay(value, fromUnit, toUnit)

    /** 成长测量值超出范围时的提示，上下限换算成用户当前选的单位（kg / lb、cm / in）。 */
    private fun growthRangeMessage(): String {
        val range = growthRange(type) ?: return getString(CommonR.string.measurement_value_invalid)
        val from = standardGrowthUnit(type)
        val to = growthUnit()
        return rangeMessage(convertGrowth(type, range.start, from, to), convertGrowth(type, range.endInclusive, from, to))
    }

    /**
     * 「请输入 a–b 之间的数值」。上下限向内取到 1 位小数（下限进位、上限舍去）：
     * 换算成 lb / in 后若四舍五入，提示里的数字自己就会被拒（如 0.2 kg ≈ 0.44 lb 显示成 0.4）。
     */
    private fun rangeMessage(min: Double, max: Double): String = getString(
        CommonR.string.measurement_value_out_of_range,
        UnitConverter.formatDecimal(ceil(min * 10 - ROUNDING_TOLERANCE) / 10),
        UnitConverter.formatDecimal(floor(max * 10 + ROUNDING_TOLERANCE) / 10)
    )

    private fun hasEditableExtra(type: Int): Boolean =
        EventType.isDiaper(type) || EventType.isGrowth(type) || EventType.isMilestone(type) ||
            type == EventType.HEALTH_TEMPERATURE || type == EventType.HEALTH_MEDICINE ||
            type == EventType.HEALTH_VACCINE || type == EventType.HEALTH_SYMPTOM || type == EventType.OTHER_CUSTOM

    private fun growthUnit(): String =
        if (type == EventType.GROWTH_WEIGHT) UnitConfig.getWeightUnit() else UnitConfig.getHeightUnit()

    private fun growthUnitLabel(): String = getString(
        if (type == EventType.GROWTH_WEIGHT) UnitConfig.getWeightUnitLabelResId() else UnitConfig.getHeightUnitLabelResId())

    private fun afterChanged(action: () -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) = action()
    }

    // ==================== 重建 ====================

    /** 交给 DialogRestorer：打开参数 + 当前填写的内容、时间、折叠区和打开中的选择面板。 */
    fun state(): Bundle? {
        val form = form ?: return null
        return form.toBundle().apply {
            putInt(STATE_TYPE, type)
            putLong(STATE_TIME, time ?: NO_TIME)
            putBundle(STATE_ROWS, Bundle().apply {
                rows.forEach { (field, row) ->
                    if (row.mode == FormRowView.Mode.INPUT) putString(field.name, row.value?.toString())
                }
            })
            putString(STATE_LOCATION, location)
            putString(STATE_UNIT, medicineUnit)
            putString(STATE_CONSISTENCY, consistency)
            putString(STATE_COLOR, stoolColor)
            putString(STATE_URINE, urineAmount)
            putBoolean(STATE_MORE, moreOpen)
            putString(STATE_PICKING, pickerKind.takeIf { picker?.isOpen == true })
        }
    }

    override fun onDestroyView() {
        binding = null
        rows.clear()
        super.onDestroyView()
    }

    override fun onDismiss(dialog: DialogInterface) {
        picker?.dismiss()
        picker = null
        super.onDismiss(dialog)
    }

    companion object {
        private val gson = Gson()

        private const val ARG_TYPE = "event_form_type"
        private const val ARG_ORIGINAL = "event_form_original"
        private const val ARG_PRESET_TIME = "event_form_preset_time"
        private const val ARG_PREVIOUS = "event_form_previous"
        private const val STATE_TYPE = "event_form_state_type"
        private const val STATE_TIME = "event_form_state_time"
        private const val STATE_ROWS = "event_form_state_rows"
        private const val STATE_LOCATION = "event_form_state_location"
        private const val STATE_UNIT = "event_form_state_unit"
        private const val STATE_CONSISTENCY = "event_form_state_consistency"
        private const val STATE_COLOR = "event_form_state_color"
        private const val STATE_URINE = "event_form_state_urine"
        private const val STATE_MORE = "event_form_state_more"
        private const val STATE_PICKING = "event_form_state_picking"
        private const val NO_TIME = -1L

        private const val PICK_TIME = "time"
        private const val PICK_LOCATION = "location"
        private const val PICK_UNIT = "unit"

        private const val TEMPERATURE_UNIT = "celsius"
        private const val MIN_TEMPERATURE_C = 30.0
        private const val MAX_TEMPERATURE_C = 45.0
        private const val MIN_WEIGHT_KG = 0.2
        private const val MAX_WEIGHT_KG = 60.0
        private const val MIN_HEIGHT_CM = 20.0
        private const val MAX_HEIGHT_CM = 180.0
        private const val MIN_HEAD_CM = 15.0
        private const val MAX_HEAD_CM = 80.0
        /** 浮点换算后 x*10 可能是 6.0000000001 这类值，向内取整前先容掉这点误差。 */
        private const val ROUNDING_TOLERANCE = 1e-6
        private const val MAX_NUMBER = 6
        private const val MAX_NAME = 50
        private const val MAX_TEXT = 200

        private const val TEXT = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        private const val DECIMAL = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        private const val NUMBER = InputType.TYPE_CLASS_NUMBER

        private val DIAPER_TYPES = listOf(EventType.DIAPER_WET, EventType.DIAPER_DIRTY, EventType.DIAPER_MIXED, EventType.DIAPER_DRY)

        private val LOCATION_OPTIONS = listOf(
            TemperatureData.LOCATION_EAR to CommonR.string.temperature_location_ear,
            TemperatureData.LOCATION_FOREHEAD to CommonR.string.temperature_location_forehead,
            TemperatureData.LOCATION_ARMPIT to CommonR.string.temperature_location_armpit,
            TemperatureData.LOCATION_ORAL to CommonR.string.temperature_location_oral,
            TemperatureData.LOCATION_RECTAL to CommonR.string.temperature_location_rectal
        )
        private val CONSISTENCY_OPTIONS = listOf(
            DiaperData.CONSISTENCY_WATERY to CommonR.string.stool_consistency_watery,
            DiaperData.CONSISTENCY_NORMAL to CommonR.string.stool_consistency_soft,
            DiaperData.CONSISTENCY_HARD to CommonR.string.stool_consistency_hard
        )
        private val COLOR_OPTIONS = listOf(
            DiaperData.COLOR_YELLOW to CommonR.string.stool_color_yellow,
            DiaperData.COLOR_GREEN to CommonR.string.stool_color_green,
            DiaperData.COLOR_BROWN to CommonR.string.stool_color_brown,
            DiaperData.COLOR_BLACK to CommonR.string.stool_color_black
        )
        private val URINE_OPTIONS = listOf(
            DiaperData.URINE_AMOUNT_LITTLE to CommonR.string.urine_amount_little,
            DiaperData.URINE_AMOUNT_NORMAL to CommonR.string.urine_amount_normal,
            DiaperData.URINE_AMOUNT_MUCH to CommonR.string.urine_amount_much
        )

        /**
         * @param args 第一次打开传 [Form.toBundle]；重建时传上次 [state] 保存的内容
         */
        fun show(context: Context, args: Bundle, callbacks: Callbacks): EventFormSheet {
            val form = requireNotNull(Form.from(args))
            val sheet = EventFormSheet()
            sheet.form = form
            sheet.callbacks = callbacks
            sheet.restored = args.takeIf { it.containsKey(STATE_TYPE) }
            sheet.showIn(context)
            return sheet
        }
    }
}
