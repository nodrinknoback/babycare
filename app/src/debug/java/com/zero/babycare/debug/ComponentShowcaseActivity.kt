package com.zero.babycare.debug

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.AttrRes
import androidx.annotation.StyleRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.chad.library.adapter4.BaseMultiItemAdapter
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.zero.babycare.R
import com.zero.babycare.databinding.ActivityComponentShowcaseBinding
import com.zero.babycare.databinding.ItemDashboardRecordRowBinding
import com.zero.babycare.databinding.ItemDrawerBabyBinding
import com.zero.common.ext.getThemeColor
import com.zero.common.theme.ThemeManager
import com.zero.components.base.BaseActivity
import com.zero.components.base.applyNavigationBarPadding
import com.zero.components.dialog.BabyCareAlertDialog
import com.zero.components.dialog.BabyCareChoiceSheet
import com.zero.components.dialog.BabyCareDateTimeSheet
import com.zero.components.dialog.ChoiceOption
import com.zero.components.dialog.DateTimeMode
import com.zero.components.widget.BabyCareSnackbar
import com.zero.components.widget.CategoryIconView
import com.zero.components.widget.FormRowView
import com.zero.components.widget.GroupedInsetDecoration
import com.zero.components.widget.ListRowView
import com.zero.components.widget.StatusBannerView
import com.zero.components.widget.TimerRingView
import com.zero.common.R as CommonR

/**
 * Debug 组件展示页：P1 验收用，正式包不包含（只在 app/src/debug 下）。
 *
 * 主题色与深浅色由 Intent 参数决定，方便 adb 直接打开指定组合截图：
 * `adb shell am start -n com.zero.babycare/.debug.ComponentShowcaseActivity --es overlay sage --es night dark`
 * 页面顶部的两个分段控件改的也是这两个参数，改完重建页面。
 * 开发者标签直接写在代码里，不进多语言表。
 */
@SuppressLint("SetTextI18n")
class ComponentShowcaseActivity : BaseActivity<ActivityComponentShowcaseBinding>() {

    private val overlays = listOf(
        Overlay("ocean", "海蓝", CommonR.style.ThemeOverlay_BabyCare_Ocean),
        Overlay("rose", "玫瑰", CommonR.style.ThemeOverlay_BabyCare_Rose),
        Overlay("sage", "鼠尾草", CommonR.style.ThemeOverlay_BabyCare_Sage),
        Overlay("graphite", "石墨", CommonR.style.ThemeOverlay_BabyCare_Graphite)
    )

    private data class Overlay(val key: String, val label: String, @StyleRes val styleRes: Int)

    /** 分组列表的一行：标题行不画卡片，同组的行画在同一张圆角卡片上。 */
    private sealed class Row(val group: String?) {
        class Title(val text: String) : Row(null)
        class Form(group: String, val label: String, val value: String, val mode: FormRowView.Mode) : Row(group)
        class Record(
            val tone: CategoryIconView.Tone,
            val glyph: Int,
            val title: String,
            val since: String,
            val summary: String
        ) : Row("records")
        class ListItem(
            group: String,
            val title: String,
            val iconRes: Int? = null,
            val subtitle: String? = null,
            val value: String? = null,
            val accessory: ListRowView.Accessory = ListRowView.Accessory.NONE,
            val current: Boolean = false
        ) : Row(group)
        class Baby(val name: String, val age: String, val color: ThemeManager.ThemeColor, val current: Boolean, val timing: Boolean) : Row("babies")
    }

    override fun applyThemeIfNeeded() {
        // 先定深浅色再套主题：在 super.onCreate 之前设置，AppCompat 必要时自己重建一次。
        delegate.localNightMode = when (intent.getStringExtra(EXTRA_NIGHT)) {
            NIGHT_DARK -> AppCompatDelegate.MODE_NIGHT_YES
            NIGHT_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        setTheme(CommonR.style.AppTheme)
        theme.applyStyle(currentOverlay().styleRes, true)
    }

    override fun initView(savedInstanceState: Bundle?) {
        binding.toolbar.title = "组件展示"
        binding.toolbar.showBackButton { finish() }
        binding.toolbar.bindLargeTitle(binding.tvLargeTitle, binding.scroll)
        binding.content.applyNavigationBarPadding()

        bindThemeSwitchers()
        bindSamples()
        bindTypeScale()
        bindColors()
        bindGroupedList()
        bindCategories()
        bindIcons()
        bindTimers()
        bindPageState()
        bindOverlays()
    }

    override fun initData(savedInstanceState: Bundle?) = Unit

    private fun currentOverlay(): Overlay {
        val key = intent.getStringExtra(EXTRA_OVERLAY)
        return overlays.firstOrNull { it.key == key }
            ?: overlays.first { it.key == ThemeManager.getAppliedColor().storeValue }
    }

    private fun bindThemeSwitchers() {
        binding.segTheme.setSegments(overlays.map { it.label })
        binding.segTheme.setSelectedIndex(overlays.indexOf(currentOverlay()), animate = false)
        binding.segTheme.onSegmentSelected = { index ->
            intent.putExtra(EXTRA_OVERLAY, overlays[index].key)
            recreate()
        }
        val nightKeys = listOf(NIGHT_SYSTEM, NIGHT_LIGHT, NIGHT_DARK)
        binding.segNight.setSegments(listOf("跟随系统", "浅色", "深色"))
        binding.segNight.setSelectedIndex(
            nightKeys.indexOf(intent.getStringExtra(EXTRA_NIGHT) ?: NIGHT_SYSTEM).coerceAtLeast(0),
            animate = false
        )
        binding.segNight.onSegmentSelected = { index ->
            intent.putExtra(EXTRA_NIGHT, nightKeys[index])
            recreate()
        }
    }

    private fun bindSamples() {
        binding.segSample.setSegments(listOf("母乳", "奶瓶", "辅食"))
        binding.switchCard.background = cardBackground()
        listOf("全部", "喂养", "睡眠", "尿布", "健康", "成长", "里程碑").forEachIndexed { index, label ->
            binding.chipGroup.addView(Chip(this).apply {
                id = View.generateViewId()
                text = label
                isCheckable = true
                isChecked = index == 0
            })
        }
    }

    private fun bindTypeScale() {
        val styles = listOf(
            "LargeTitle" to CommonR.style.TextAppearance_BabyCare_LargeTitle,
            "Timer" to CommonR.style.TextAppearance_BabyCare_Timer,
            "Display1" to CommonR.style.TextAppearance_BabyCare_Display1,
            "Display2" to CommonR.style.TextAppearance_BabyCare_Display2,
            "Heading1" to CommonR.style.TextAppearance_BabyCare_Heading1,
            "Heading2" to CommonR.style.TextAppearance_BabyCare_Heading2,
            "Heading3" to CommonR.style.TextAppearance_BabyCare_Heading3,
            "Body1" to CommonR.style.TextAppearance_BabyCare_Body1,
            "Body2" to CommonR.style.TextAppearance_BabyCare_Body2,
            "Label" to CommonR.style.TextAppearance_BabyCare_Label,
            "Caption" to CommonR.style.TextAppearance_BabyCare_Caption,
            "Action" to CommonR.style.TextAppearance_BabyCare_Action,
            "ActionSecondary" to CommonR.style.TextAppearance_BabyCare_ActionSecondary
        )
        styles.forEach { (name, style) ->
            binding.typeContainer.addView(TextView(this).apply {
                setTextAppearance(style)
                text = if (name == "Timer") "1:08:20" else "$name 喂奶 12:30"
            })
        }
    }

    private fun bindColors() {
        val attrs = listOf(
            "Background" to CommonR.attr.colorBackground,
            "Surface" to CommonR.attr.colorSurface,
            "Fill" to CommonR.attr.colorFill,
            "Separator" to CommonR.attr.colorSeparator,
            "TextPrimary" to CommonR.attr.colorTextPrimary,
            "TextSecondary" to CommonR.attr.colorTextSecondary,
            "TextHint" to CommonR.attr.colorTextHint,
            "OnBrand" to CommonR.attr.colorOnBrand,
            "Brand" to CommonR.attr.colorBrand,
            "BrandFg" to CommonR.attr.colorBrandForeground,
            "BrandContainer" to CommonR.attr.colorBrandContainer,
            "BrandHighlight" to CommonR.attr.colorBrandHighlight,
            "Danger" to CommonR.attr.colorDanger,
            "Warning" to CommonR.attr.colorWarning
        )
        attrs.chunked(SWATCHES_PER_ROW).forEach { chunk ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEach { (name, attr) -> row.addView(swatch(name, attr), weightedParams()) }
            repeat(SWATCHES_PER_ROW - chunk.size) { row.addView(View(this), weightedParams()) }
            binding.colorContainer.addView(row)
        }
    }

    private fun swatch(name: String, @AttrRes attr: Int): View {
        val size = resources.getDimensionPixelSize(CommonR.dimen.category_icon_list)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, 0, 0, resources.getDimensionPixelSize(CommonR.dimen.content_gap_medium))
            addView(View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(getThemeColor(attr))
                    setStroke(1, getThemeColor(CommonR.attr.colorSeparator))
                }
            }, LinearLayout.LayoutParams(size, size))
            addView(TextView(context).apply {
                setTextAppearance(CommonR.style.TextAppearance_BabyCare_Caption)
                setTextColor(getThemeColor(CommonR.attr.colorTextSecondary))
                text = name
            })
        }
    }

    private fun bindGroupedList() {
        val rows = listOf(
            Row.Title("分组列表 · 表单行"),
            Row.Form("form", "宝宝名字", "", FormRowView.Mode.INPUT),
            Row.Form("form", "性别", "女孩", FormRowView.Mode.SELECT),
            Row.Form("form", "出生日期", "2026年3月8日", FormRowView.Mode.SELECT),
            Row.Title("列表行 · 头像 · 状态标签"),
            Row.Baby("Leo", "3个月12天", ThemeManager.ThemeColor.OCEAN, current = true, timing = false),
            Row.Baby("安安", "2岁1个月", ThemeManager.ThemeColor.ROSE, current = false, timing = true),
            Row.ListItem("nav", "今天", iconRes = CommonR.drawable.ic_sym_house, current = true),
            Row.ListItem("nav", "统计", iconRes = CommonR.drawable.ic_sym_chart_column, accessory = ListRowView.Accessory.CHEVRON),
            Row.ListItem("settings", "记录提醒", subtitle = "开启后可接收喂养与睡眠提醒", accessory = ListRowView.Accessory.TOGGLE),
            Row.ListItem("settings", "主题色", value = "跟随宝宝", accessory = ListRowView.Accessory.CHEVRON),
            Row.ListItem("settings", "海蓝", accessory = ListRowView.Accessory.CHECK),
            Row.Title("首页记录行"),
            Row.Record(CategoryIconView.Tone.FEEDING, CommonR.drawable.ic_cat_feeding, "喂养", "2小时前", "母乳 · 左侧 15分钟"),
            Row.Record(CategoryIconView.Tone.SLEEP, CommonR.drawable.ic_cat_sleep, "睡眠", "45分钟前", "睡了 1小时20分"),
            Row.Record(CategoryIconView.Tone.DIAPER, CommonR.drawable.ic_cat_diaper, "尿布", "30分钟前", "")
        )
        val adapter = object : BaseMultiItemAdapter<Row>(rows) {}
            .addItemType(TYPE_TITLE, object : BaseMultiItemAdapter.OnMultiItemAdapterListener<Row, RecyclerView.ViewHolder> {
                override fun onCreate(context: Context, parent: ViewGroup, viewType: Int) =
                    object : RecyclerView.ViewHolder(
                        TextView(context, null, 0, CommonR.style.Widget_BabyCare_GroupTitle).apply {
                            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        }
                    ) {}

                override fun onBind(holder: RecyclerView.ViewHolder, position: Int, item: Row?) {
                    (holder.itemView as TextView).text = (item as Row.Title).text
                }
            })
            .addItemType(TYPE_FORM, object : BaseMultiItemAdapter.OnMultiItemAdapterListener<Row, RecyclerView.ViewHolder> {
                override fun onCreate(context: Context, parent: ViewGroup, viewType: Int) =
                    object : RecyclerView.ViewHolder(
                        FormRowView(context).apply {
                            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        }
                    ) {}

                override fun onBind(holder: RecyclerView.ViewHolder, position: Int, item: Row?) {
                    val row = item as Row.Form
                    (holder.itemView as FormRowView).apply {
                        setMode(row.mode)
                        label = row.label
                        if (row.mode == FormRowView.Mode.INPUT) hint = "选填" else value = row.value
                        setOnClickListener(if (row.mode == FormRowView.Mode.SELECT) View.OnClickListener { showChoice() } else null)
                    }
                }
            })
            .addItemType(TYPE_RECORD, object : BaseMultiItemAdapter.OnMultiItemAdapterListener<Row, RecordHolder> {
                override fun onCreate(context: Context, parent: ViewGroup, viewType: Int) =
                    RecordHolder(ItemDashboardRecordRowBinding.inflate(LayoutInflater.from(context), parent, false))

                override fun onBind(holder: RecordHolder, position: Int, item: Row?) {
                    val row = item as Row.Record
                    holder.binding.ivRecordCategory.bind(row.tone, row.glyph)
                    holder.binding.tvRecordTitle.text = row.title
                    holder.binding.tvRecordSince.text = row.since
                    holder.binding.tvRecordSummary.text = row.summary
                    holder.binding.tvRecordSummary.visibility = if (row.summary.isEmpty()) View.INVISIBLE else View.VISIBLE
                }
            })
            .addItemType(TYPE_LIST_ROW, object : BaseMultiItemAdapter.OnMultiItemAdapterListener<Row, RecyclerView.ViewHolder> {
                override fun onCreate(context: Context, parent: ViewGroup, viewType: Int) =
                    object : RecyclerView.ViewHolder(
                        ListRowView(context).apply {
                            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        }
                    ) {}

                override fun onBind(holder: RecyclerView.ViewHolder, position: Int, item: Row?) {
                    val row = item as Row.ListItem
                    (holder.itemView as ListRowView).apply {
                        row.iconRes?.let(::setIcon)
                        title = row.title
                        subtitle = row.subtitle
                        value = row.value
                        accessory = row.accessory
                        isCurrent = row.current
                        if (row.accessory == ListRowView.Accessory.CHECK) isChecked = true
                        setOnClickListener { if (row.accessory != ListRowView.Accessory.TOGGLE) showChoice() }
                    }
                }
            })
            .addItemType(TYPE_BABY, object : BaseMultiItemAdapter.OnMultiItemAdapterListener<Row, BabyHolder> {
                override fun onCreate(context: Context, parent: ViewGroup, viewType: Int) =
                    BabyHolder(ItemDrawerBabyBinding.inflate(LayoutInflater.from(context), parent, false))

                override fun onBind(holder: BabyHolder, position: Int, item: Row?) {
                    val row = item as Row.Baby
                    holder.binding.avatar.setName(row.name)
                    holder.binding.avatar.setCircleColor(ContextCompat.getColor(this@ComponentShowcaseActivity, row.color.brandColorRes))
                    holder.binding.tvName.text = row.name
                    holder.binding.tvAge.text = row.age
                    holder.binding.ivCurrent.visibility = if (row.current) View.VISIBLE else View.GONE
                    holder.binding.tvTiming.visibility = if (row.timing) View.VISIBLE else View.GONE
                }
            })
            .onItemViewType { position, list ->
                when (list[position]) {
                    is Row.Title -> TYPE_TITLE
                    is Row.Form -> TYPE_FORM
                    is Row.Record -> TYPE_RECORD
                    is Row.ListItem -> TYPE_LIST_ROW
                    is Row.Baby -> TYPE_BABY
                }
            }
        binding.groupedList.layoutManager = LinearLayoutManager(this)
        binding.groupedList.adapter = adapter
        // 分隔线从文字处开始：头像行让开 32dp 头像，图标行让开 24dp 图标，与抽屉一致。
        val rowPadding = resources.getDimensionPixelSize(CommonR.dimen.page_horizontal_padding)
        val iconGap = resources.getDimensionPixelSize(CommonR.dimen.icon_text_gap)
        binding.groupedList.addItemDecoration(GroupedInsetDecoration(
            this,
            groupKeyOf = { rows[it].group },
            separatorInsetOf = { position ->
                when (rows[position].group) {
                    "babies" -> rowPadding + resources.getDimensionPixelSize(CommonR.dimen.avatar_size_list) + iconGap
                    "nav" -> rowPadding + resources.getDimensionPixelSize(CommonR.dimen.icon_size_standard) + iconGap
                    else -> rowPadding
                }
            }
        ))
    }

    private class RecordHolder(val binding: ItemDashboardRecordRowBinding) : RecyclerView.ViewHolder(binding.root)
    private class BabyHolder(val binding: ItemDrawerBabyBinding) : RecyclerView.ViewHolder(binding.root)

    private fun bindCategories() {
        val tones = listOf(
            CategoryIconView.Tone.FEEDING to CommonR.drawable.ic_cat_feeding,
            CategoryIconView.Tone.SLEEP to CommonR.drawable.ic_cat_sleep,
            CategoryIconView.Tone.DIAPER to CommonR.drawable.ic_cat_diaper,
            CategoryIconView.Tone.CARE to CommonR.drawable.ic_cat_care,
            CategoryIconView.Tone.ACTIVITY to CommonR.drawable.ic_cat_activity,
            CategoryIconView.Tone.HEALTH to CommonR.drawable.ic_cat_health,
            CategoryIconView.Tone.GROWTH to CommonR.drawable.ic_cat_growth,
            CategoryIconView.Tone.MILESTONE to CommonR.drawable.ic_cat_milestone,
            CategoryIconView.Tone.OTHER to CommonR.drawable.ic_cat_other
        )
        listOf(CommonR.dimen.category_icon_list, CommonR.dimen.category_icon_panel).forEach { sizeRes ->
            val size = resources.getDimensionPixelSize(sizeRes)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, resources.getDimensionPixelSize(CommonR.dimen.content_gap_medium))
            }
            tones.forEach { (tone, glyph) ->
                row.addView(LinearLayout(this).apply {
                    gravity = Gravity.CENTER
                    addView(CategoryIconView(context).apply { bind(tone, glyph) }, LinearLayout.LayoutParams(size, size))
                }, weightedParams())
            }
            binding.categoryContainer.addView(row)
        }
    }

    /**
     * 列出 common 里全部 ic_cat_* / ic_sym_* / ic_stat_* 并逐个加载：
     * AAPT 不校验 pathData，加载失败的会记日志并在网格上方列出名字。
     */
    private fun bindIcons() {
        val fields = CommonR.drawable::class.java.fields
            .filter { field -> ICON_PREFIXES.any { field.name.startsWith(it) } }
            .sortedBy { it.name }
        val cellHeight = resources.getDimensionPixelSize(CommonR.dimen.category_icon_panel)
        val failed = mutableListOf<String>()
        val tint = android.content.res.ColorStateList.valueOf(getThemeColor(CommonR.attr.colorTextPrimary))
        fields.forEach { field ->
            val resId = field.getInt(null)
            val target = if (field.name.startsWith("ic_stat_")) binding.statusIconRow else binding.iconGrid
            val image = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER
                contentDescription = field.name
                if (target === binding.iconGrid) imageTintList = tint
            }
            runCatching { image.setImageResource(resId) }.onFailure {
                failed += field.name
                Log.w(LOG_TAG, "icon_inflate_failed name=${field.name} type=${it.javaClass.simpleName}")
            }
            if (target === binding.iconGrid) {
                binding.iconGrid.addView(image, GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED),
                    GridLayout.spec(GridLayout.UNDEFINED, 1f)
                ).apply {
                    width = 0
                    height = cellHeight
                })
            } else {
                binding.statusIconRow.addView(image, LinearLayout.LayoutParams(cellHeight, cellHeight))
            }
        }
        binding.statusIconRow.setBackgroundColor(android.graphics.Color.BLACK)
        Log.i(LOG_TAG, "icons total=${fields.size} failed=${failed.size}")
        binding.iconGrid.contentDescription = "共 ${fields.size} 个图标，加载失败 ${failed.size} 个"
        if (failed.isNotEmpty()) {
            binding.content.addView(TextView(this).apply {
                setTextColor(getThemeColor(CommonR.attr.colorDanger))
                text = "加载失败：${failed.joinToString()}"
            }, binding.content.indexOfChild(binding.iconGrid))
        }
    }

    private fun bindTimers() {
        binding.ringNotStarted.apply {
            tone = CategoryIconView.Tone.FEEDING
            setState(TimerRingView.State.NOT_STARTED, 0)
        }
        binding.ringRunning.apply {
            tone = CategoryIconView.Tone.SLEEP
            setState(TimerRingView.State.RUNNING, 25 * MINUTE + 12 * SECOND)
        }
        binding.ringPaused.apply {
            tone = CategoryIconView.Tone.FEEDING
            sideLabel = "左侧"
            setState(TimerRingView.State.PAUSED, 8 * MINUTE + 20 * SECOND)
        }
        binding.ringPending.apply {
            tone = CategoryIconView.Tone.SLEEP
            setState(TimerRingView.State.PENDING_SAVE, 72 * MINUTE)
        }
        binding.reviewBanner.apply {
            tone = StatusBannerView.Tone.WARNING
            text = "这次计时已超过 12 小时，可能忘了停止"
            setAction(getString(CommonR.string.timer_review_action)) {
                BabyCareSnackbar.show(binding.root, "打开核对（示例）")
            }
        }
    }

    private fun bindPageState() {
        binding.pageState.showMessage(
            message = "没能加载记录，请稍后重试",
            actionText = "重试",
            onAction = { binding.pageState.showLoading(CommonR.string.loading) },
            iconRes = CommonR.drawable.ic_sym_circle_exclamation_point
        )
    }

    private fun bindOverlays() {
        addOverlayButton("选项面板") { showChoice() }
        addOverlayButton("日期时间面板：日期 chip + 时分") {
            BabyCareDateTimeSheet.show(
                this,
                title = "开始时间",
                mode = DateTimeMode.DAY_CHIP_TIME,
                maxTime = System.currentTimeMillis(),
                onConfirm = { BabyCareSnackbar.show(binding.root, "已选时间") }
            )
        }
        addOverlayButton("日期时间面板：只选时间") {
            BabyCareDateTimeSheet.show(
                this,
                title = "护眼开始时间",
                mode = DateTimeMode.TIME,
                onConfirm = { BabyCareSnackbar.show(binding.root, "已选时间") }
            )
        }
        addOverlayButton("半屏面板（LARGE）") { ShowcaseLongSheet.show(this) }
        addOverlayButton("提示框") {
            BabyCareAlertDialog.showConfirm(
                this,
                title = "保存这次记录？",
                content = "计时已停止。保存后会出现在首页和统计里。",
                onConfirm = {}
            )
        }
        addOverlayButton("危险确认") {
            BabyCareAlertDialog.showConfirm(
                this,
                title = "删除这条记录？",
                content = "删除后无法恢复。",
                confirmText = "删除",
                onConfirm = {},
                isDestructive = true
            )
        }
        addOverlayButton("胶囊提示（带撤销）") {
            BabyCareSnackbar.show(binding.root, "已删除 1 条记录", "撤销", onAction = {})
        }
    }

    private fun showChoice() {
        BabyCareChoiceSheet.show(
            this,
            title = "喂养单位",
            options = listOf(ChoiceOption("ml", "毫升 ml"), ChoiceOption("oz", "盎司 oz")),
            selectedValue = "ml",
            onSelected = { BabyCareSnackbar.show(binding.root, "已选 $it") }
        )
    }

    private fun addOverlayButton(label: String, onClick: () -> Unit) {
        val button = layoutInflater.inflate(R.layout.item_showcase_button, binding.overlayButtons, false) as MaterialButton
        button.text = label
        button.setOnClickListener { onClick() }
        binding.overlayButtons.addView(button)
    }

    private fun cardBackground() = GradientDrawable().apply {
        setColor(getThemeColor(CommonR.attr.colorSurface))
        cornerRadius = resources.getDimension(CommonR.dimen.radius_group)
    }

    private fun weightedParams() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

    private companion object {
        const val EXTRA_OVERLAY = "overlay"
        const val EXTRA_NIGHT = "night"
        const val NIGHT_SYSTEM = "system"
        const val NIGHT_LIGHT = "light"
        const val NIGHT_DARK = "dark"
        const val TYPE_TITLE = 0
        const val TYPE_FORM = 1
        const val TYPE_RECORD = 2
        const val TYPE_LIST_ROW = 3
        const val TYPE_BABY = 4
        const val SWATCHES_PER_ROW = 4
        const val SECOND = 1000L
        const val MINUTE = 60 * SECOND
        const val LOG_TAG = "BabyCareShowcase"
        val ICON_PREFIXES = listOf("ic_cat_", "ic_sym_", "ic_stat_")
    }
}
