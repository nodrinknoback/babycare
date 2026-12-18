package com.zero.babycare.home

import android.content.Context
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.os.bundleOf
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.updateLayoutParams
import com.zero.babycare.databinding.SheetDiaperQuickBinding
import com.zero.babycare.home.record.RecordTimeText
import com.zero.babycare.home.record.event.EventSubtype
import com.zero.babydata.entity.EventType
import com.zero.common.ext.setOnGuardedClickListener
import com.zero.common.util.DateUtils
import com.zero.components.dialog.BabyCareDateTimeSheet
import com.zero.components.dialog.BabyCareDialogHandle
import com.zero.components.dialog.BabyCareSheet
import com.zero.components.dialog.DateTimeMode
import com.zero.components.motion.BabyCareHaptics
import com.zero.components.motion.BabyCareMotion
import com.zero.components.widget.CategoryIconView
import com.zero.common.R as CommonR
import com.zero.components.R as ComponentsR

/**
 * 一键尿布面板（首页尿布行的「+」或点行打开）。
 *
 * - 小便 / 大便 / 混合 / 干净四个大按钮，点一下即保存并收起面板，首页出现「已记录 小便 · 撤销」。
 * - 右上「现在 ›」改发生时间；长按某个按钮改为打开完整记录页，补充颜色、性状和量。
 * - 选好的时间、时间滚轮是否开着由 [state] 交给页面的 DialogRestorer，旋转后原样回来。
 */
class DiaperQuickSheet : BabyCareSheet() {

    private class Spec(
        var time: Long?,
        val lastTimes: Map<Int, Long>,
        val onRecord: (type: Int, time: Long?) -> Unit,
        val onDetails: (type: Int, time: Long?) -> Unit
    )

    private var spec: Spec? = null
    private var timePicker: BabyCareDialogHandle? = null
    private var reopenPicker = false
    private var binding: SheetDiaperQuickBinding? = null

    override val groupedSurface: Boolean get() = true

    override fun hasContent(): Boolean = spec != null

    override fun onCreateSheetView(inflater: LayoutInflater, container: ViewGroup): View {
        val binding = SheetDiaperQuickBinding.inflate(inflater, container, false)
        this.binding = binding
        val spec = requireNotNull(spec)
        ViewCompat.setAccessibilityHeading(binding.tvDiaperTitle, true)
        ViewCompat.setAccessibilityPaneTitle(binding.root, getString(CommonR.string.diaper))
        renderTime()
        binding.btnDiaperTime.setOnClickListener { openTimePicker() }
        buildTiles(binding.diaperTiles, spec)
        if (reopenPicker) {
            reopenPicker = false
            binding.root.post { if (isOpen) openTimePicker() }
        }
        return binding.root
    }

    /** 四个按钮排成 2 × 2（方案概念稿）：按钮够大、「上次 11分钟前」不会在词中间折行。 */
    private fun buildTiles(container: LinearLayout, spec: Spec) {
        val gap = resources.getDimensionPixelSize(CommonR.dimen.content_gap_medium)
        val anyHint = DIAPER_TYPES.any { spec.lastTimes[it] != null }
        DIAPER_TYPES.chunked(COLUMNS).forEachIndexed { rowIndex, types ->
            val row = LinearLayout(container.context).apply { orientation = LinearLayout.HORIZONTAL }
            container.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT).apply { if (rowIndex > 0) topMargin = gap })
            types.forEachIndexed { column, type ->
                val tile = createTile(row, type, spec, alignToTop = anyHint)
                row.addView(tile)
                // 同一行等高：没有「上次」的按钮（从没记过）不比旁边矮一截。
                tile.updateLayoutParams<LinearLayout.LayoutParams> {
                    height = LinearLayout.LayoutParams.MATCH_PARENT
                    if (column > 0) marginStart = gap
                }
            }
        }
    }

    private fun createTile(parent: ViewGroup, type: Int, spec: Spec, alignToTop: Boolean): View {
        val context = parent.context
        val subtype = requireNotNull(EventSubtype.fromType(type))
        val tile = LayoutInflater.from(context).inflate(ComponentsR.layout.item_babycare_action_tile, parent, false)
        // 有任一格显示「上次」时四格统一顶部对齐并保留副文占位，避免无副文的「干净」图标基线偏低。
        if (alignToTop && tile is LinearLayout) {
            tile.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        }
        val label = getString(if (type == EventType.DIAPER_DRY) CommonR.string.diaper_quick_dry else subtype.nameResId)
        tile.findViewById<TextView>(ComponentsR.id.action_label).text = label
        val hint = spec.lastTimes[type]?.let {
            getString(CommonR.string.diaper_last_format, DateUtils.getTimeDifference(context, it))
        }
        tile.findViewById<TextView>(ComponentsR.id.action_hint).apply {
            if (hint != null) {
                text = hint
                visibility = View.VISIBLE
            } else if (alignToTop) {
                text = "\u00A0"
                visibility = View.INVISIBLE
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            } else {
                text = null
                visibility = View.GONE
            }
        }
        tile.findViewById<CategoryIconView>(ComponentsR.id.action_icon).apply {
            visibility = View.VISIBLE
            bind(CategoryIconView.Tone.DIAPER, subtype.glyphResId)
        }
        tile.contentDescription = hint?.let { getString(CommonR.string.accessibility_pair_format, label, it) } ?: label
        val detailsLabel = getString(CommonR.string.diaper_add_details)
        ViewCompat.setAccessibilityDelegate(tile, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        })
        // 长按的读屏动作写成「补充详情」，TalkBack 用户不必猜长按做什么。
        ViewCompat.replaceAccessibilityAction(tile, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
            detailsLabel, null)
        BabyCareMotion.attachPressFeedback(tile)
        tile.setOnGuardedClickListener {
            BabyCareHaptics.perform(tile, BabyCareHaptics.Moment.CONFIRM)
            // 先关面板再保存：保存后的胶囊提示出现在首页，不会被面板挡住。
            val time = spec.time
            dismiss()
            spec.onRecord(type, time)
        }
        tile.setOnLongClickListener {
            BabyCareHaptics.perform(tile, BabyCareHaptics.Moment.LONG_PRESS)
            val time = spec.time
            dismiss()
            spec.onDetails(type, time)
            true
        }
        return tile
    }

    private fun renderTime() {
        val binding = binding ?: return
        val time = spec?.time
        binding.btnDiaperTime.text = if (time == null) getString(CommonR.string.time_chip_now)
            else RecordTimeText.dayTime(requireContext(), time)
        binding.btnDiaperTime.contentDescription = getString(CommonR.string.accessibility_pair_format,
            getString(CommonR.string.record_time_label), binding.btnDiaperTime.text)
    }

    private fun openTimePicker() {
        val spec = spec ?: return
        val now = System.currentTimeMillis()
        timePicker?.dismiss()
        timePicker = BabyCareDateTimeSheet.show(
            context = requireContext(),
            title = getString(CommonR.string.select_time),
            initialTime = spec.time ?: now,
            mode = DateTimeMode.DAY_CHIP_TIME,
            maxTime = now,
            onConfirm = { picked ->
                spec.time = picked
                renderTime()
            }
        )
    }

    /** 交给 DialogRestorer 保存：选好的时间（空表示「现在」）、时间滚轮是否开着。 */
    fun state(): Bundle = bundleOf(
        ARG_TIME to (spec?.time ?: 0L),
        ARG_PICKING to (timePicker?.isOpen == true)
    )

    override fun onDestroyView() {
        binding = null
        super.onDestroyView()
    }

    override fun onDismiss(dialog: android.content.DialogInterface) {
        timePicker?.dismiss()
        timePicker = null
        super.onDismiss(dialog)
    }

    companion object {
        private const val ARG_TIME = "diaper_time"
        private const val ARG_PICKING = "diaper_picking"
        private const val COLUMNS = 2
        private val DIAPER_TYPES = listOf(EventType.DIAPER_WET, EventType.DIAPER_DIRTY,
            EventType.DIAPER_MIXED, EventType.DIAPER_DRY)

        /**
         * @param state 上次 [state] 保存的内容；首次打开传 null
         * @param lastTimes 四种尿布各自上次的时间，按钮下写「上次 2小时前」
         */
        fun show(
            context: Context,
            state: Bundle?,
            lastTimes: Map<Int, Long>,
            onRecord: (type: Int, time: Long?) -> Unit,
            onDetails: (type: Int, time: Long?) -> Unit
        ): DiaperQuickSheet {
            val sheet = DiaperQuickSheet()
            sheet.spec = Spec(state?.getLong(ARG_TIME)?.takeIf { it > 0L }, lastTimes, onRecord, onDetails)
            sheet.reopenPicker = state?.getBoolean(ARG_PICKING) == true
            sheet.showIn(context)
            return sheet
        }
    }
}
