package com.zero.babycare.statistics.adapter

import android.content.Context
import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.chad.library.adapter4.BaseQuickAdapter
import com.zero.babycare.databinding.ItemTimelineRowBinding
import com.zero.babycare.statistics.model.TimelineUiItem
import com.zero.common.R as CommonR
import java.util.Calendar
import kotlin.math.ceil

/**
 * 统计页时间线：一行一条记录，点按编辑，长按弹出「编辑 / 删除」。
 * 长按对读屏用户不可见，所以另外注册「编辑」「删除」两个无障碍动作。
 */
class TimelineAdapter(
    private val onEdit: (TimelineUiItem) -> Unit,
    private val onLongPress: (View, TimelineUiItem) -> Unit,
    private val onDelete: (TimelineUiItem) -> Unit
) : BaseQuickAdapter<TimelineUiItem, TimelineAdapter.VH>(DIFF) {

    inner class VH(
        parent: ViewGroup,
        val binding: ItemTimelineRowBinding = ItemTimelineRowBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
    ) : RecyclerView.ViewHolder(binding.root) {
        /** 复用时先移除旧的读屏动作，避免同一行累积多个「删除」。 */
        var actionIds: List<Int> = emptyList()
    }

    /** 时间列的最小宽度：按当前钟点格式里最宽的「22:58」量一次，12 小时制的「10:58 PM」也能让各行图标对齐。 */
    private var timeColumnWidth = 0

    override fun onCreateViewHolder(context: Context, parent: ViewGroup, viewType: Int): VH = VH(parent).also { holder ->
        val time = holder.binding.tvTime
        if (timeColumnWidth == 0) {
            val sample = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 22)
                set(Calendar.MINUTE, 58)
            }.time
            val text = DateFormat.getTimeFormat(context).format(sample)
            timeColumnWidth = maxOf(time.minWidth, ceil(time.paint.measureText(text)).toInt())
        }
        time.minWidth = timeColumnWidth
    }

    override fun onBindViewHolder(holder: VH, position: Int, item: TimelineUiItem?) {
        if (item == null) return
        val binding = holder.binding
        val context = binding.root.context
        binding.tvTime.text = item.timeText
        binding.ivCategory.bind(item.tone, item.glyphResId)
        binding.tvTitle.text = item.titleText
        binding.tvDetail.text = item.detailText
        binding.tvDetail.visibility = if (item.detailText.isBlank()) View.GONE else View.VISIBLE
        binding.tvNote.text = item.noteText
        binding.tvNote.visibility = if (item.noteText.isNullOrBlank()) View.GONE else View.VISIBLE

        val row = binding.root
        row.setOnClickListener { onEdit(item) }
        row.setOnLongClickListener {
            onLongPress(it, item)
            true
        }
        holder.actionIds.forEach { ViewCompat.removeAccessibilityAction(row, it) }
        holder.actionIds = listOf(
            ViewCompat.addAccessibilityAction(row, context.getString(CommonR.string.edit)) { _, _ ->
                onEdit(item)
                true
            },
            ViewCompat.addAccessibilityAction(row, context.getString(CommonR.string.action_delete)) { _, _ ->
                onDelete(item)
                true
            }
        )
        // 点按在读屏里读作「编辑」，而不是笼统的「激活」
        ViewCompat.replaceAccessibilityAction(
            row, AccessibilityActionCompat.ACTION_CLICK, context.getString(CommonR.string.edit), null
        )
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<TimelineUiItem>() {
            override fun areItemsTheSame(oldItem: TimelineUiItem, newItem: TimelineUiItem) = oldItem.stableId == newItem.stableId
            override fun areContentsTheSame(oldItem: TimelineUiItem, newItem: TimelineUiItem) = oldItem == newItem
        }
    }
}
