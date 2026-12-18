package com.zero.components.dialog

import android.content.Context
import android.os.Bundle
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.core.view.ViewCompat
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.zero.components.R
import java.util.Calendar

/** 日期时间面板显示哪些滚轮列。 */
enum class DateTimeMode {
    DATE,
    TIME,
    TIME_SECOND,
    MONTH_DAY_TIME,
    MONTH_DAY_TIME_SECOND,
    DATE_TIME,
    DATE_TIME_SECOND,
    /** 日期 chip（今天、昨天和更早几天）+ 时、分两列滚轮：记录时间的默认形态。 */
    DAY_CHIP_TIME
}

/**
 * 日期时间面板：顶栏「取消 · 标题 · 确定」，下方是 [DateTimeWheelPicker] 滚轮；
 * [DateTimeMode.DAY_CHIP_TIME] 在滚轮上方加一行日期 chip，[DateTimeMode.TIME] 只选时间（护眼调光时段）。
 *
 * minTime / maxTime 只限制可选范围；跨天解释等业务规则由调用方负责。
 * 手指在滚轮上时面板不跟着下拉，只有抓手和顶栏能拖动关闭。
 */
class BabyCareDateTimeSheet : BabyCareSheet() {

    private class Spec(
        val title: String,
        val mode: DateTimeMode,
        val initialTime: Long,
        val minTime: Long?,
        val maxTime: Long?,
        val yearRange: IntRange?,
        val onConfirm: (Long) -> Unit,
        val onCancel: (() -> Unit)?,
        val clearText: String?,
        val onClear: (() -> Unit)?
    )

    private var spec: Spec? = null
    private var picker: DateTimeWheelPicker? = null

    override fun hasContent(): Boolean = spec != null

    override fun onCreateSheetView(inflater: LayoutInflater, container: ViewGroup): View =
        inflater.inflate(R.layout.sheet_babycare_date_time, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val spec = spec ?: return
        val wheel = DateTimeWheelPicker(
            root = view,
            mode = spec.mode,
            initialTime = spec.initialTime,
            minTime = spec.minTime,
            maxTime = spec.maxTime,
            yearRange = spec.yearRange
        )
        picker = wheel
        val wheelArea = view.findViewById<View>(R.id.picker_frame)
        ViewCompat.setAccessibilityPaneTitle(wheelArea, spec.title)
        protectFromSheetDrag(wheelArea)
        if (spec.mode == DateTimeMode.DAY_CHIP_TIME) bindDayChips(view, spec, wheel)
        bindHeader(view, spec.title, spec.onCancel) {
            spec.onConfirm(wheel.selectedTime())
        }
        val btnClear = view.findViewById<Button>(R.id.btn_picker_clear)
        if (!spec.clearText.isNullOrEmpty() && spec.onClear != null) {
            btnClear.text = spec.clearText
            btnClear.visibility = View.VISIBLE
            btnClear.setOnClickListener {
                dismiss()
                spec.onClear.invoke()
            }
        }
    }

    /**
     * 日期 chip：从可选范围的最后一天往前最多 [MAX_DAY_CHIPS] 天，最新的在最前；
     * 初始时间若更早，也单独补上那一天，编辑旧记录时不会丢掉原日期。
     */
    private fun bindDayChips(root: View, spec: Spec, wheel: DateTimeWheelPicker) {
        root.findViewById<View>(R.id.day_chip_scroll).visibility = View.VISIBLE
        val group = root.findViewById<ChipGroup>(R.id.day_chip_group)
        val context = root.context
        val effectiveMin = if (spec.minTime != null && spec.maxTime != null && spec.minTime > spec.maxTime) null else spec.minTime
        val lastDay = startOfDay(spec.maxTime ?: System.currentTimeMillis())
        val firstAllowedDay = effectiveMin?.let(::startOfDay)
        val clampedInitial = spec.initialTime.coerceIn(
            effectiveMin ?: Long.MIN_VALUE,
            spec.maxTime ?: Long.MAX_VALUE
        )
        val initialDay = startOfDay(clampedInitial)
        val days = buildList {
            var day = lastDay
            while (size < MAX_DAY_CHIPS && (firstAllowedDay == null || day >= firstAllowedDay)) {
                add(day)
                day = addDays(day, -1)
            }
            if (initialDay !in this) add(initialDay)
        }
        val today = startOfDay(System.currentTimeMillis())
        days.forEach { day ->
            group.addView(Chip(context).apply {
                id = View.generateViewId()
                text = dayLabel(context, day, today)
                isCheckable = true
                isChecked = day == initialDay
                tag = day
            })
        }
        group.setOnCheckedStateChangeListener { chipGroup, checkedIds ->
            val day = checkedIds.firstOrNull()
                ?.let { chipGroup.findViewById<Chip>(it)?.tag as? Long }
                ?: return@setOnCheckedStateChangeListener
            wheel.changeDay(day)
        }
    }

    private fun dayLabel(context: Context, day: Long, today: Long): String = when (day) {
        today -> context.getString(com.zero.common.R.string.today)
        addDays(today, -1) -> context.getString(com.zero.common.R.string.yesterday)
        else -> {
            val locale = context.resources.configuration.locales[0]
            DateFormat.format(DateFormat.getBestDateTimePattern(locale, DAY_CHIP_SKELETON), day).toString()
        }
    }

    private fun startOfDay(time: Long): Long = Calendar.getInstance().apply {
        timeInMillis = time
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    /** 按日历加减天数，跨夏令时也落在当天零点。 */
    private fun addDays(dayStart: Long, days: Int): Long = Calendar.getInstance().apply {
        timeInMillis = dayStart
        add(Calendar.DAY_OF_MONTH, days)
    }.timeInMillis

    override fun onDestroyView() {
        picker?.release()
        picker = null
        super.onDestroyView()
    }

    companion object {
        private const val MAX_DAY_CHIPS = 7
        private const val DAY_CHIP_SKELETON = "MMMdEEE"

        /**
         * 弹出日期时间面板。
         *
         * @param initialTime 初始时间，超出 [minTime, maxTime] 时收紧到边界
         * @param yearRange 年份列范围；为空时按 min/max 或最近 20 年推算
         */
        fun show(
            context: Context,
            title: String,
            initialTime: Long = System.currentTimeMillis(),
            mode: DateTimeMode = DateTimeMode.DATE_TIME,
            minTime: Long? = null,
            maxTime: Long? = null,
            yearRange: IntRange? = null,
            onConfirm: (Long) -> Unit,
            onCancel: (() -> Unit)? = null,
            clearText: String? = null,
            onClear: (() -> Unit)? = null
        ): BabyCareDialogHandle {
            val sheet = BabyCareDateTimeSheet()
            sheet.spec = Spec(title, mode, initialTime, minTime, maxTime, yearRange, onConfirm, onCancel, clearText, onClear)
            sheet.showIn(context)
            return sheet
        }
    }
}
