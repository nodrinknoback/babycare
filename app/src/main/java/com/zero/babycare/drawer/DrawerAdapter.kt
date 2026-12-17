package com.zero.babycare.drawer

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.recyclerview.widget.RecyclerView
import com.chad.library.adapter4.BaseMultiItemAdapter
import com.zero.babycare.R
import com.zero.babycare.databinding.ItemDrawerAddBabyBinding
import com.zero.babycare.databinding.ItemDrawerBabyBinding
import com.zero.babycare.databinding.ItemDrawerFooterBinding
import com.zero.components.widget.ListRowView

/**
 * 抽屉分组列表的适配器：组标题、宝宝行、「添加宝宝」、入口行和底部说明。
 * 只绑定 [DrawerItem]，点击转给 MainActivity 处理（切换宝宝、进资料页、导航）。
 */
internal class DrawerAdapter(
    private val onBabyClick: (DrawerItem.Baby) -> Unit,
    private val onEditBaby: (DrawerItem.Baby) -> Unit,
    private val onAddBaby: () -> Unit,
    private val onDestination: (DrawerDestination) -> Unit,
    /** 抽屉常驻：入口是同级视图之间切换，不画箭头 */
    private val permanent: Boolean = false
) : BaseMultiItemAdapter<DrawerItem>() {

    private class BabyHolder(val binding: ItemDrawerBabyBinding) : RecyclerView.ViewHolder(binding.root)
    private class SimpleHolder(view: View) : RecyclerView.ViewHolder(view)

    init {
        addItemType(TYPE_TITLE, object : OnMultiItemAdapterListener<DrawerItem, SimpleHolder> {
            override fun onCreate(context: Context, parent: ViewGroup, viewType: Int) = SimpleHolder(
                TextView(context, null, 0, com.zero.common.R.style.Widget_BabyCare_GroupTitle).apply {
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    ViewCompat.setAccessibilityHeading(this, true)
                }
            )

            override fun onBind(holder: SimpleHolder, position: Int, item: DrawerItem?) {
                (holder.itemView as TextView).setText((item as DrawerItem.GroupTitle).textRes)
            }
        })
        addItemType(TYPE_BABY, object : OnMultiItemAdapterListener<DrawerItem, BabyHolder> {
            override fun onCreate(context: Context, parent: ViewGroup, viewType: Int) =
                BabyHolder(ItemDrawerBabyBinding.inflate(LayoutInflater.from(context), parent, false))

            override fun onBind(holder: BabyHolder, position: Int, item: DrawerItem?) =
                bindBaby(holder.binding, item as DrawerItem.Baby)
        })
        addItemType(TYPE_ADD_BABY, object : OnMultiItemAdapterListener<DrawerItem, SimpleHolder> {
            override fun onCreate(context: Context, parent: ViewGroup, viewType: Int) = SimpleHolder(
                ItemDrawerAddBabyBinding.inflate(LayoutInflater.from(context), parent, false).root
            )

            override fun onBind(holder: SimpleHolder, position: Int, item: DrawerItem?) {
                holder.itemView.setOnClickListener { onAddBaby() }
            }
        })
        addItemType(TYPE_DESTINATION, object : OnMultiItemAdapterListener<DrawerItem, SimpleHolder> {
            override fun onCreate(context: Context, parent: ViewGroup, viewType: Int) = SimpleHolder(
                ListRowView(context).apply {
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                }
            )

            override fun onBind(holder: SimpleHolder, position: Int, item: DrawerItem?) {
                val row = item as DrawerItem.Destination
                (holder.itemView as ListRowView).apply {
                    setIcon(row.destination.iconRes)
                    title = context.getString(row.destination.titleRes)
                    isCurrent = row.isCurrent
                    // 当前所在的入口不再给箭头：点它只是收起抽屉。常驻侧栏里是同级切换，都不给。
                    accessory = if (row.isCurrent || permanent) ListRowView.Accessory.NONE else ListRowView.Accessory.CHEVRON
                    setOnClickListener { onDestination(row.destination) }
                }
            }
        })
        addItemType(TYPE_FOOTER, object : OnMultiItemAdapterListener<DrawerItem, SimpleHolder> {
            override fun onCreate(context: Context, parent: ViewGroup, viewType: Int) = SimpleHolder(
                ItemDrawerFooterBinding.inflate(LayoutInflater.from(context), parent, false).root
            )

            override fun onBind(holder: SimpleHolder, position: Int, item: DrawerItem?) = Unit
        })
        onItemViewType { position, list ->
            when (list[position]) {
                is DrawerItem.GroupTitle -> TYPE_TITLE
                is DrawerItem.Baby -> TYPE_BABY
                DrawerItem.AddBaby -> TYPE_ADD_BABY
                is DrawerItem.Destination -> TYPE_DESTINATION
                DrawerItem.Footer -> TYPE_FOOTER
            }
        }
    }

    private fun bindBaby(binding: ItemDrawerBabyBinding, baby: DrawerItem.Baby) {
        val context = binding.root.context
        val ageText = baby.age.format(context)
        binding.avatar.setName(baby.name)
        binding.avatar.setCircleColor(ContextCompat.getColor(context, baby.avatarColor.brandColorRes))
        binding.tvName.text = baby.name
        binding.tvAge.text = ageText
        binding.ivCurrent.visibility = if (baby.isCurrent) View.VISIBLE else View.GONE
        binding.tvTiming.visibility = if (baby.isTiming) View.VISIBLE else View.GONE
        binding.root.setOnClickListener { onBabyClick(baby) }
        binding.btnEdit.contentDescription = context.getString(R.string.drawer_edit_baby_format, baby.name)
        binding.btnEdit.setOnClickListener { onEditBaby(baby) }
        // 读屏把整行读成一句：名字、月龄，再加「当前宝宝」或「计时中」；铅笔按钮单独可聚焦。
        val state = when {
            baby.isCurrent -> context.getString(com.zero.common.R.string.current_baby)
            baby.isTiming -> context.getString(com.zero.common.R.string.status_timing)
            else -> null
        }
        binding.root.contentDescription = listOfNotNull(baby.name, ageText, state).reduce { acc, part ->
            context.getString(com.zero.common.R.string.accessibility_pair_format, acc, part)
        }
        ViewCompat.setAccessibilityDelegate(binding.root, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.Button::class.java.name
                info.isSelected = baby.isCurrent
            }
        })
    }

    private companion object {
        const val TYPE_TITLE = 0
        const val TYPE_BABY = 1
        const val TYPE_ADD_BABY = 2
        const val TYPE_DESTINATION = 3
        const val TYPE_FOOTER = 4
    }
}
