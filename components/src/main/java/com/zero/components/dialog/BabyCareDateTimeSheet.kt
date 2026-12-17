package com.zero.components.dialog

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.ViewCompat
import com.zero.components.R

/** 日期时间面板显示哪些滚轮列。 */
enum class DateTimeMode {
    DATE,
    TIME,
    TIME_SECOND,
    MONTH_DAY_TIME,
    MONTH_DAY_TIME_SECOND,
    DATE_TIME,
    DATE_TIME_SECOND
}

/**
 * 日期时间面板：顶部「取消 / 确定」，下方是 [DateTimeWheelPicker] 滚轮。
 *
 * minTime / maxTime 只限制可选范围；跨天解释等业务规则由调用方负责。
 * 手指在滚轮上时面板不跟着下拉，只有抓手和标题行能拖动关闭。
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
        val onCancel: (() -> Unit)?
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
        view.findViewById<TextView>(R.id.tv_cancel).setOnClickListener {
            spec.onCancel?.invoke()
            dismiss()
        }
        view.findViewById<TextView>(R.id.tv_confirm).setOnClickListener {
            spec.onConfirm(wheel.selectedTime())
            dismiss()
        }
    }

    override fun onDestroyView() {
        picker?.release()
        picker = null
        super.onDestroyView()
    }

    companion object {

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
            onCancel: (() -> Unit)? = null
        ): BabyCareDialogHandle {
            val sheet = BabyCareDateTimeSheet()
            sheet.spec = Spec(title, mode, initialTime, minTime, maxTime, yearRange, onConfirm, onCancel)
            sheet.showIn(context)
            return sheet
        }
    }
}
