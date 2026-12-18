package com.zero.babycare.home

import android.content.res.ColorStateList
import android.os.Bundle
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.style.TextAppearanceSpan
import android.view.View
import android.widget.Chronometer
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.isVisible
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import com.zero.babycare.MainActivity
import com.zero.babycare.MainViewModel
import com.zero.babycare.R
import com.zero.babycare.babies.BabyAgePolicy
import com.zero.babycare.databinding.FragmentDashboardBinding
import com.zero.babycare.databinding.ItemDashboardPredictionBinding
import com.zero.babycare.databinding.ItemDashboardTimerBarBinding
import com.zero.babycare.home.DashboardPredictionMapper.Countdown
import com.zero.babycare.home.DashboardStatusMapper.Action
import com.zero.babycare.home.DashboardStatusMapper.Headline
import com.zero.babycare.home.DashboardStatusMapper.Kind
import com.zero.babycare.home.bean.DashboardData
import com.zero.babycare.home.bean.DashboardData.OngoingState
import com.zero.babycare.home.record.RecordFeedback
import com.zero.babycare.home.record.event.EventFormSheet
import com.zero.babycare.home.record.event.OtherRecordsController
import com.zero.babycare.home.record.event.OtherRecordsSheet
import com.zero.babycare.home.record.RecordLabels
import com.zero.babycare.home.record.RecordUndo
import com.zero.babycare.home.record.event.EventSubtype
import com.zero.babycare.navigation.NavTarget
import com.zero.babycare.outside.QuickEntry
import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.entity.BabyInfo
import com.zero.babydata.entity.EventType
import com.zero.babydata.entity.FeedingType
import com.zero.common.ext.launchInLifecycle
import com.zero.common.ext.setOnGuardedClickListener
import com.zero.common.util.DateUtils
import com.zero.common.util.DurationFormatUtils
import com.zero.common.util.DurationText
import com.zero.components.base.BaseFragment
import com.zero.components.base.applyNavigationBarPadding
import com.zero.components.dialog.BabyCareActionSheet
import com.zero.components.dialog.DialogRestorer
import com.zero.components.dialog.SheetAction
import com.zero.components.motion.BabyCareHaptics
import com.zero.components.motion.BabyCareMotion
import com.zero.components.widget.BabyCareSnackbar
import com.zero.components.widget.CategoryIconView
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.concurrent.TimeUnit
import com.zero.common.R as CommonR

/**
 * 首页「今天」：状态卡（现在 + 接下来）、并发计时横条、「最近」三行和「今天的记录」入口。
 *
 * 只按 [DashboardUiState] 渲染、转发点击：状态卡和预测带的规则在 [DashboardStatusMapper]、
 * [DashboardPredictionMapper]，「+」的分发在 [FeedingQuickStartPolicy]，一键计时命令在 ViewModel。
 */
class DashboardFragment : BaseFragment<FragmentDashboardBinding>() {
    companion object {
        fun create(): DashboardFragment {
            return DashboardFragment()
        }

        private const val DIALOG_PREDICTION = "prediction"
        private const val DIALOG_FEEDING_SIDE = "feeding_side"
        private const val DIALOG_DIAPER = "diaper"
        private const val DIALOG_FORMULA = "formula"
        private const val DIALOG_OTHER = "other_records"
        private const val DIALOG_EVENT_FORM = "event_form"
    }

    private val vm by viewModels<DashboardViewModel>()
    private val mainVm: MainViewModel by lazy {
        activityViewModels<MainViewModel>().value
    }

    /** 最近一次渲染的内容；点击按它分发，不再同步查询数据库。 */
    private var content: DashboardUiState.Content? = null
    private var status: DashboardStatusMapper.Status? = null
    private var band: DashboardPredictionMapper.Band? = null
    // 预测依据和选左右侧的面板：旋转、分屏重建后等首页内容渲染出来再重新弹出。
    private val dialogs = DialogRestorer()
    private var pendingDialogKey: String? = null
    private var pendingDialogArgs: Bundle? = null

    override fun initView(view: View, savedInstanceState: Bundle?) {
        super.initView(view, savedInstanceState)
        // Edge-to-edge：贴到屏幕底部的内容让出导航栏高度，滚动内容可以滑到导航栏后面。
        binding.contentScroll.applyNavigationBarPadding()
        binding.pageState.applyNavigationBarPadding()
        // 圆角分组里的行用前景水波纹，按背景的圆角裁剪。
        binding.groupRecent.clipToOutline = true
        binding.rowTodayRecords.clipToOutline = true
        binding.rowTodayRecords.minimumHeight = resources.getDimensionPixelSize(CommonR.dimen.record_row_min_height)

        setupHeader(mainVm.currentBaby.value)
        setupRecentRows()
        binding.statusBody.setOnClickListener { openStatusRecord() }
        // 开始 / 结束计时 500ms 防连点：半夜双击时第二下会落在刚翻转出的「醒了」「结束」上，记下一条 0 秒的记录
        BabyCareMotion.attachPressFeedback(binding.btnStatusAction)
        binding.btnStatusAction.setOnGuardedClickListener { onStatusAction() }
        binding.btnShowInNotification.setOnClickListener { vm.showTimerNotifications() }
        binding.btnFirstFeeding.setOnClickListener { mainVm.navigateTo(NavTarget.FeedingRecord()) }
        binding.predictionBand.setOnClickListener { showPredictionSheet() }
        ViewCompat.replaceAccessibilityAction(binding.predictionBand,
            AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
            getString(R.string.dashboard_prediction_details)) { _, _ -> showPredictionSheet(); true }
        binding.rowTodayRecords.setOnClickListener {
            mainVm.navigateTo(NavTarget.Statistics(returnTarget = NavTarget.Dashboard))
        }
        dialogs.restore(savedInstanceState) { key, args ->
            pendingDialogKey = key
            pendingDialogArgs = args
        }
    }

    override fun initData(view: View, savedInstanceState: Bundle?) {
        super.initData(view, savedInstanceState)
        launchInLifecycle {
            mainVm.currentBaby.collect { baby ->
                setupHeader(baby)
                vm.setCurrentBaby(baby)
            }
        }
        launchInLifecycle {
            vm.dashboardUiState.collect(::renderDashboardState)
        }
        launchInLifecycle {
            vm.events.collect(::handleEvent)
        }
        launchInLifecycle {
            vm.timerNotificationHidden.collect { binding.btnShowInNotification.isVisible = it }
        }
        launchInLifecycle {
            vm.otherRecords.results.collect(::handleOtherResult)
        }
        launchInLifecycle {
            mainVm.pendingQuickEntry.collect { runPendingQuickEntry() }
        }
        // 不在这里刷新：此时还没收到当前宝宝，会先算出「没有宝宝」；onResume 时宝宝已经传进来了。
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden) {
            setupHeader(mainVm.currentBaby.value)
            vm.onVisible()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!isHidden) {
            vm.onVisible()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        dialogs.save(outState)
    }

    override fun onDestroyView() {
        dialogs.dismiss()
        binding.chStatusTimer.stop()
        // 停止并发计时横条里的 Chronometer，避免销毁视图后定时器继续空跑。
        for (i in 0 until binding.timerBars.childCount) {
            (binding.timerBars.getChildAt(i).tag as? ItemDashboardTimerBarBinding)?.chTimerValue?.stop()
        }
        super.onDestroyView()
    }

    // ==================== 顶部：头像、名字、月龄 ====================

    private fun setupHeader(baby: BabyInfo?) {
        val name = baby?.name?.takeIf { it.isNotBlank() } ?: getString(CommonR.string.no_baby_yet)
        val age = baby?.let {
            val zone = ZoneId.systemDefault()
            BabyAgePolicy.age(it.birthDate, LocalDate.now(zone), zone).format(requireContext())
        }
        // 首页头部表达「当前宝宝」而不是页面标题；点按打开抽屉，承接宝宝切换与其他入口。
        // 抽屉常驻（≥840dp）时宝宝切换就在侧栏里：去掉头像，名字和月龄照常显示，不可点。
        val host = activity as? MainActivity
        if (host?.permanentDrawer == true) {
            binding.toolbar.showIdentityTitle(name, age, showAvatar = false)
        } else {
            binding.toolbar.showIdentityTitle(name, age, getString(CommonR.string.drawer_open_action)) {
                host?.openDrawer()
            }
        }
        binding.toolbar.hideAction()
    }

    // ==================== 页面状态 ====================

    private fun renderDashboardState(state: DashboardUiState) {
        when (state) {
            DashboardUiState.Loading -> {
                showDashboardContent(false)
                binding.pageState.showLoading(CommonR.string.loading)
            }
            DashboardUiState.NoBaby -> {
                content = null
                // 头部只跟当前宝宝走：这个状态可能晚于新宝宝到达（首次启动、导入后换根页面）。
                setupHeader(mainVm.currentBaby.value)
                showDashboardContent(false)
                binding.pageState.showMessage(
                    message = getString(CommonR.string.no_baby_yet),
                    actionText = getString(CommonR.string.add_baby),
                    onAction = { mainVm.navigateTo(NavTarget.BabyInfo.create()) }
                )
            }
            DashboardUiState.Error -> {
                showDashboardContent(false)
                binding.pageState.showMessage(
                    message = getString(CommonR.string.data_load_failed),
                    actionText = getString(CommonR.string.retry),
                    onAction = vm::onVisible
                )
            }
            is DashboardUiState.Content -> {
                content = state
                binding.pageState.hide()
                showDashboardContent(true)
                renderStatus(state)
                renderPrediction(state)
                renderRecent(state)
                reopenPendingDialog()
                runPendingQuickEntry()
            }
        }
    }

    /** 重建前开着的面板：内容到了才知道预测和上次的喂养方式；情况已经变了（如已开始计时）就不再弹。 */
    private fun reopenPendingDialog() {
        val key = pendingDialogKey ?: return
        val args = pendingDialogArgs
        pendingDialogKey = null
        pendingDialogArgs = null
        when (key) {
            DIALOG_PREDICTION -> showPredictionSheet()
            DIALOG_DIAPER -> showDiaperSheet(args)
            DIALOG_FORMULA -> showFormulaSheet(args)
            DIALOG_OTHER -> showOtherRecordsSheet(OtherRecordsSheet.Data.from(args))
            DIALOG_EVENT_FORM -> showEventForm(args)
            DIALOG_FEEDING_SIDE -> {
                val data = content?.data ?: return
                val action = FeedingQuickStartPolicy.resolve(data.lastFeedingType, data.ongoingFeedingState != null)
                if (action is FeedingQuickStartPolicy.Action.ChooseSide) showSideChooser(action, data)
            }
        }
    }

    private fun showDashboardContent(show: Boolean) {
        binding.contentScroll.visibility = if (show) View.VISIBLE else View.GONE
    }

    // ==================== 状态卡上部：现在 ====================

    private fun renderStatus(state: DashboardUiState.Content) {
        val mapped = DashboardStatusMapper.map(state.data, state.nowMillis)
        status = mapped
        val label = statusLabel(mapped.headline)
        binding.tvStatusLabel.text = label
        binding.tvStatusLabel.isVisible = label.isNotEmpty()
        binding.tvTodaySlept.isVisible = mapped.todaySleepMinutes != null
        mapped.todaySleepMinutes?.let {
            binding.tvTodaySlept.text = getString(R.string.dashboard_today_slept_format, compactDuration(it))
        }
        renderStatusValue(mapped.headline)
        bindAction(mapped.action)
        renderTimerBars(mapped.bars)
    }

    private fun statusLabel(headline: Headline): String = when (headline) {
        is Headline.Awake -> dotPair(getString(R.string.dashboard_state_awake),
            getString(R.string.dashboard_woke_at_format, clockTime(headline.wokeAt)))
        is Headline.SinceFeeding -> getString(R.string.dashboard_since_last_feeding)
        Headline.Empty -> ""
        is Headline.Timing -> when (headline.state) {
            OngoingState.RUNNING -> when (headline.kind) {
                Kind.SLEEP -> dotPair(getString(R.string.dashboard_state_asleep),
                    getString(R.string.dashboard_fell_asleep_at_format, clockTime(headline.startAt)))
                else -> dotPair(getString(R.string.dashboard_state_feeding), headline.side?.let(::sideText)
                    ?: getString(R.string.dashboard_started_at_format, clockTime(headline.startAt)))
            }
            else -> dotPair(kindName(headline.kind, null), stateText(headline.state))
        }
    }

    /** 大号时长：醒着、距上次喂奶按分钟显示；计时中由 Chronometer 走秒，暂停、待保存、待核对停在已计时长。 */
    private fun renderStatusValue(headline: Headline) {
        val chronometer = binding.chStatusTimer
        val running = headline is Headline.Timing && headline.state == OngoingState.RUNNING
        binding.btnFirstFeeding.isVisible = headline == Headline.Empty
        chronometer.isVisible = running
        binding.tvStatusValue.isVisible = !running && headline != Headline.Empty
        if (running) {
            startChronometer(chronometer, (headline as Headline.Timing).durationMillis)
            return
        }
        chronometer.stop()
        binding.tvStatusValue.text = when (headline) {
            is Headline.Awake -> emphasizeDigits(elapsedText(headline.elapsedMillis))
            is Headline.SinceFeeding -> emphasizeDigits(elapsedText(headline.elapsedMillis))
            is Headline.Timing -> DurationFormatUtils.formatTimerClock(headline.durationMillis)
            Headline.Empty -> ""
        }
    }

    private fun bindAction(action: Action) {
        val (textRes, iconRes) = when (action) {
            Action.StartSleep -> CommonR.string.timer_action_start_sleep to CommonR.drawable.ic_sym_moon
            is Action.Finish -> if (action.kind == Kind.SLEEP) CommonR.string.timer_action_wake to CommonR.drawable.ic_sym_sun
                else CommonR.string.timer_action_end to CommonR.drawable.ic_sym_check
            is Action.GoSave -> CommonR.string.timer_action_go_save to CommonR.drawable.ic_sym_pencil
            is Action.GoReview -> CommonR.string.timer_action_go_review to CommonR.drawable.ic_sym_clock_4
        }
        binding.btnStatusAction.setText(textRes)
        binding.btnStatusAction.setIconResource(iconRes)
    }

    private fun onStatusAction() {
        when (val action = status?.action ?: return) {
            Action.StartSleep -> {
                BabyCareHaptics.perform(binding.btnStatusAction, BabyCareHaptics.Moment.CONFIRM)
                vm.startSleep()
            }
            is Action.Finish -> {
                BabyCareHaptics.perform(binding.btnStatusAction, BabyCareHaptics.Moment.CONFIRM)
                vm.finishTimer(action.kind.recordKind())
            }
            is Action.GoSave -> openTimer(action.kind, null)
            is Action.GoReview -> openTimer(action.kind, null)
        }
    }

    /** 点状态卡主体进对应记录页：计时中回到计时，醒着补记睡眠，只记过喂奶时回喂奶页，还没有记录时先记喂奶。 */
    private fun openStatusRecord() {
        when (val headline = status?.headline ?: return) {
            is Headline.Timing -> openTimer(headline.kind, null)
            is Headline.Awake -> mainVm.navigateTo(NavTarget.SleepRecord())
            is Headline.SinceFeeding, Headline.Empty -> mainVm.navigateTo(NavTarget.FeedingRecord())
        }
    }

    // ==================== 并发计时横条 ====================

    private fun renderTimerBars(bars: List<DashboardStatusMapper.TimerBar>) {
        val container = binding.timerBars
        container.isVisible = bars.isNotEmpty()
        while (container.childCount > bars.size) {
            (container.getChildAt(container.childCount - 1).tag as? ItemDashboardTimerBarBinding)?.chTimerValue?.stop()
            container.removeViewAt(container.childCount - 1)
        }
        val gap = resources.getDimensionPixelSize(CommonR.dimen.content_gap_medium)
        bars.forEachIndexed { index, bar ->
            val item = container.getChildAt(index)?.tag as? ItemDashboardTimerBarBinding
                ?: ItemDashboardTimerBarBinding.inflate(layoutInflater, container, false).also { created ->
                    created.root.tag = created
                    created.root.clipToOutline = true
                    container.addView(created.root, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = gap })
                }
            bindTimerBar(item, bar)
        }
    }

    private fun bindTimerBar(item: ItemDashboardTimerBarBinding, bar: DashboardStatusMapper.TimerBar) {
        val (tone, icon) = when (bar.kind) {
            Kind.FEEDING -> CategoryIconView.Tone.FEEDING to CommonR.drawable.ic_cat_feeding
            Kind.SLEEP -> CategoryIconView.Tone.SLEEP to CommonR.drawable.ic_cat_sleep
            Kind.EVENT -> if (bar.eventType?.let(EventType::getCategory) == EventType.CATEGORY_CARE)
                CategoryIconView.Tone.CARE to CommonR.drawable.ic_cat_care
                else CategoryIconView.Tone.ACTIVITY to CommonR.drawable.ic_cat_activity
        }
        item.ivTimerCategory.tone = tone
        item.ivTimerCategory.setImageResource(icon)
        val title = getString(CommonR.string.timer_bar_format, kindName(bar.kind, bar.eventType))
        val detail = when (bar.state) {
            OngoingState.RUNNING -> bar.side?.let(::sideText)
            else -> stateText(bar.state)
        }
        item.tvTimerTitle.text = detail?.let { dotPair(title, it) } ?: title
        if (bar.state == OngoingState.RUNNING) {
            startChronometer(item.chTimerValue, bar.durationMillis)
        } else {
            item.chTimerValue.stop()
            item.chTimerValue.text = DurationFormatUtils.formatTimerClock(bar.durationMillis)
        }
        item.root.setOnClickListener { openTimer(bar.kind, bar.eventType) }
    }

    // ==================== 状态卡底部：接下来（预测带） ====================

    private fun renderPrediction(state: DashboardUiState.Content) {
        val mapped = DashboardPredictionMapper.map(state.data, state.nowMillis)
        band = mapped
        val items = mapped.items
        binding.predictionBand.isVisible = items.isNotEmpty() || mapped.needMoreRecords
        binding.predictionBand.isClickable = items.isNotEmpty()
        binding.predictionBand.isFocusable = items.isNotEmpty()
        binding.predictionColumns.isVisible = items.size >= 2
        binding.predictionSingle.isVisible = items.size == 1
        binding.tvPredictionNeedMore.isVisible = items.isEmpty() && mapped.needMoreRecords
        when (items.size) {
            0 -> Unit
            1 -> {
                val item = items.first()
                binding.vSingleDot.backgroundTintList = ColorStateList.valueOf(categoryColor(item.kind))
                binding.tvSingleLabel.setText(predictionLabel(item.kind))
                binding.tvSingleRange.text = rangeText(item)
                binding.tvSingleCountdown.text = countdownText(item.countdown)
            }
            else -> {
                bindPredictionColumn(binding.predictFirst, items[0])
                bindPredictionColumn(binding.predictSecond, items[1])
            }
        }
        // 预测带作为一个读屏焦点：有预测时屏蔽内部子节点并声明点击动作；空/待积累态不注册无效点击动作。
        if (items.isNotEmpty()) {
            binding.predictionColumns.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            binding.predictionSingle.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            ViewCompat.replaceAccessibilityAction(
                binding.predictionBand,
                AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
                getString(R.string.dashboard_prediction_details)
            ) { _, _ -> showPredictionSheet(); true }
        } else {
            ViewCompat.removeAccessibilityAction(
                binding.predictionBand,
                AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK.id
            )
        }
        binding.predictionBand.contentDescription = items.joinToString("；") {
            listOf(getString(predictionLabel(it.kind)), rangeText(it), countdownText(it.countdown)).joinToString("，")
        }.ifEmpty { null }
    }

    private fun bindPredictionColumn(column: ItemDashboardPredictionBinding, item: DashboardPredictionMapper.Item) {
        column.vPredictDot.backgroundTintList = ColorStateList.valueOf(categoryColor(item.kind))
        column.tvPredictLabel.setText(predictionLabel(item.kind))
        column.tvPredictRange.text = rangeText(item)
        column.tvPredictCountdown.text = countdownText(item.countdown)
    }

    private fun showPredictionSheet() {
        val items = band?.items?.takeIf { it.isNotEmpty() } ?: return
        dialogs.show(DIALOG_PREDICTION) { PredictionInfoSheet.show(requireContext(), items.map { item ->
            val prediction = item.prediction
            val basis = if (DashboardPredictionMapper.isAgeBased(prediction)) getString(CommonR.string.prediction_evidence_default)
                else getString(CommonR.string.prediction_evidence_samples, prediction.evidenceCount)
            val confidence = when {
                DashboardPredictionMapper.isAgeBased(prediction) -> null
                prediction.confidence >= 0.8f -> getString(R.string.prediction_confidence_high)
                prediction.confidence >= DashboardPredictionMapper.WEAK_CONFIDENCE -> getString(R.string.prediction_confidence_medium)
                else -> getString(R.string.prediction_confidence_low)
            }
            PredictionInfoSheet.Row(getString(predictionLabel(item.kind)), categoryColor(item.kind), rangeText(item),
                confidence?.let { dotPair(basis, it) } ?: basis)
        }) }
    }

    // ==================== 最近：喂奶、尿布、其他记录 ====================

    private fun setupRecentRows() {
        with(binding.rowFeeding) {
            ivRecordCategory.tone = CategoryIconView.Tone.FEEDING
            ivRecordCategory.setImageResource(CommonR.drawable.ic_cat_feeding)
            tvRecordTitle.setText(CommonR.string.category_feeding_name)
            btnRecordAdd.contentDescription = getString(R.string.dashboard_add_feeding)
            root.setOnClickListener { mainVm.navigateTo(NavTarget.FeedingRecord()) }
            btnRecordAdd.setOnGuardedClickListener { onFeedingAdd() }
        }
        with(binding.rowDiaper) {
            ivRecordCategory.tone = CategoryIconView.Tone.DIAPER
            ivRecordCategory.setImageResource(CommonR.drawable.ic_cat_diaper)
            tvRecordTitle.setText(CommonR.string.diaper)
            btnRecordAdd.contentDescription = getString(R.string.dashboard_add_diaper)
            // 点行和「+」都打开一键尿布面板：换尿布最频繁，两步内记完。
            root.setOnGuardedClickListener { showDiaperSheet(null) }
            btnRecordAdd.setOnGuardedClickListener { showDiaperSheet(null) }
        }
        with(binding.rowOther) {
            ivRecordCategory.tone = CategoryIconView.Tone.OTHER
            ivRecordCategory.setImageResource(CommonR.drawable.ic_cat_other)
            tvRecordTitle.setText(R.string.dashboard_other_records)
            tvRecordSince.visibility = View.GONE
            tvRecordSummary.setText(R.string.dashboard_other_records_hint)
            btnRecordAdd.visibility = View.GONE
            ivRecordChevron.visibility = View.VISIBLE
            // 点开「其他记录」分组面板：常用 4 项置顶 + 6 大类。
            root.setOnClickListener { vm.openOtherRecords() }
        }
    }

    private fun renderRecent(state: DashboardUiState.Content) {
        val data = state.data
        val noRecord = getString(R.string.dashboard_no_record_yet)
        with(binding.rowFeeding) {
            val ongoingState = data.ongoingFeedingState
            if (ongoingState != null) {
                tvRecordSince.isVisible = true
                tvRecordSince.text = stateText(ongoingState)
            } else {
                bindSince(tvRecordSince, data.lastFeedingEndTime, state.nowMillis)
            }
            val count = getString(CommonR.string.today_count, data.feedingCount)
            tvRecordSummary.text = when {
                data.lastFeedingEndTime == null && data.feedingCount == 0 && ongoingState == null -> noRecord
                // 仅有一条尚未保存的进行中喂奶时，不出现「今日 0 次 · 5分」的矛盾表述。
                data.feedingCount == 0 && ongoingState != null ->
                    if (data.displayFeedingMinutes > 0L) getString(CommonR.string.timer_total_format, compactDuration(data.displayFeedingMinutes))
                    else count
                // 当天有瓶喂时显示奶量，否则显示喂奶总时长。
                data.hasBottleToday -> dotPair(count, feedingAmountText(data.todayMilkMl))
                // 总时长不足 1 分钟（或只有辅食这类不计时的记录）只写次数，不写「0分」
                data.displayFeedingMinutes == 0L || data.feedingCount == 0 -> count
                else -> dotPair(count, compactDuration(data.displayFeedingMinutes))
            }
        }
        with(binding.rowDiaper) {
            bindSince(tvRecordSince, data.lastDiaperTime, state.nowMillis)
            tvRecordSummary.text = if (data.lastDiaperTime == null) noRecord else {
                val count = getString(CommonR.string.today_count, data.diaperCount)
                if (data.diaperCount == 0) count
                else dotPair(count, getString(CommonR.string.diaper_wet_dirty_format, data.diaperWetCount, data.diaperDirtyCount))
            }
        }
        binding.rowTodayRecords.value = getString(CommonR.string.record_count_format, data.todayRecordCount)
    }

    /** 主行「喂奶 · 13分钟前」的距上次；没有记录时隐藏，副行说明「还没有记录」。 */
    private fun bindSince(view: android.widget.TextView, time: Long?, nowMillis: Long) {
        view.isVisible = time != null
        if (time != null) view.text = DateUtils.getTimeDifference(requireContext(), time, nowMillis)
    }

    // ==================== App 外入口 ====================

    /**
     * 小组件、快捷方式、磁贴和提醒按钮交给首页的动作：等首页内容按那个宝宝加载好再执行，执行一次就清掉。
     * 首页可能被别的页面盖着（同一个宝宝时页面栈不动）：面板照样弹在最上面，要看结果的动作会打开对应页面。
     * 喂奶页 / 睡眠页不叠两层：栈顶已是新建或计时页时什么都不做，页面里没保存的输入保持原样；
     * 栈顶是同类的编辑页时先关掉它再开始（见 [leaveSameKindEditPage]）。
     */
    private fun runPendingQuickEntry() {
        val pending = mainVm.pendingQuickEntry.value ?: return
        val state = content ?: return
        if (state.babyId != pending.babyId) return
        mainVm.consumeQuickEntry()
        val top = mainVm.navStack.value.top
        when (pending.entry) {
            QuickEntry.START_FEEDING -> when {
                top is NavTarget.FeedingRecord && top.editRecordId == null -> Unit
                top is NavTarget.FeedingRecord && !leaveSameKindEditPage() -> Unit
                else -> startFeedingFromOutside(state.data)
            }
            QuickEntry.RECORD_DIAPER -> showDiaperSheet(null)
            QuickEntry.START_SLEEP -> when {
                top is NavTarget.SleepRecord && top.editRecordId == null -> Unit
                top is NavTarget.SleepRecord && !leaveSameKindEditPage() -> Unit
                state.data.ongoingSleepState != null -> openTimer(Kind.SLEEP, null)
                else -> vm.startSleep(openPage = isHidden)
            }
            else -> Unit
        }
    }

    /**
     * 喂奶页、睡眠页共用 Activity 级的 ViewModel，同类页面叠两层时，上层的保存结果会先被下层编辑页消费，
     * 上层保存后关不掉。所以先关掉栈顶的同类编辑页；它有没保存的修改时交给它确认（「放弃这次修改？」），
     * 这次入口不再继续，返回 false。
     */
    private fun leaveSameKindEditPage(): Boolean {
        val host = activity as? MainActivity ?: return false
        if (host.askTopPageToConfirmLeaving()) return false
        mainVm.navigateBack()
        return true
    }

    /**
     * App 外的「开始喂奶」：和首页「+」同一条分发规则（[FeedingQuickStartPolicy]），只是母乳 / 混合打开喂奶页选左右侧
     * （方案：App 外不猜侧别，到页面里选），配方奶照样弹奶量面板。
     */
    private fun startFeedingFromOutside(data: DashboardData) {
        when (val action = FeedingQuickStartPolicy.resolve(data.lastFeedingType, data.ongoingFeedingState != null)) {
            FeedingQuickStartPolicy.Action.ResumeTimer -> openTimer(Kind.FEEDING, null)
            is FeedingQuickStartPolicy.Action.OpenForm ->
                if (action.feedingType == FeedingType.FORMULA.type) showFormulaSheet(null)
                else mainVm.navigateTo(NavTarget.FeedingRecord(preSelectedType = action.feedingType))
            is FeedingQuickStartPolicy.Action.ChooseSide ->
                mainVm.navigateTo(NavTarget.FeedingRecord(preSelectedType = action.feedingType))
        }
    }

    // ==================== 「+」与一次性结果 ====================

    private fun onFeedingAdd() {
        val data = content?.data ?: return
        when (val action = FeedingQuickStartPolicy.resolve(data.lastFeedingType, data.ongoingFeedingState != null)) {
            FeedingQuickStartPolicy.Action.ResumeTimer -> openTimer(Kind.FEEDING, null)
            // 配方奶在首页面板里补记一瓶；辅食和其他打开喂奶页对应方式的表单。
            is FeedingQuickStartPolicy.Action.OpenForm ->
                if (action.feedingType == FeedingType.FORMULA.type) showFormulaSheet(null)
                else mainVm.navigateTo(NavTarget.FeedingRecord(preSelectedType = action.feedingType))
            is FeedingQuickStartPolicy.Action.ChooseSide -> showSideChooser(action, data)
        }
    }

    /** 母乳类开始计时前选左右侧，标出上次用的一侧。 */
    private fun showSideChooser(action: FeedingQuickStartPolicy.Action.ChooseSide, data: DashboardData) {
        val lastUsed = getString(CommonR.string.feeding_side_last_used)
        dialogs.show(DIALOG_FEEDING_SIDE) { BabyCareActionSheet.show(
            requireContext(),
            getString(CommonR.string.feeding_start_side_title),
            listOf(
                SheetAction(DashboardData.Side.LEFT, getString(CommonR.string.side_left_option),
                    lastUsed.takeIf { data.lastFeedingSide == DashboardData.Side.LEFT }),
                SheetAction(DashboardData.Side.RIGHT, getString(CommonR.string.side_right_option),
                    lastUsed.takeIf { data.lastFeedingSide == DashboardData.Side.RIGHT })
            )
        ) { side -> vm.startFeeding(action.feedingType, side) } }
    }

    /**
     * 一键尿布面板：点一下保存（首页出现「已记录 小便 · 撤销」），长按打开尿布小表单补充颜色、性状和量。
     * [state] 是重建前面板里选好的时间和时间滚轮是否开着。
     */
    private fun showDiaperSheet(state: Bundle?) {
        val data = content?.data ?: return
        var sheet: DiaperQuickSheet? = null
        dialogs.show(DIALOG_DIAPER, argsProvider = { sheet?.state() }) {
            DiaperQuickSheet.show(requireContext(), state, data.lastDiaperTimes,
                onRecord = { type, time -> vm.addDiaper(type, time) },
                onDetails = { type, time -> vm.otherRecords.openDiaperDetails(type, time) }
            ).also { sheet = it }
        }
    }

    /** 配方奶面板：预填上次奶量和常用量，「保存」后首页出现「已记录 配方奶 120 ml · 撤销」。 */
    private fun showFormulaSheet(state: Bundle?) {
        val data = content?.data ?: return
        var sheet: FormulaQuickSheet? = null
        dialogs.show(DIALOG_FORMULA, argsProvider = { sheet?.state() }) {
            FormulaQuickSheet.show(requireContext(), state, data.formulaHistory) { input -> vm.addFormula(input) }
                .also { sheet = it }
        }
    }

    /** 「其他记录」分组面板：点一项先收起面板，计时类进计时页，其余打开小表单。 */
    private fun showOtherRecordsSheet(data: OtherRecordsSheet.Data?) {
        data ?: return
        var sheet: OtherRecordsSheet? = null
        dialogs.show(DIALOG_OTHER, argsProvider = { sheet?.state() }) {
            OtherRecordsSheet.show(requireContext(), data) { type -> vm.pickOtherRecord(type) }.also { sheet = it }
        }
    }

    /** 小表单（含尿布的补充详情）：保存后首页出现「已记录 体温 · 撤销」。[args] 是打开参数或重建前的表单内容。 */
    private fun showEventForm(args: Bundle?) {
        args ?: return
        var sheet: EventFormSheet? = null
        dialogs.show(DIALOG_EVENT_FORM, argsProvider = { sheet?.state() }) {
            EventFormSheet.show(requireContext(), args, EventFormSheet.Callbacks(
                onSave = { record -> vm.saveEventRecord(record) },
                onDelete = { record -> vm.otherRecords.delete(record) }
            )).also { sheet = it }
        }
    }

    private fun handleOtherResult(result: OtherRecordsController.Result) {
        val activity = activity ?: return
        when (result) {
            is OtherRecordsController.Result.OpenSheet -> showOtherRecordsSheet(result.data)
            is OtherRecordsController.Result.OpenTimer -> mainVm.navigateTo(NavTarget.EventRecord(eventType = result.type))
            is OtherRecordsController.Result.OpenForm -> showEventForm(result.form.toBundle())
            is OtherRecordsController.Result.Added -> RecordFeedback.showAdded(activity, result.record)
            is OtherRecordsController.Result.Edited -> RecordFeedback.showEdited(activity, result.before, result.after)
            is OtherRecordsController.Result.Deleted ->
                RecordFeedback.showDeleted(activity, RecordUndo.RestoreDeleted(result.deleted))
            is OtherRecordsController.Result.Failed ->
                BabyCareSnackbar.show(activity.findViewById(android.R.id.content), getString(result.messageRes))
        }
    }

    private fun handleEvent(event: DashboardViewModel.Event) {
        val activity = activity ?: return
        when (event) {
            is DashboardViewModel.Event.Saved -> {
                val name = if (event.kind == TimerRecordKind.SLEEP) getString(CommonR.string.sleeping)
                    else getString(FeedingType.fromType(event.feedingType).displayNameResId)
                RecordFeedback.showTimerSaved(activity, name, event.durationMs,
                    RecordUndo.ContinueTimer(event.kind, event.babyId, event.recordId))
            }
            is DashboardViewModel.Event.Added -> RecordFeedback.showAdded(activity, event.record)
            is DashboardViewModel.Event.OpenTimer -> openTimer(
                if (event.kind == TimerRecordKind.SLEEP) Kind.SLEEP else Kind.FEEDING, null)
            is DashboardViewModel.Event.Failed -> BabyCareSnackbar.show(activity.findViewById(android.R.id.content),
                getString(event.messageRes))
        }
    }

    private fun openTimer(kind: Kind, eventType: Int?) {
        mainVm.navigateTo(when (kind) {
            Kind.FEEDING -> NavTarget.FeedingRecord()
            Kind.SLEEP -> NavTarget.SleepRecord()
            Kind.EVENT -> NavTarget.EventRecord(eventType = eventType)
        })
    }

    // ==================== 文案与格式 ====================

    private fun Kind.recordKind(): TimerRecordKind = when (this) {
        Kind.FEEDING -> TimerRecordKind.FEEDING
        Kind.SLEEP -> TimerRecordKind.SLEEP
        Kind.EVENT -> TimerRecordKind.EVENT
    }

    private fun kindName(kind: Kind, eventType: Int?): String = when (kind) {
        Kind.FEEDING -> getString(CommonR.string.category_feeding_name)
        Kind.SLEEP -> getString(CommonR.string.sleeping)
        Kind.EVENT -> eventType?.let(EventSubtype::fromType)?.let { getString(it.nameResId) }
            ?: getString(CommonR.string.event_category_activity)
    }

    private fun stateText(state: OngoingState): String = getString(when (state) {
        OngoingState.RUNNING -> CommonR.string.timer_state_running
        OngoingState.PAUSED -> CommonR.string.timer_state_paused
        OngoingState.STOPPED -> CommonR.string.timer_state_pending_save
        OngoingState.NEEDS_REVIEW -> CommonR.string.timer_state_needs_review
    })

    private fun sideText(side: DashboardData.Side): String =
        getString(if (side == DashboardData.Side.LEFT) CommonR.string.left_side else CommonR.string.right_side)

    private fun dotPair(first: String, second: String): String = getString(CommonR.string.dot_pair_format, first, second)

    private fun clockTime(millis: Long): String = android.text.format.DateFormat.getTimeFormat(requireContext()).format(Date(millis))

    private fun rangeText(item: DashboardPredictionMapper.Item): String = getString(CommonR.string.time_range_format,
        clockTime(item.prediction.earliestTime.time), clockTime(item.prediction.latestTime.time))

    private fun predictionLabel(kind: DashboardPredictionMapper.Kind): Int =
        if (kind == DashboardPredictionMapper.Kind.SLEEP) R.string.dashboard_predict_nap else R.string.dashboard_predict_feeding

    private fun categoryColor(kind: DashboardPredictionMapper.Kind): Int = ContextCompat.getColor(requireContext(),
        if (kind == DashboardPredictionMapper.Kind.SLEEP) CommonR.color.category_sleep else CommonR.color.category_feeding)

    /** 预测倒计时：数到窗口开始，向上取整到分钟，窗口开始前不会出现「0分钟后」。 */
    private fun countdownText(countdown: Countdown): String = when (countdown) {
        is Countdown.Before -> {
            val minutes = (countdown.millis + TimeUnit.MINUTES.toMillis(1) - 1) / TimeUnit.MINUTES.toMillis(1)
            val hours = minutes / 60
            val rest = minutes % 60
            when {
                hours == 0L -> getString(CommonR.string.relative_time_minutes_later_format, minutes)
                rest == 0L -> getString(CommonR.string.relative_time_hours_later_format, hours)
                else -> getString(CommonR.string.relative_time_hours_minutes_later_format, hours, rest)
            }
        }
        Countdown.Now -> getString(CommonR.string.prediction_countdown_now)
        Countdown.Overdue -> getString(CommonR.string.prediction_countdown_overdue)
        Countdown.AgeBased -> getString(R.string.prediction_basis_age)
        Countdown.Weak -> getString(R.string.prediction_basis_weak)
    }

    /** 状态卡右上和「最近」副行的紧凑时长：9小时5分 / 9h 5m。 */
    private fun compactDuration(minutes: Long): String = DurationText.compactMinutes(requireContext(), minutes)

    /** 大号时长：不到 1 天按「42分钟 / 1小时25分」，满 1 天改按天，长时间没记录时不显示四位小时数。 */
    private fun elapsedText(millis: Long): String =
        if (millis >= TimeUnit.DAYS.toMillis(1)) getString(CommonR.string.summary_duration_days_compact, TimeUnit.MILLISECONDS.toDays(millis))
        else DateUtils.formatDuration(requireContext(), millis)

    /** 今日奶量「680 ml」：按设置的单位换算，带单位。 */
    private fun feedingAmountText(ml: Int): String = RecordLabels.feedingAmount(requireContext(), ml)

    /** 大号时长里数字用大字，单位用正文二级样式（「42分钟」的「分钟」），各语言的单位都按非数字处理。 */
    private fun emphasizeDigits(text: String): CharSequence {
        val spannable = SpannableString(text)
        var index = 0
        while (index < text.length) {
            if (text[index].isDigit()) {
                index++
                continue
            }
            val start = index
            while (index < text.length && !text[index].isDigit()) index++
            spannable.setSpan(TextAppearanceSpan(requireContext(), CommonR.style.TextAppearance_BabyCare_Body2),
                start, index, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return spannable
    }

    /** Chronometer 以开机时钟为基准走秒；每次渲染按最新时长重新对齐，暂停扣除的时间不会算进去。 */
    private fun startChronometer(chronometer: Chronometer, durationMillis: Long) {
        chronometer.base = SystemClock.elapsedRealtime() - durationMillis.coerceAtLeast(0L)
        chronometer.start()
    }
}
