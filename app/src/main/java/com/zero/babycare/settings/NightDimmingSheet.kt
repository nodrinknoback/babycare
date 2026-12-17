package com.zero.babycare.settings

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import com.google.android.material.chip.Chip
import com.zero.babycare.R
import com.zero.babycare.databinding.SheetNightDimmingBinding
import com.zero.common.theme.NightDimmingSetting
import com.zero.components.dialog.BabyCareDateTimeSheet
import com.zero.components.dialog.BabyCareDialogHandle
import com.zero.components.dialog.BabyCareSheet
import com.zero.components.dialog.DateTimeMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 调光时段面板：「开始」「结束」两行，点开用日期时间面板的只选时间模式；下面 3 个预设（20:00–07:00、21:00–06:00、全天）。
 * 改动立刻生效；时段跨午夜按跨天算，起止相同就是全天。
 */
class NightDimmingSheet : BabyCareSheet() {

    /** 正在用时间面板改哪一端；重建后由设置页带回来，接着弹出同一个时间面板。 */
    enum class Editing { NONE, START, END }

    private class Spec(
        var startMinutes: Int,
        var endMinutes: Int,
        val formatMinutes: (Int) -> String,
        val onChanged: (start: Int, end: Int) -> Unit,
        var reopenEditing: Editing
    )

    private var spec: Spec? = null
    private var binding: SheetNightDimmingBinding? = null
    private var timePicker: BabyCareDialogHandle? = null
    private var editing = Editing.NONE

    /** 时间面板还开着时返回在改的一端，供设置页保存。 */
    val editingEnd: Editing get() = if (timePicker?.isOpen == true) editing else Editing.NONE

    override fun hasContent(): Boolean = spec != null

    override fun onCreateSheetView(inflater: LayoutInflater, container: ViewGroup): View {
        val binding = SheetNightDimmingBinding.inflate(inflater, container, false)
        this.binding = binding
        val spec = spec ?: return binding.root
        ViewCompat.setAccessibilityHeading(binding.tvDimmingTitle, true)
        binding.rowDimmingStart.setOnClickListener { pickTime(isStart = true) }
        binding.rowDimmingEnd.setOnClickListener { pickTime(isStart = false) }
        NightDimmingSetting.PRESETS.forEach { (start, end) ->
            val chip = inflater.inflate(R.layout.item_settings_preset_chip, binding.chipDimmingPresets, false) as Chip
            chip.text = presetLabel(start, end)
            chip.tag = start to end
            chip.setOnClickListener { apply(start, end) }
            binding.chipDimmingPresets.addView(chip)
        }
        render(spec)
        if (spec.reopenEditing != Editing.NONE) {
            val reopen = spec.reopenEditing
            spec.reopenEditing = Editing.NONE
            binding.root.post { if (isAdded) pickTime(isStart = reopen == Editing.START) }
        }
        return binding.root
    }

    override fun onDestroyView() {
        timePicker?.dismiss()
        timePicker = null
        binding = null
        super.onDestroyView()
    }

    private fun pickTime(isStart: Boolean) {
        val spec = spec ?: return
        val context = context ?: return
        val minutes = if (isStart) spec.startMinutes else spec.endMinutes
        val zone = ZoneId.systemDefault()
        // 只选时间：用今天的日期承载时分，确认后只取时、分。
        val initial = LocalDate.now(zone).atTime(LocalTime.of(minutes / 60, minutes % 60)).atZone(zone).toInstant().toEpochMilli()
        timePicker?.dismiss()
        editing = if (isStart) Editing.START else Editing.END
        timePicker = BabyCareDateTimeSheet.show(
            context = context,
            title = getString(if (isStart) R.string.night_dimming_start else R.string.night_dimming_end),
            initialTime = initial,
            mode = DateTimeMode.TIME,
            onConfirm = { millis ->
                val time = java.time.Instant.ofEpochMilli(millis).atZone(zone).toLocalTime()
                val picked = time.hour * 60 + time.minute
                if (isStart) apply(picked, spec.endMinutes) else apply(spec.startMinutes, picked)
            }
        )
    }

    private fun apply(start: Int, end: Int) {
        val spec = spec ?: return
        spec.startMinutes = start
        spec.endMinutes = end
        spec.onChanged(start, end)
        render(spec)
    }

    private fun render(spec: Spec) {
        val binding = binding ?: return
        binding.rowDimmingStart.value = spec.formatMinutes(spec.startMinutes)
        binding.rowDimmingEnd.value = spec.formatMinutes(spec.endMinutes)
        val group = binding.chipDimmingPresets
        for (index in 0 until group.childCount) {
            val chip = group.getChildAt(index) as? Chip ?: continue
            val (start, end) = chip.tag as Pair<*, *>
            // 全天只看起止是否相同，不要求都是 0 点。
            chip.isChecked = if (start == end) spec.startMinutes == spec.endMinutes
                else start == spec.startMinutes && end == spec.endMinutes
        }
    }

    private fun presetLabel(start: Int, end: Int): String {
        val spec = spec ?: return ""
        return if (start == end) getString(R.string.night_dimming_all_day)
        else getString(com.zero.common.R.string.time_range_format, spec.formatMinutes(start), spec.formatMinutes(end))
    }

    companion object {
        fun show(
            context: Context,
            startMinutes: Int,
            endMinutes: Int,
            formatMinutes: (Int) -> String,
            onChanged: (start: Int, end: Int) -> Unit,
            reopenEditing: Editing = Editing.NONE
        ): NightDimmingSheet {
            val sheet = NightDimmingSheet()
            sheet.spec = Spec(startMinutes, endMinutes, formatMinutes, onChanged, reopenEditing)
            sheet.showIn(context)
            return sheet
        }
    }
}
