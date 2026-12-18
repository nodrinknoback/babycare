package com.zero.babycare.statistics

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.TextAppearanceSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupWindow
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.recyclerview.widget.LinearLayoutManager
import com.zero.babycare.MainViewModel
import com.zero.babycare.R
import com.zero.babycare.databinding.FragmentStatisticsBinding
import com.zero.babycare.databinding.ItemStatisticsKpiBinding
import com.zero.babycare.databinding.ItemStatisticsLegendRowBinding
import com.zero.babycare.databinding.ItemStatisticsStructureBlockBinding
import com.zero.babycare.home.record.RecordFeedback
import com.zero.babycare.home.record.RecordUndo
import com.zero.babycare.home.record.event.EventFormSheet
import com.zero.babycare.home.record.event.OtherRecordsCatalog
import com.zero.babycare.home.record.event.OtherRecordsController
import com.zero.babycare.navigation.BackPressHandler
import com.zero.babycare.navigation.NavTarget
import com.zero.babycare.navigation.showBackUnlessTopLevel
import com.zero.babycare.statistics.adapter.TimelineAdapter
import com.zero.babycare.statistics.mapper.StatisticsDateRange
import com.zero.babycare.statistics.mapper.StatisticsDateText
import com.zero.babycare.statistics.model.BarMetric
import com.zero.babycare.statistics.model.DayContent
import com.zero.babycare.statistics.model.KpiUiModel
import com.zero.babycare.statistics.model.PeriodContent
import com.zero.babycare.statistics.model.StatisticsPeriod
import com.zero.babycare.statistics.model.StatisticsUiState
import com.zero.babycare.statistics.model.StructureOverview
import com.zero.babycare.statistics.model.TimelineEditTarget
import com.zero.babycare.statistics.model.TimelineUiItem
import com.zero.babycare.statistics.widget.BabyCalendarView
import com.zero.common.ext.launchInLifecycle
import com.zero.components.base.BaseFragment
import com.zero.components.base.applyNavigationBarPadding
import com.zero.components.dialog.BabyCareActionMenu
import com.zero.components.dialog.BabyCareChoiceSheet
import com.zero.components.dialog.BabyCareDateTimeSheet
import com.zero.components.dialog.ChoiceOption
import com.zero.components.dialog.DateTimeMode
import com.zero.components.dialog.DialogRestorer
import com.zero.components.widget.BabyCareSnackbar
import com.zero.components.widget.GroupedInsetDecoration
import com.zero.components.widget.ToolbarAction
import kotlinx.coroutines.flow.combine
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToInt
import com.zero.common.R as CommonR

/**
 * 统计页：日 / 周 / 月 / 年四个视图。
 *
 * 只负责按状态渲染和转发操作；数据和文案由 [StatisticsViewModel] 组装。切日期、切视图时保留旧内容，
 * 标题旁转小圈；只有第一次还没有内容时才显示页面级加载或错误。
 * 时间线点按进编辑，长按在行旁弹出「编辑 / 删除」，删除不确认、可撤销。
 */
class StatisticsFragment : BaseFragment<FragmentStatisticsBinding>(), BackPressHandler {

    companion object {
        private const val DIALOG_EVENT_FORM = "event_form"
        private const val DIALOG_SCHEDULE_START = "schedule_start"
        private const val DIALOG_PICK_DATE = "pick_date"
        private const val ARG_DATE = "date"
        private const val STATE_METRIC = "statistics_bar_metric"
        private const val SUBTITLE_DAY_SKELETON = "MMMdEEE"

        fun create(): StatisticsFragment = StatisticsFragment()
    }

    /** 小表单、横轴起点、选日期面板：旋转、分屏重建后按记录重新弹出。 */
    private val dialogs = DialogRestorer()

    private val vm by viewModels<StatisticsViewModel>()
    private val mainVm: MainViewModel by lazy { activityViewModels<MainViewModel>().value }

    private lateinit var timelineAdapter: TimelineAdapter
    private var actionMenu: PopupWindow? = null
    private var selectedMetric = BarMetric.FEEDING
    private var renderedState: StatisticsUiState? = null
    private var shownError: String? = null
    private var clockReceiverContext: Context? = null
    private val clockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshClock(force = true)
        }
    }

    override fun initView(view: View, savedInstanceState: Bundle?) {
        super.initView(view, savedInstanceState)
        // Edge-to-edge：滚动内容可以滑到导航栏后面，最后一项让出导航栏高度。
        binding.scrollStatistics.applyNavigationBarPadding()
        binding.pageState.applyNavigationBarPadding()

        binding.toolbar.title = getString(CommonR.string.statistics)
        binding.toolbar.showBackUnlessTopLevel(this, mainVm.navStack.value) { mainVm.navigateTo(getReturnTarget()) }
        binding.toolbar.bindLargeTitle(binding.tvLargeTitle, binding.scrollStatistics)
        // 首帧即按当前窗口宽度预估单/双栏列宽，减少平板进入统计页时的首帧跳变。
        updateContentColumnWidth(resources.displayMetrics.widthPixels)
        binding.scrollStatistics.addOnLayoutChangeListener(pageWidthListener)

        binding.segPeriod.setSegments(listOf(
            getString(CommonR.string.statistics_period_day),
            getString(CommonR.string.statistics_period_week),
            getString(CommonR.string.statistics_period_month),
            getString(CommonR.string.statistics_period_year)
        ))
        binding.segPeriod.onSegmentSelected = { index -> vm.selectPeriod(StatisticsPeriod.entries[index]) }

        binding.segMetric.setSegments(listOf(
            getString(CommonR.string.statistics_trend_metric_feeding),
            getString(CommonR.string.statistics_trend_metric_sleep),
            getString(CommonR.string.statistics_trend_metric_diaper)
        ))
        selectedMetric = savedInstanceState?.getString(STATE_METRIC)
            ?.let { name -> BarMetric.entries.firstOrNull { it.name == name } } ?: BarMetric.FEEDING
        binding.segMetric.setSelectedIndex(selectedMetric.ordinal, animate = false, notify = false)
        binding.segMetric.onSegmentSelected = { index ->
            selectedMetric = BarMetric.entries[index]
            (renderedState?.content as? PeriodContent)?.let(::bindBars)
        }

        setupCalendar()
        setupTimeline()
        binding.btnAddBirthday.setOnClickListener { openBirthdateEditor() }
        binding.btnScheduleStart.setOnClickListener { showScheduleStartPicker() }
        binding.weekScheduleChart.onRowClick = { date -> vm.openDay(date) }

        dialogs.restore(savedInstanceState) { key, args ->
            when (key) {
                DIALOG_EVENT_FORM -> showEventForm(args)
                DIALOG_SCHEDULE_START -> showScheduleStartPicker()
                DIALOG_PICK_DATE -> showDatePicker(args?.getString(ARG_DATE)?.let(LocalDate::parse))
            }
        }
    }

    override fun initData(view: View, savedInstanceState: Bundle?) {
        super.initData(view, savedInstanceState)
        // 语言切换会保留 ViewModel；重建页面时一并重建已经格式化的文案。
        syncCurrentBaby(refresh = true)
        observeData()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && isCurrentStatisticsTarget()) syncCurrentBaby(refresh = true)
    }

    override fun onStart() {
        super.onStart()
        // 只在页面生命周期内监听；隐藏页面不查询，重新显示时由可见入口刷新。
        val context = requireContext().applicationContext
        ContextCompat.registerReceiver(context, clockReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        clockReceiverContext = context
    }

    override fun onStop() {
        clockReceiverContext?.unregisterReceiver(clockReceiver)
        clockReceiverContext = null
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        refreshClock()
    }

    /** 恢复只核对时间上下文：正常后台往返不重查，也不会把历史选中日改成今天。 */
    private fun refreshClock(force: Boolean = false) {
        if (view == null || isHidden || !isCurrentStatisticsTarget() || !mainVm.babyDataLoaded.value) return
        syncCurrentBaby(refresh = false)
        if (isCurrentStatisticsTarget()) vm.onClockChanged(force)
    }

    // ==================== 初始化 ====================

    private fun setupCalendar() {
        val calendar = binding.calendarView
        calendar.setOnDateSelectedListener { date ->
            vm.selectDate(date)
            updateCalendarHeader()
        }
        calendar.setOnBrowseStateChangedListener { state ->
            vm.onCalendarBrowsed(state)
            updateCalendarHeader()
        }
        calendar.setOnModeChangedListener { updateCalendarHeader() }
        binding.btnCalendarPrevious.setOnClickListener { calendar.navigatePrevious() }
        binding.btnCalendarNext.setOnClickListener { calendar.navigateNext() }
        binding.btnCalendarExpand.setOnClickListener { calendar.toggleViewMode() }
    }

    private fun setupTimeline() {
        timelineAdapter = TimelineAdapter(
            onEdit = ::openTimelineItem,
            onLongPress = ::showTimelineMenu,
            onDelete = { item -> vm.deleteRecord(item.editTarget) }
        )
        binding.rvTimeline.layoutManager = LinearLayoutManager(requireContext())
        binding.rvTimeline.adapter = timelineAdapter
        // 整条时间线是一组：卡片底、首尾圆角，分隔线按实测时间列宽对齐标题文字（兼容 12 小时制与 200% 字号）
        val fixedInset = resources.getDimensionPixelSize(CommonR.dimen.page_horizontal_padding) +
            resources.getDimensionPixelSize(CommonR.dimen.content_gap_medium) +
            resources.getDimensionPixelSize(CommonR.dimen.category_icon_list) +
            resources.getDimensionPixelSize(CommonR.dimen.icon_text_gap)
        binding.rvTimeline.addItemDecoration(GroupedInsetDecoration(
            requireContext(),
            groupKeyOf = { 0 },
            separatorInsetOf = { fixedInset + timelineAdapter.measuredTimeColumnWidth(requireContext()) },
            horizontalInset = 0
        ))
    }

    private fun observeData() {
        launchInLifecycle {
            // 等待真实宝宝快照；同一页面内切换宝宝时也不能继续显示旧宝宝的数据。
            combine(mainVm.currentBaby, mainVm.babyDataLoaded, mainVm.navTarget) { _, _, _ -> Unit }
                .collect { syncCurrentBaby(refresh = false) }
        }
        launchInLifecycle { vm.uiState.collect(::render) }
        launchInLifecycle { vm.otherRecords.results.collect(::handleOtherResult) }
    }

    // ==================== 渲染 ====================

    private fun render(state: StatisticsUiState) {
        if (renderPageState(state)) return
        val previous = renderedState
        renderedState = state
        binding.segPeriod.setSelectedIndex(state.period.ordinal, animate = previous != null, notify = false)
        binding.progressLocal.visibility = if (state.isLoading) View.VISIBLE else View.INVISIBLE
        renderToolbarAction(state)
        // 新内容回来之前保持旧视图可见（标题旁转小圈），避免切换日/周时闪出空白骨架。
        val content = state.content?.takeIf { it.period == state.period }
        val showingPeriod = state.content?.period ?: state.period
        val isDay = showingPeriod == StatisticsPeriod.DAY
        binding.dayContent.visibility = if (isDay) View.VISIBLE else View.GONE
        binding.periodContent.visibility = if (isDay) View.GONE else View.VISIBLE
        binding.tvSubtitle.text = subtitle(state, (content as? DayContent)?.takeIf { it.anchor == state.selectedDate })
        val contentChanged = previous == null || previous.content != state.content ||
            previous.clockContext != state.clockContext || previous.period != state.period
        if (isDay) {
            renderCalendar(state, previous)
            binding.btnAddBirthday.visibility =
                if (content is DayContent && content.ageText == null) View.VISIBLE else View.GONE
            if (content is DayContent && contentChanged) bindDay(content)
        } else {
            binding.btnAddBirthday.visibility = View.GONE
            if (content is PeriodContent && contentChanged) bindPeriod(content, state.scheduleStartHour)
        }
        // 已有内容时加载失败不清屏，提示一次即可
        if (state.errorMessage != null && state.errorMessage != shownError) {
            BabyCareSnackbar.show(binding.root, state.errorMessage)
        }
        shownError = state.errorMessage
    }

    /** 还没有任何内容时：宝宝快照未到或第一次加载显示页面级转圈，失败显示重试；有内容后不再整页遮挡。 */
    private fun renderPageState(state: StatisticsUiState): Boolean {
        val blocking = when {
            !mainVm.babyDataLoaded.value -> {
                binding.pageState.showLoading(CommonR.string.loading)
                true
            }
            state.content == null && state.errorMessage != null -> {
                binding.pageState.showMessage(
                    message = state.errorMessage,
                    actionText = getString(CommonR.string.retry),
                    onAction = vm::refreshData
                )
                true
            }
            state.content == null -> {
                binding.pageState.showLoading(CommonR.string.loading)
                true
            }
            else -> {
                binding.pageState.hide()
                false
            }
        }
        binding.pageState.visibility = if (blocking) View.VISIBLE else View.GONE
        binding.scrollStatistics.visibility = if (blocking) View.INVISIBLE else View.VISIBLE
        if (blocking) {
            renderedState = null
            shownError = state.errorMessage
        }
        return blocking
    }

    /** 日视图不是今天时右上角给「今天」；周 / 月 / 年视图给选日期的日历图标。 */
    private fun renderToolbarAction(state: StatisticsUiState) {
        when {
            state.period != StatisticsPeriod.DAY -> binding.toolbar.setActions(listOf(ToolbarAction(
                iconRes = CommonR.drawable.ic_sym_calendar, contentDescription = getString(CommonR.string.select_date)
            ))) { showDatePicker(vm.uiState.value.selectedDate) }
            state.selectedDate != state.clockContext.today -> binding.toolbar.setActions(listOf(
                ToolbarAction(text = getString(CommonR.string.today))
            )) { vm.goToToday() }
            else -> binding.toolbar.hideAction()
        }
    }

    private fun renderCalendar(state: StatisticsUiState, previous: StatisticsUiState?) {
        val calendar = binding.calendarView
        if (previous == null || previous.datesWithRecords != state.datesWithRecords ||
            previous.clockContext != state.clockContext
        ) {
            calendar.setDatesWithRecords(state.datesWithRecords)
        }
        if (calendar.getSelectedDate() != state.selectedDate) calendar.setSelectedDate(state.selectedDate, notify = false)
        if (calendar.getBrowseState() != state.calendarBrowse) calendar.restoreBrowseState(state.calendarBrowse)
        updateCalendarHeader()
    }

    private fun updateCalendarHeader() {
        val calendar = binding.calendarView
        binding.tvCalendarTitle.text = calendar.getFormattedTitle()
        val month = calendar.getViewMode() == BabyCalendarView.ViewMode.MONTH
        binding.btnCalendarExpand.rotation = if (month) 180f else 0f
        binding.btnCalendarExpand.contentDescription =
            getString(if (month) CommonR.string.statistics_calendar_collapse else CommonR.string.statistics_calendar_expand)
    }

    private fun bindDay(content: DayContent) {
        binding.tvDaySummary.text = content.summaryText
        binding.tvDaySummary.visibility = if (content.summaryText.isEmpty()) View.GONE else View.VISIBLE
        binding.dayScheduleChart.setRows(listOf(content.schedule), startHour = 0, dayMode = true)
        timelineAdapter.submitList(content.timeline)
        binding.rvTimeline.visibility = if (content.timeline.isEmpty()) View.GONE else View.VISIBLE
        binding.tvTimelineEmpty.visibility = if (content.timeline.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun bindPeriod(content: PeriodContent, startHour: Int) {
        listOf(binding.kpi1, binding.kpi2, binding.kpi3).forEachIndexed { index, kpi ->
            content.kpis.getOrNull(index)?.let { bindKpi(kpi, it) }
        }
        val week = content.period == StatisticsPeriod.WEEK
        val detailed = content.period != StatisticsPeriod.YEAR
        val hasData = !content.isEmpty
        binding.tvPeriodEmpty.visibility = if (hasData) View.GONE else View.VISIBLE
        binding.scheduleSection.visibility = if (week && hasData) View.VISIBLE else View.GONE
        if (week) {
            binding.btnScheduleStart.text = getString(CommonR.string.statistics_schedule_start_format, startHour)
            binding.weekScheduleChart.setRows(content.scheduleRows, startHour, dayMode = false)
        }
        binding.tvBarsTitle.visibility = if (hasData) View.VISIBLE else View.GONE
        binding.barsCard.visibility = if (hasData) View.VISIBLE else View.GONE
        bindBars(content)
        bindStructure(content.structure)
        binding.structureSection.visibility =
            if (detailed && content.structure.sections.isNotEmpty()) View.VISIBLE else View.GONE
        val health = content.health
        // 当前周期没有任何记录时不再单独弹出历史最近接种卡片，与空态说明保持一致。
        binding.healthSection.visibility = if (detailed && hasData && health != null) View.VISIBLE else View.GONE
        binding.tvHealthSummary.text = health?.summary
        binding.tvHealthSummary.visibility = if (health?.summary == null) View.GONE else View.VISIBLE
        binding.tvHealthVaccine.text = health?.lastVaccine
        binding.tvHealthVaccine.visibility = if (health?.lastVaccine == null) View.GONE else View.VISIBLE
        val insight = content.insight
        binding.insightCard.visibility = if (detailed && insight != null) View.VISIBLE else View.GONE
        binding.tvInsightTitle.text = insight?.title
        binding.tvInsightBody.text = insight?.body
        binding.tvInsightBody.visibility = if (insight?.body.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    /** 「13.3小时」：数字用 Display2，单位用小号灰字；读屏整格读「日均睡眠 13.3小时」。 */
    private fun bindKpi(kpi: ItemStatisticsKpiBinding, model: KpiUiModel) {
        val text = SpannableString(model.valueText)
        val start = model.valueText.indexOf(model.number)
        if (start >= 0) {
            val end = start + model.number.length
            if (start > 0) text.setSpan(unitSpan(), 0, start, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (end < text.length) text.setSpan(unitSpan(), end, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        kpi.tvKpiValue.text = text
        kpi.tvKpiLabel.text = model.label
        kpi.root.contentDescription = model.accessibilityText
    }

    private fun unitSpan() = TextAppearanceSpan(requireContext(), CommonR.style.TextAppearance_BabyCare_Label)

    private fun bindBars(content: PeriodContent) {
        val series = content.bars[selectedMetric] ?: return
        val color = ContextCompat.getColor(requireContext(), when (selectedMetric) {
            BarMetric.FEEDING -> CommonR.color.category_feeding
            BarMetric.SLEEP -> CommonR.color.category_sleep
            BarMetric.DIAPER -> CommonR.color.category_diaper
        })
        binding.barChart.setSeries(series, color)
    }

    /** 构成卡：每组一条堆叠条和图例行；图例写名称、次数和占比，不只靠颜色。 */
    private fun bindStructure(overview: StructureOverview) {
        val container = binding.llStructure
        container.removeAllViews()
        val inflater = LayoutInflater.from(container.context)
        overview.sections.forEachIndexed { index, section ->
            val block = ItemStatisticsStructureBlockBinding.inflate(inflater, container, false)
            if (index > 0) {
                (block.root.layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin =
                    resources.getDimensionPixelSize(CommonR.dimen.content_gap_large)
            }
            block.tvBlockTitle.setText(section.titleResId)
            val total = section.items.sumOf { it.count }
            block.structureBar.setSegments(section.items.map {
                it.count to ContextCompat.getColor(requireContext(), it.colorResId)
            })
            section.items.forEach { item ->
                val row = ItemStatisticsLegendRowBinding.inflate(inflater, block.llLegend, true)
                row.viewDot.backgroundTintList = ContextCompat.getColorStateList(requireContext(), item.colorResId)
                row.tvLegendLabel.setText(item.labelResId)
                val percent = if (total == 0) 0 else (item.count * 100f / total).roundToInt()
                row.tvLegendValue.text = getString(CommonR.string.statistics_structure_legend_format, item.count, percent)
            }
            container.addView(block.root)
        }
    }

    /** 日视图「12月18日周五 · 4个月8天」；周「12月14日 – 12月20日」；月「2026年12月」；年「2026年」。 */
    private fun subtitle(state: StatisticsUiState, day: DayContent?): String {
        val locale = resources.configuration.locales[0]
        val date = state.selectedDate
        return when (state.period) {
            StatisticsPeriod.DAY -> listOfNotNull(format(locale, date, SUBTITLE_DAY_SKELETON), day?.ageText)
                .joinToString(getString(CommonR.string.list_separator_dot))
            StatisticsPeriod.WEEK -> {
                val range = StatisticsDateRange.week(date, state.clockContext.zone)
                val skeleton = if (range.startDate.year == range.endDate.year) "MMMd" else "yMMMd"
                getString(CommonR.string.statistics_trend_range_format,
                    format(locale, range.startDate, skeleton), format(locale, range.endDate, skeleton))
            }
            StatisticsPeriod.MONTH -> format(locale, date, "yMMMM")
            StatisticsPeriod.YEAR -> format(locale, date, "y")
        }
    }

    private fun format(locale: Locale, date: LocalDate, skeleton: String): String =
        StatisticsDateText.format(locale, date, skeleton)

    // ==================== 操作 ====================

    private fun showScheduleStartPicker() {
        dialogs.show(DIALOG_SCHEDULE_START) {
            BabyCareChoiceSheet.show(
                requireContext(),
                title = getString(CommonR.string.statistics_schedule_start_title),
                options = StatisticsViewModel.SCHEDULE_START_HOURS.map {
                    ChoiceOption(it, getString(CommonR.string.statistics_schedule_start_format, it))
                },
                selectedValue = vm.uiState.value.scheduleStartHour,
                instantSelect = true,
                onSelected = vm::setScheduleStartHour
            )
        }
    }

    /** 周 / 月 / 年视图选日期：选中哪天就看包含它的那一周、月、年；不能选今天以后。 */
    private fun showDatePicker(initial: LocalDate?) {
        val zone = ZoneId.systemDefault()
        val date = initial ?: vm.uiState.value.selectedDate
        dialogs.show(DIALOG_PICK_DATE, bundleOf(ARG_DATE to date.toString())) {
            BabyCareDateTimeSheet.show(
                requireContext(),
                title = getString(CommonR.string.select_date),
                initialTime = date.atStartOfDay(zone).toInstant().toEpochMilli(),
                mode = DateTimeMode.DATE,
                maxTime = System.currentTimeMillis(),
                onConfirm = { millis -> vm.selectDate(Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()) }
            )
        }
    }

    private fun showTimelineMenu(anchor: View, item: TimelineUiItem) {
        actionMenu?.dismiss()
        actionMenu = BabyCareActionMenu.show(anchor, listOf(
            BabyCareActionMenu.Item(getString(CommonR.string.edit)) { openTimelineItem(item) },
            BabyCareActionMenu.Item(getString(CommonR.string.action_delete), destructive = true) {
                vm.deleteRecord(item.editTarget)
            }
        ))
    }

    /** 时间线点按：喂奶、睡眠、计时活动进各自页面编辑，瞬时事件在小表单里修改。 */
    private fun openTimelineItem(item: TimelineUiItem) {
        val back = NavTarget.Statistics(getReturnTarget())
        when (val target = item.editTarget) {
            is TimelineEditTarget.Feeding ->
                mainVm.navigateTo(NavTarget.FeedingRecord(editRecordId = target.recordId, returnTarget = back))
            is TimelineEditTarget.Sleep ->
                mainVm.navigateTo(NavTarget.SleepRecord(editRecordId = target.recordId, returnTarget = back))
            is TimelineEditTarget.Event -> if (OtherRecordsCatalog.isTimed(target.type)) {
                mainVm.navigateTo(NavTarget.EventRecord(eventType = target.type, editRecordId = target.recordId, returnTarget = back))
            } else {
                vm.otherRecords.openEdit(target.recordId)
            }
        }
    }

    /** 瞬时事件的小表单（编辑态）：保存或删除后出现「已修改 / 已删除 … · 撤销」。 */
    private fun showEventForm(args: Bundle?) {
        args ?: return
        var sheet: EventFormSheet? = null
        dialogs.show(DIALOG_EVENT_FORM, argsProvider = { sheet?.state() }) {
            EventFormSheet.show(requireContext(), args, EventFormSheet.Callbacks(
                onSave = { record -> vm.otherRecords.save(record.babyId, record) },
                onDelete = { record -> vm.otherRecords.delete(record) }
            )).also { sheet = it }
        }
    }

    private fun handleOtherResult(result: OtherRecordsController.Result) {
        val activity = activity ?: return
        when (result) {
            is OtherRecordsController.Result.OpenForm -> showEventForm(result.form.toBundle())
            is OtherRecordsController.Result.Edited -> RecordFeedback.showEdited(activity, result.before, result.after)
            is OtherRecordsController.Result.Deleted ->
                RecordFeedback.showDeleted(activity, RecordUndo.RestoreDeleted(result.deleted))
            is OtherRecordsController.Result.Added -> RecordFeedback.showAdded(activity, result.record)
            is OtherRecordsController.Result.Failed ->
                BabyCareSnackbar.show(activity.findViewById(android.R.id.content), getString(result.messageRes))
            is OtherRecordsController.Result.OpenSheet, is OtherRecordsController.Result.OpenTimer -> Unit
        }
    }

    // ==================== 导航与宝宝 ====================

    private fun isCurrentStatisticsTarget(): Boolean = mainVm.navTarget.value is NavTarget.Statistics

    private fun getReturnTarget(): NavTarget =
        (mainVm.navTarget.value as? NavTarget.Statistics)?.returnTarget ?: NavTarget.Dashboard

    /** 补填生日后回到同一统计入口，选中日期和视图由 StatisticsViewModel 保留。 */
    private fun openBirthdateEditor() {
        val statisticsTarget = mainVm.navTarget.value as? NavTarget.Statistics ?: return
        val babyId = mainVm.getCurrentBabyInfo()?.babyId ?: return
        mainVm.navigateTo(NavTarget.BabyInfo.edit(babyId, returnTarget = statisticsTarget))
    }

    /** 返回只是回到上一页，交给页面栈弹出，预测返回才能跟手。 */
    override fun interceptsSystemBack(): Boolean = false

    override fun onSystemBackPressed(): Boolean {
        mainVm.navigateTo(getReturnTarget())
        return true
    }

    private fun ensureBabyOrNavigate(): Boolean {
        // 冷恢复时 Room 尚未给出首个快照，null 只代表未加载，不能据此创建新宝宝。
        if (!mainVm.babyDataLoaded.value) return false
        val currentBaby = mainVm.getCurrentBabyInfo()
        return if (currentBaby == null) {
            vm.setBabyId(0)
            mainVm.navigateTo(NavTarget.BabyInfo.create(returnTarget = NavTarget.Statistics(getReturnTarget())))
            false
        } else {
            true
        }
    }

    /** 仅当前统计页消费已加载的宝宝；显示页面或当前宝宝改变后都从同一个入口同步归属。 */
    private fun syncCurrentBaby(refresh: Boolean) {
        if (isHidden || !isCurrentStatisticsTarget()) return
        if (ensureBabyOrNavigate()) {
            val babyId = mainVm.getCurrentBabyInfo()?.babyId ?: return
            if (vm.uiState.value.babyId != babyId) vm.setBabyId(babyId) else if (refresh) vm.refreshData()
        }
        render(vm.uiState.value)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_METRIC, selectedMetric.name)
        dialogs.save(outState)
    }

    /**
     * 页面够宽时统计放两栏（日视图左月历右时间线，周 / 月 / 年左 KPI 和图表右构成），内容列从 520dp 放宽到 1040dp。
     * 按页面自己的宽度算：抽屉常驻（≥840dp）时侧栏占掉 280dp；两栏的起始栏至少要放下 7 个 40dp 的日期格。
     */
    private val pageWidthListener = View.OnLayoutChangeListener { page, left, _, right, _, oldLeft, _, oldRight, _ ->
        if (right - left != oldRight - oldLeft) page.post { if (page.isAttachedToWindow) updateContentColumnWidth(page.width) }
    }

    private fun updateContentColumnWidth(pageWidth: Int) {
        val twoPane = pageWidth >= resources.getDimensionPixelSize(R.dimen.statistics_two_pane_min_width) +
            2 * resources.getDimensionPixelSize(CommonR.dimen.page_horizontal_padding)
        val maxWidth = resources.getDimensionPixelSize(
            if (twoPane) R.dimen.statistics_two_pane_max_width else R.dimen.statistics_content_max_width
        )
        val params = binding.contentColumn.layoutParams as ConstraintLayout.LayoutParams
        if (params.matchConstraintMaxWidth == maxWidth) return
        params.matchConstraintMaxWidth = maxWidth
        binding.contentColumn.layoutParams = params
    }

    override fun onDestroyView() {
        binding.scrollStatistics.removeOnLayoutChangeListener(pageWidthListener)
        dialogs.dismiss()
        actionMenu?.dismiss()
        actionMenu = null
        binding.weekScheduleChart.onRowClick = null
        binding.rvTimeline.adapter = null
        renderedState = null
        super.onDestroyView()
    }
}
