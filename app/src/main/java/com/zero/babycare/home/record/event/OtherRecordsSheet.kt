package com.zero.babycare.home.record.event

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Space
import androidx.core.os.bundleOf
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.zero.babycare.R
import com.zero.babycare.databinding.ItemOtherRecordBinding
import com.zero.babycare.databinding.ItemOtherRecordsGroupBinding
import com.zero.babycare.databinding.SheetOtherRecordsBinding
import com.zero.babycare.home.record.RecordTimeText
import com.zero.common.ext.setOnGuardedClickListener
import com.zero.components.dialog.BabyCareSheet
import com.zero.components.motion.BabyCareMotion
import com.zero.common.R as CommonR

/**
 * 「其他记录」分层面板（首页「其他记录」行）：「常用」4 项横排，下面是健康、成长、里程碑、护理、活动、其他 6 组，
 * 每组 4 列浅底圆形图标。先停半屏，上拉到全高。
 *
 * 常用顺序和里程碑达成日期在打开前由 [OtherRecordsController] 算好放进 [Data]，面板开着时不再变；
 * 旋转后页面的 DialogRestorer 带着同一份 [Data] 重新弹出，图标不跳位。点一项先关面板，再由页面打开小表单或计时页。
 */
class OtherRecordsSheet : BabyCareSheet() {

    /** @param milestoneDates 记过的里程碑类型 → 第一次达成的时间，面板上写在名称下面 */
    data class Data(val frequent: List<Int>, val milestoneDates: Map<Int, Long>) {

        fun toBundle(): Bundle = bundleOf(
            ARG_FREQUENT to frequent.toIntArray(),
            ARG_MILESTONE_TYPES to milestoneDates.keys.toIntArray(),
            ARG_MILESTONE_DATES to milestoneDates.values.toLongArray()
        )

        companion object {
            fun from(bundle: Bundle?): Data? {
                val frequent = bundle?.getIntArray(ARG_FREQUENT) ?: return null
                val types = bundle.getIntArray(ARG_MILESTONE_TYPES) ?: IntArray(0)
                val dates = bundle.getLongArray(ARG_MILESTONE_DATES) ?: LongArray(0)
                return Data(frequent.toList(), types.zip(dates.toList()).toMap())
            }
        }
    }

    private var data: Data? = null
    private var onPick: ((Int) -> Unit)? = null

    override val detent: Detent get() = Detent.LARGE

    override val groupedSurface: Boolean get() = true

    /** 半展略抬高到 58%，让「常用」和整组「健康（含症状）」完整落在导航栏上方，下一组标题自然露头提示可上拉。 */
    override val halfExpandedRatio: Float get() = 0.58f

    override fun hasContent(): Boolean = data != null && onPick != null

    override fun onCreateSheetView(inflater: LayoutInflater, container: ViewGroup): View {
        val data = requireNotNull(data)
        val binding = SheetOtherRecordsBinding.inflate(inflater, container, false)
        ViewCompat.setAccessibilityHeading(binding.tvOtherTitle, true)
        ViewCompat.setAccessibilityPaneTitle(binding.root, getString(R.string.dashboard_other_records))
        addGroup(inflater, binding.otherGroups, getString(CommonR.string.other_records_frequent), data.frequent, data)
        OtherRecordsCatalog.GROUPS.forEach { category ->
            addGroup(inflater, binding.otherGroups, getString(category.nameResId),
                EventSubtype.getSubtypes(category).map { it.type }, data)
        }
        return binding.root
    }

    /** 一组：组标题 + 4 个一行的网格，最后一行不满 4 个时用空位补齐，列对得上。 */
    private fun addGroup(inflater: LayoutInflater, container: LinearLayout, title: String, types: List<Int>, data: Data) {
        val group = ItemOtherRecordsGroupBinding.inflate(inflater, container, false)
        group.tvGroupTitle.text = title
        ViewCompat.setAccessibilityHeading(group.tvGroupTitle, true)
        types.chunked(COLUMNS).forEach { rowTypes ->
            val row = LinearLayout(container.context).apply { orientation = LinearLayout.HORIZONTAL }
            rowTypes.forEach { type -> EventSubtype.fromType(type)?.let { row.addView(createItem(inflater, row, it, data)) } }
            repeat(COLUMNS - rowTypes.size) {
                row.addView(Space(container.context), LinearLayout.LayoutParams(0, 0, 1f))
            }
            group.groupGrid.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        container.addView(group.root)
    }

    private fun createItem(inflater: LayoutInflater, parent: ViewGroup, subtype: EventSubtype, data: Data): View {
        val item = ItemOtherRecordBinding.inflate(inflater, parent, false)
        val name = getString(subtype.nameResId)
        item.ivOtherIcon.bind(subtype.category.tone, subtype.glyphResId)
        item.tvOtherName.text = name
        val date = data.milestoneDates[subtype.type]?.let { RecordTimeText.day(requireContext(), it) }
        item.tvOtherDate.text = date
        item.tvOtherDate.visibility = if (date == null) View.GONE else View.VISIBLE
        item.root.contentDescription = date?.let { getString(CommonR.string.accessibility_pair_format, name, it) } ?: name
        ViewCompat.setAccessibilityDelegate(item.root, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        })
        BabyCareMotion.attachPressFeedback(item.root)
        item.root.setOnGuardedClickListener {
            val pick = onPick ?: return@setOnGuardedClickListener
            dismiss()
            pick(subtype.type)
        }
        return item.root
    }

    /** 交给 DialogRestorer：同一份排序与日期，重建后图标位置不变。 */
    fun state(): Bundle? = data?.toBundle()

    companion object {
        private const val COLUMNS = 4
        private const val ARG_FREQUENT = "other_frequent"
        private const val ARG_MILESTONE_TYPES = "other_milestone_types"
        private const val ARG_MILESTONE_DATES = "other_milestone_dates"

        fun show(context: Context, data: Data, onPick: (type: Int) -> Unit): OtherRecordsSheet {
            val sheet = OtherRecordsSheet()
            sheet.data = data
            sheet.onPick = onPick
            sheet.showIn(context)
            return sheet
        }
    }
}
