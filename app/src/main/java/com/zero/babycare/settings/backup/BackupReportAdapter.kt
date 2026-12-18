package com.zero.babycare.settings.backup

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.recyclerview.widget.RecyclerView
import com.chad.library.adapter4.BaseQuickAdapter
import com.zero.babycare.databinding.ItemBackupReportBinding

/**
 * 导入报告列表：每行写导入时间，点开看详情；长按删除，读屏另有「删除」动作（长按对读屏用户不可见）。
 */
class BackupReportAdapter(
    private val onItemClick: (BackupReportItem) -> Unit,
    private val onItemDelete: (BackupReportItem) -> Unit
) : BaseQuickAdapter<BackupReportItem, BackupReportAdapter.VH>() {

    inner class VH(
        parent: ViewGroup,
        val binding: ItemBackupReportBinding = ItemBackupReportBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
    ) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(context: Context, parent: ViewGroup, viewType: Int): VH = VH(parent)

    override fun onBindViewHolder(holder: VH, position: Int, item: BackupReportItem?) {
        if (item == null) return
        val row = holder.binding.rowReport
        row.title = BackupTimeText.format(row.context, item.lastModified)
        row.setOnClickListener { onItemClick(item) }
        row.setOnLongClickListener {
            onItemDelete(item)
            true
        }
        // 只替换长按动作标签为「删除」，TalkBack 动作菜单与播报各只出现一次「删除」。
        ViewCompat.replaceAccessibilityAction(
            row, AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_LONG_CLICK,
            row.context.getString(com.zero.common.R.string.action_delete), null
        )
    }
}
