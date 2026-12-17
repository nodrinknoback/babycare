package com.zero.babycare.growth.adapter

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.chad.library.adapter4.BaseQuickAdapter
import com.zero.babycare.databinding.ItemGrowthRecordBinding
import com.zero.babycare.growth.model.GrowthRowUiModel
import com.zero.common.R as CommonR

/**
 * 成长页测量列表：一行一次测量，点按在小表单里修改，长按弹出「编辑 / 删除」。
 * 长按对读屏用户不可见，所以另外注册「编辑」「删除」两个无障碍动作；整行读成一句。
 */
class GrowthRecordAdapter(
    private val onEdit: (GrowthRowUiModel) -> Unit,
    private val onLongPress: (View, GrowthRowUiModel) -> Unit,
    private val onDelete: (GrowthRowUiModel) -> Unit
) : BaseQuickAdapter<GrowthRowUiModel, GrowthRecordAdapter.VH>(DIFF) {

    inner class VH(
        parent: ViewGroup,
        val binding: ItemGrowthRecordBinding = ItemGrowthRecordBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
    ) : RecyclerView.ViewHolder(binding.root) {
        /** 复用时先移除旧的读屏动作，避免同一行累积多个「删除」。 */
        var actionIds: List<Int> = emptyList()
    }

    override fun onCreateViewHolder(context: Context, parent: ViewGroup, viewType: Int): VH = VH(parent)

    override fun onBindViewHolder(holder: VH, position: Int, item: GrowthRowUiModel?) {
        if (item == null) return
        val binding = holder.binding
        val context = binding.root.context
        binding.tvDate.text = item.dateText
        binding.tvAge.text = item.ageText
        binding.tvAge.visibility = if (item.ageText.isNullOrBlank()) View.GONE else View.VISIBLE
        binding.tvValue.text = item.valueText
        binding.tvDetail.text = item.detailText
        binding.tvDetail.visibility = if (item.detailText.isNullOrBlank()) View.GONE else View.VISIBLE

        val row = binding.root
        row.contentDescription = item.accessibilityText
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
        val DIFF = object : DiffUtil.ItemCallback<GrowthRowUiModel>() {
            override fun areItemsTheSame(oldItem: GrowthRowUiModel, newItem: GrowthRowUiModel) = oldItem.recordId == newItem.recordId
            override fun areContentsTheSame(oldItem: GrowthRowUiModel, newItem: GrowthRowUiModel) = oldItem == newItem
        }
    }
}
