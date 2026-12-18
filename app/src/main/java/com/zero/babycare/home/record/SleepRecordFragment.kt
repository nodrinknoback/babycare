package com.zero.babycare.home.record

import android.os.Bundle
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.activityViewModels
import com.google.android.material.button.MaterialButton
import com.google.gson.Gson
import com.zero.babycare.MainActivity
import com.zero.babycare.MainViewModel
import com.zero.babycare.databinding.FragmentSleepRecordBinding
import com.zero.babycare.home.record.timer.TimerSectionView
import com.zero.babycare.home.record.timer.TimerTimesSheet
import com.zero.babycare.navigation.BackPressHandler
import com.zero.babycare.navigation.NavTarget
import com.zero.babycare.navigation.PageStackNavigator
import com.zero.babydata.domain.DurationBasis
import com.zero.babydata.domain.SleepWakeGaps
import com.zero.babydata.domain.TimerCalculations
import com.zero.babydata.domain.TimerMetadata
import com.zero.babydata.domain.TimerMetadataCodec
import com.zero.babydata.domain.TimerPart
import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.domain.TimerRecordSnapshot
import com.zero.babydata.domain.TimerSegment
import com.zero.babydata.domain.TimerStatus
import com.zero.babydata.entity.SleepRecord
import com.zero.common.R
import com.zero.common.ext.setOnGuardedClickListener
import com.zero.common.util.DurationText
import com.zero.components.base.applyNavigationBarOrImeMargin
import com.zero.components.dialog.BabyCareAlertDialog
import com.zero.components.dialog.BabyCareDateTimeSheet
import com.zero.components.dialog.DateTimeMode
import com.zero.components.dialog.DialogRestorer
import com.zero.components.motion.BabyCareHaptics
import com.zero.components.motion.BabyCareMotion
import com.zero.components.widget.BabyCareSnackbar
import com.zero.components.widget.CategoryIconView
import com.zero.components.widget.FormRowView
import com.zero.components.widget.ListRowView
import com.zero.components.widget.TimerRingView
import kotlinx.coroutines.flow.combine
import java.util.UUID
import com.zero.babycare.R as AppR

/**
 * 睡眠页（方案「喂奶与睡眠」，规则见 docs/ui-guidelines.md「记录与计时」）：计时优先，兼顾补记和历史编辑。
 *
 * - 计时以 Room 为准：[SleepRecordViewModel] 持续观察这个宝宝的睡眠计时，本页只画快照、发命令；离开页面计时继续。
 * - 计时中「夜间醒了」暂停、「再次入睡」继续，中间的清醒间隔不计入睡眠；有夜醒时环下显示一行摘要，点开看分段。
 * - 主按钮「醒了并保存」：不弹确认，出栈后胶囊提示里可「继续计时」。睡眠不设 2 小时那样的时长上限。
 * - 未开始时可展开「补记」，选入睡、醒来时间补一段已经结束的睡眠；备注收在「补充信息」里。
 * - 历史编辑：不显示计时环，改为入睡、醒来两行；计时记下的夜醒分段跟着起止时间预览。
 */
class SleepRecordFragment : TimerPageFragment<FragmentSleepRecordBinding>(), BackPressHandler {

    // 保存在 ViewModel 里进行，离开页面后要继续完成：作用域放在 Activity 上。
    private val vm by activityViewModels<SleepRecordViewModel>()
    private val mainVm by activityViewModels<MainViewModel>()
    private val dialogs = DialogRestorer()
    private var timesSheet: TimerTimesSheet? = null
    private var pendingDialog: Pair<String, Bundle?>? = null

    // 页面栈里每次打开都是新实例，中途不换宝宝和目标。
    private var babyId: Int? = null
    private var editRecordId: Int? = null
    private val isEdit get() = editRecordId != null
    private var editingRecord: SleepRecord? = null
    private var draftId = UUID.randomUUID().toString()

    private var backfillOpen = false
    /** 补记的入睡时间；没选之前为空，保存时提示去选。 */
    private var backfillStart: Long? = null
    /** 补记的醒来时间；为空表示「现在」（刚醒）。 */
    private var backfillEnd: Long? = null
    private var editStart = 0L
    private var editEnd = 0L
    /** 「补充信息」已展开（点过，或备注本来就有内容）。 */
    private var moreInfoOpen = false
    /** 夜醒分段明细已展开。 */
    private var segmentsOpen = false
    private var renderedSegments: List<Pair<String, String>> = emptyList()
    /** 补记时用户选过时间或写了备注；计时本身已落库，不算。 */
    private var dirty = false
    private var programmatic = false
    /** 计时中的备注按会话回填一次，之后以页面输入为准。 */
    private var prefilledSession: String? = null
    private var lastInterceptsBack = false
    /** 这次会话已经保存（或删除）成功：离开时不再往计时草稿补写，旧快照可能还没被 Room 的新状态替换。 */
    private var committed = false

    override fun initView(view: View, savedInstanceState: Bundle?) {
        super.initView(view, savedInstanceState)
        binding.actionBar.applyNavigationBarOrImeMargin()
        val target = PageStackNavigator.targetOf(this) as? NavTarget.SleepRecord
        editRecordId = target?.editRecordId
        val stateBundle = savedInstanceState ?: consumeNightRecreateState()
        val restored = stateBundle?.getBundle(STATE_DRAFT)
        babyId = restored?.getInt(STATE_BABY)?.takeIf { it > 0 } ?: mainVm.getCurrentBabyInfo()?.babyId
        binding.toolbar.title = getString(R.string.sleeping)
        binding.toolbar.showBackButton { handleBack() }
        setupTimer()
        setupForms()
        BabyCareMotion.attachPressFeedback(binding.btnPrimary)
        BabyCareMotion.attachPressFeedback(binding.btnSecondary)
        binding.btnPrimary.setOnGuardedClickListener { onPrimary() }
        binding.btnSecondary.setOnGuardedClickListener { onSecondary() }
        binding.btnDestructive.setOnGuardedClickListener {
            if (busy()) return@setOnGuardedClickListener
            if (isEdit) deleteRecord() else confirmDiscardTimer()
        }
        if (restored != null) restoreDraft(restored)
        dialogs.restore(stateBundle) { key, args -> pendingDialog = key to args }

        val baby = babyId
        if (baby == null) {
            mainVm.navigateBack()
            return
        }
        observeData(baby)
        render()
    }

    override fun captureNightRecreateState(): Bundle? {
        if (view == null) return null
        return Bundle().also {
            it.putBundle(STATE_DRAFT, captureDraft())
            dialogs.save(it)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (view == null) return
        outState.putBundle(STATE_DRAFT, captureDraft())
        dialogs.save(outState)
    }

    override fun onStop() {
        super.onStop()
        persistTimerNote()
    }

    override fun onDestroyView() {
        dialogs.dismiss()
        timesSheet = null
        binding.timerSection.listener = null
        renderedSegments = emptyList()
        super.onDestroyView()
    }

    /** 被盖住期间没处理的保存结果，重新露出时补处理一次，免得一直挂着挡住之后的保存。 */
    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && view != null) onMutationState(vm.mutation.state.value)
    }

    // ---------------------------------------------------------------- 初始化

    private fun setupTimer() {
        with(binding.timerSection) {
            tone = CategoryIconView.Tone.SLEEP
            showSides = false
            // 睡眠不设时长上限：夜里一觉十几个小时是正常的。
            longThresholdMs = null
            ringStateLabels = mapOf(
                TimerRingView.State.RUNNING to getString(AppR.string.dashboard_state_asleep),
                TimerRingView.State.PAUSED to getString(AppR.string.dashboard_state_awake)
            )
            listener = object : TimerSectionView.Listener {
                override fun onStartAtClick() {
                    val snapshot = snapshot() ?: return
                    if (snapshot.status == TimerStatus.STOPPED) openTimes(snapshot.metadata.requiresReview)
                    else openTimerPicker(start = true)
                }

                override fun onSideClick(part: TimerPart) = Unit

                override fun onReviewClick() = openTimes(review = true)

                override fun onAdjustEndClick() = openTimerPicker(start = false)
            }
        }
        binding.btnBackfill.setOnClickListener {
            backfillOpen = true
            render()
        }
        binding.btnWakeSummary.setOnClickListener {
            segmentsOpen = !segmentsOpen
            render()
        }
        binding.btnMoreInfo.setOnClickListener {
            moreInfoOpen = true
            render()
            binding.rowNote.editText.requestFocus()
        }
    }

    private fun setupForms() {
        binding.rowStart.setOnClickListener { openFormPicker(DIALOG_START) }
        binding.rowEnd.setOnClickListener { openFormPicker(DIALOG_END) }
        binding.rowNote.editText.doAfterTextChanged {
            if (programmatic) return@doAfterTextChanged
            markDirty()
        }
    }

    private fun observeData(baby: Int) {
        if (isEdit) {
            observeRecordRead(vm.editedRecord, accepts = { it.recordId == editRecordId && it.draftId == draftId }) { _, record ->
                if (record == null || record.babyId != baby) {
                    mainVm.navigateBack()
                    return@observeRecordRead
                }
                val first = editingRecord == null
                editingRecord = record
                if (first) fillEdit(record)
                render()
                reopenPendingDialog()
            }
            if (editingRecord == null) vm.loadSleepRecordById(EditRecordKey(requireNotNull(editRecordId), baby, draftId))
            else reopenPendingDialog()
        } else {
            vm.observeTimer(baby)
            launchInLifecycle {
                combine(vm.timer.state, vm.timerLoaded) { state, loaded -> state to loaded }.collect { (state, loaded) ->
                    if (state.babyId != baby) return@collect
                    state.errorRes?.let {
                        showMessage(it)
                        vm.timer.clearError()
                    }
                    prefillFromSession(state.snapshot)
                    render()
                    timesSheet?.let { sheet -> state.snapshot?.let(sheet::update) ?: sheet.dismiss() }
                    if (loaded) reopenPendingDialog()
                }
            }
        }
        launchInLifecycle { vm.mutation.state.collect(::onMutationState) }
    }

    // ---------------------------------------------------------------- 渲染

    private fun snapshot(): TimerRecordSnapshot? =
        if (isEdit) null else vm.timer.state.value.takeIf { it.babyId == babyId }?.snapshot

    /** 计时命令写库中或正在保存：点击不响应（不变灰，免得毫秒级的写入让界面闪一下）。 */
    private fun busy(): Boolean = (!isEdit && vm.timer.state.value.busy) || vm.mutation.isPending

    private fun render() {
        if (view == null) return
        val snapshot = snapshot()
        val timing = snapshot != null
        // 第一次从 Room 读到计时状态前先不画计时区，免得在「未开始」和「睡着」之间闪一下。
        val ready = isEdit || vm.timerLoaded.value
        val editReady = isEdit && editingRecord != null
        with(binding) {
            timerSection.isVisible = ready && !isEdit
            timerSection.render(snapshot, interactive = !busy())

            btnBackfill.isVisible = ready && !isEdit && !timing && !backfillOpen
            groupTimes.isVisible = editReady || (ready && !isEdit && !timing && backfillOpen)
            if (groupTimes.isVisible) renderTimes() else tvTotal.isVisible = false

            val noteAvailable = if (isEdit) editReady else ready && (timing || backfillOpen)
            btnMoreInfo.isVisible = noteAvailable && !moreInfoOpen
            groupNote.isVisible = noteAvailable && moreInfoOpen
        }
        renderWakeSummary(snapshot, ready)
        renderActions(snapshot, ready)
        renderDestructive(snapshot)
        syncBackInterception()
    }

    private data class Action(val textRes: Int, val iconRes: Int?)

    private fun renderActions(snapshot: TimerRecordSnapshot?, ready: Boolean) {
        val save = Action(R.string.save, R.drawable.ic_sym_check)
        val wake = Action(R.string.timer_sleep_finish, R.drawable.ic_sym_sun)
        val review = Action(R.string.timer_action_go_review, R.drawable.ic_sym_clock_4)
        val start = Action(R.string.timer_action_start_sleep, R.drawable.ic_sym_moon)
        val (secondary, primary) = when {
            !ready -> null to null
            isEdit -> null to save.takeIf { editingRecord != null }
            snapshot?.status == TimerStatus.RUNNING -> Action(R.string.timer_sleep_awake, R.drawable.ic_sym_pause) to
                if (snapshot.metadata.requiresReview) review else wake
            snapshot?.status == TimerStatus.PAUSED -> Action(R.string.timer_sleep_again, R.drawable.ic_sym_moon) to
                if (snapshot.metadata.requiresReview) review else wake
            snapshot?.status == TimerStatus.STOPPED -> Action(R.string.timer_adjust_time, null) to
                if (snapshot.metadata.requiresReview) review else save
            snapshot != null -> null to null
            // 展开补记后主按钮是「保存」，「开始睡觉」留在次按钮。
            backfillOpen -> start to save
            else -> null to start
        }
        binding.actionBar.isVisible = primary != null || secondary != null
        bindAction(binding.btnSecondary, secondary)
        bindAction(binding.btnPrimary, primary)
    }

    private fun bindAction(button: MaterialButton, action: Action?) {
        button.isVisible = action != null
        action ?: return
        button.setText(action.textRes)
        button.icon = action.iconRes?.let { ContextCompat.getDrawable(button.context, it) }
    }

    private fun renderDestructive(snapshot: TimerRecordSnapshot?) {
        val label = when {
            isEdit && editingRecord != null -> R.string.delete_record
            snapshot != null -> R.string.timer_discard
            else -> null
        }
        binding.btnDestructive.isVisible = label != null
        label?.let(binding.btnDestructive::setText)
    }

    /** 补记和编辑的入睡、醒来两行，以及下面的「共 X」。 */
    private fun renderTimes() {
        val context = requireContext()
        val start = if (isEdit) editStart else backfillStart
        val end = if (isEdit) editEnd else backfillEnd
        binding.rowStart.value = start?.let { RecordTimeText.dayTime(context, it) }
        binding.rowEnd.value = end?.let { RecordTimeText.dayTime(context, it) } ?: getString(R.string.time_chip_now)
        val duration = totalDuration()
        binding.tvTotal.text = duration?.let { getString(R.string.timer_total_format, DurationText.compact(context, it)) }
        binding.tvTotal.isVisible = duration != null
    }

    /** 夜醒摘要「已扣清醒 1次 · 共 15分」和展开后的分段明细；没有夜醒时都不显示。 */
    private fun renderWakeSummary(snapshot: TimerRecordSnapshot?, ready: Boolean) {
        val metadata = when {
            !ready -> null
            isEdit -> editMetadata()?.getOrNull() ?: originalMetadata()
            else -> snapshot?.metadata
        }
        val gaps = SleepWakeGaps.of(metadata)
        val summary = binding.btnWakeSummary
        summary.isVisible = gaps.isNotEmpty()
        binding.groupSegments.isVisible = gaps.isNotEmpty() && segmentsOpen
        if (metadata == null || gaps.isEmpty()) return
        summary.text = getString(R.string.sleep_wake_summary_format, gaps.size, gapDuration(gaps.sumOf { it.durationMs }))
        summary.setIconResource(if (segmentsOpen) R.drawable.ic_sym_chevron_up else R.drawable.ic_sym_chevron_down)
        ViewCompat.setStateDescription(summary, getString(if (segmentsOpen) R.string.state_expanded else R.string.state_collapsed))
        if (segmentsOpen) renderSegments(metadata, snapshot?.status)
    }

    /** 分段明细：睡着、醒着交替，一段一行；进行中的最后一段写到「现在」，不逐秒刷新。 */
    private fun renderSegments(metadata: TimerMetadata, status: TimerStatus?) {
        // 使用容器自带的 Context，保证深夜调光重建为夜间主题时动态添加的行也沿用深色配色。
        val context = binding.groupSegments.context
        val asleep = getString(AppR.string.dashboard_state_asleep)
        val awake = getString(AppR.string.dashboard_state_awake)
        fun range(start: Long, end: Long?): String = getString(R.string.time_range_format, RecordTimeText.short(context, start),
            end?.let { RecordTimeText.short(context, it) } ?: getString(R.string.time_chip_now))
        fun closed(start: Long, end: Long): String =
            getString(R.string.dot_pair_format, range(start, end), gapDuration(end - start))

        val rows = mutableListOf<Pair<String, String>>()
        var previousEnd: Long? = null
        metadata.segments.forEach { segment ->
            previousEnd?.let { end -> if (segment.startAt > end) rows += awake to closed(end, segment.startAt) }
            val end = segment.endAt
            rows += asleep to if (end == null) range(segment.startAt, null) else closed(segment.startAt, end)
            previousEnd = end
        }
        // 暂停中（夜醒）：最后一段睡眠结束到现在都算醒着。
        if (status == TimerStatus.PAUSED) previousEnd?.let { rows += awake to range(it, null) }
        if (rows == renderedSegments) return
        renderedSegments = rows
        binding.groupSegments.removeAllViews()
        rows.forEach { (title, value) ->
            binding.groupSegments.addView(ListRowView(context).apply {
                isStatic = true
                this.title = title
                this.value = value
            })
        }
    }

    // ---------------------------------------------------------------- 数据回来

    /** 计时中的备注：每个计时会话从记录里回填一次，有内容就展开「补充信息」。 */
    private fun prefillFromSession(snapshot: TimerRecordSnapshot?) {
        val session = snapshot?.ref?.sessionId ?: return
        if (prefilledSession == session) return
        prefilledSession = session
        val note = snapshot.sleep?.note.orEmpty()
        programmatic = true
        binding.rowNote.value = note
        programmatic = false
        if (note.isNotBlank()) moreInfoOpen = true
    }

    private fun fillEdit(record: SleepRecord) {
        editStart = record.sleepStart
        editEnd = originalEnd(record)
        programmatic = true
        binding.rowNote.value = record.note
        programmatic = false
        if (record.note.isNotBlank()) moreInfoOpen = true
    }

    // ---------------------------------------------------------------- 计时命令

    private fun startSleep() {
        val baby = babyId ?: return
        BabyCareHaptics.perform(binding.btnPrimary, BabyCareHaptics.Moment.CONFIRM)
        val now = System.currentTimeMillis()
        // 补记时写了备注又改成直接开始：备注带进这次计时。
        val note = if (binding.groupNote.isVisible) noteOf() else ""
        backfillOpen = false
        backfillStart = null
        backfillEnd = null
        dirty = false
        vm.timer.startSleep(SleepRecord(babyId = baby, sleepStart = now, note = note, createdAt = now), automaticStart = true)
    }

    private fun onPrimary() {
        if (busy()) return
        val snapshot = snapshot()
        when {
            isEdit -> saveEdit()
            snapshot != null -> if (snapshot.metadata.requiresReview) openTimes(review = true) else saveTimer(snapshot)
            backfillOpen -> saveBackfill()
            else -> startSleep()
        }
    }

    private fun onSecondary() {
        if (busy()) return
        val snapshot = snapshot()
        if (snapshot == null) {
            if (!isEdit && backfillOpen) startSleep()
            return
        }
        when (snapshot.status) {
            TimerStatus.RUNNING -> vm.timer.pause()
            TimerStatus.PAUSED -> if (snapshot.metadata.requiresReview) openTimes(review = true) else vm.timer.resume()
            TimerStatus.STOPPED -> openTimes(review = snapshot.metadata.requiresReview)
            TimerStatus.COMPLETED -> Unit
        }
    }

    private fun confirmDiscardTimer() {
        val session = snapshot()?.ref?.sessionId ?: return
        dialogs.show(DIALOG_DISCARD_TIMER) {
            BabyCareAlertDialog.showConfirm(
                context = requireContext(),
                title = getString(R.string.timer_discard),
                content = getString(R.string.timer_discard_confirm),
                confirmText = getString(R.string.timer_discard),
                onConfirm = { if (snapshot()?.ref?.sessionId == session) vm.timer.discard() },
                isDestructive = true
            )
        }
    }

    // ---------------------------------------------------------------- 时间面板

    /** 计时中「开始于 ›」：直接弹滚轮，改完写库。 */
    private fun openTimerPicker(start: Boolean) {
        val snapshot = snapshot() ?: return
        val session = snapshot.ref.sessionId
        val now = System.currentTimeMillis()
        val segments = snapshot.metadata.segments
        dialogs.show(if (start) DIALOG_TIMER_START else DIALOG_TIMER_END) {
            BabyCareDateTimeSheet.show(
                context = requireContext(),
                title = getString(if (start) R.string.sleep_start_time else R.string.sleep_end_time),
                initialTime = if (start) snapshot.startAt else snapshot.endAt ?: now,
                mode = DateTimeMode.DAY_CHIP_TIME,
                minTime = if (start) null else segments.lastOrNull()?.startAt,
                // 入睡时间不能晚于第一段睡眠的结束（或现在），再晚就把已记下的片段吞掉了。
                maxTime = if (start) minOf(now, segments.firstOrNull()?.endAt ?: now) else now,
                onConfirm = { time ->
                    if (snapshot()?.ref?.sessionId == session) {
                        if (start) vm.timer.editStart(time) else vm.timer.editEnd(time)
                    }
                }
            )
        }
    }

    /** 待保存的「调整时间」和待核对的「核对」：入睡、醒来两行的面板。 */
    private fun openTimes(review: Boolean, state: Bundle? = null) {
        val snapshot = snapshot() ?: return
        val session = snapshot.ref.sessionId
        fun sameSession() = snapshot()?.ref?.sessionId == session
        var sheet: TimerTimesSheet? = null
        dialogs.show(DIALOG_TIMES, argsProvider = { (sheet?.state() ?: Bundle()).apply { putBoolean(ARG_REVIEW, review) } }) {
            TimerTimesSheet.show(requireContext(), review, snapshot, state, TimerTimesSheet.Callbacks(
                onEditStart = { if (sameSession()) vm.timer.editStart(it) },
                onEditEnd = { if (sameSession()) vm.timer.editEnd(it) },
                onConfirmReview = { if (sameSession()) vm.timer.acknowledgeReview() }
            )).also { opened ->
                sheet = opened
                timesSheet = opened
                opened.setOnDismissListener { if (timesSheet === opened) timesSheet = null }
            }
        }
    }

    /** 补记和编辑的入睡、醒来两行。 */
    private fun openFormPicker(key: String) {
        val now = System.currentTimeMillis()
        val start = key == DIALOG_START
        val currentStart = if (isEdit) editStart else backfillStart
        val currentEnd = if (isEdit) editEnd else backfillEnd ?: backfillNow(now)
        // 计时记下的夜醒分段：入睡不能晚于第一段睡眠的结束，醒来不能早于最后一段的开始。
        val segments = if (isEdit) originalSegments() else emptyList()
        dialogs.show(key) {
            BabyCareDateTimeSheet.show(
                context = requireContext(),
                title = getString(if (start) R.string.sleep_start_time else R.string.sleep_end_time),
                initialTime = if (start) currentStart ?: (currentEnd - DEFAULT_BACKFILL_MS) else currentEnd,
                mode = DateTimeMode.DAY_CHIP_TIME,
                minTime = if (start) null else listOfNotNull(currentStart, segments.lastOrNull()?.startAt).maxOrNull(),
                maxTime = if (start) listOfNotNull(currentEnd, segments.firstOrNull()?.endAt, now).min() else now,
                onConfirm = { time -> onFormTimePicked(key, time) }
            )
        }
    }

    private fun onFormTimePicked(key: String, time: Long) {
        if (key == DIALOG_START) {
            if (isEdit) editStart = time else backfillStart = time
            binding.rowStart.setError(null)
        } else {
            if (isEdit) editEnd = time else backfillEnd = time
            binding.rowEnd.setError(null)
        }
        markDirty()
        render()
    }

    private fun reopenPendingDialog() {
        val (key, args) = pendingDialog ?: return
        pendingDialog = null
        when (key) {
            DIALOG_TIMES -> openTimes(args?.getBoolean(ARG_REVIEW) == true, args)
            DIALOG_TIMER_START -> openTimerPicker(start = true)
            DIALOG_TIMER_END -> openTimerPicker(start = false)
            DIALOG_DISCARD_TIMER -> confirmDiscardTimer()
            DIALOG_DISCARD_CHANGES -> confirmDiscardChanges()
            DIALOG_START, DIALOG_END -> openFormPicker(key)
        }
    }

    // ---------------------------------------------------------------- 保存

    private fun target(baby: Int) = RecordMutationController.Target(
        draftId, baby, editRecordId, PageStackNavigator.targetOf(this) ?: NavTarget.SleepRecord(), NavTarget.Dashboard
    )

    private fun saveTimer(snapshot: TimerRecordSnapshot) {
        val baby = babyId ?: return
        val base = snapshot.sleep ?: return
        vm.save(base.copy(note = timerNote(base)), target(baby), sessionId = snapshot.ref.sessionId)
    }

    /** 「补充信息」展开过才以页面上的备注为准，否则沿用计时草稿里的。 */
    private fun timerNote(base: SleepRecord): String = if (moreInfoOpen) noteOf() else base.note

    /** 离开页面或退到后台时，把还没写进计时草稿的备注补写进去（通知上「醒了」保存时也带上）。 */
    private fun persistTimerNote() {
        if (view == null || isEdit || committed) return
        val snapshot = snapshot() ?: return
        if (snapshot.status == TimerStatus.COMPLETED) return
        val base = snapshot.sleep ?: return
        val note = timerNote(base)
        if (note != base.note) vm.timer.updateSleepNote(note)
    }

    /** 补记：入睡必选，醒来默认「现在」。 */
    private fun saveBackfill() {
        val baby = babyId ?: return
        val start = backfillStart
        if (start == null) {
            showFieldError(binding.rowStart, R.string.sleep_start_required)
            return
        }
        val now = System.currentTimeMillis()
        val end = backfillEnd ?: backfillNow(now)
        if (end <= start) {
            showFieldError(binding.rowEnd, R.string.sleep_end_must_after_start)
            return
        }
        vm.save(SleepRecord(babyId = baby, sleepStart = start, sleepEnd = end, sleepDuration = end - start,
            note = noteOf(), createdAt = now), target(baby))
    }

    private fun saveEdit() {
        val original = editingRecord ?: return
        val baby = babyId ?: return
        val record = buildEdit(original, validate = true) ?: return
        vm.save(record, target(baby))
    }

    /** 按编辑表单拼出整条记录；[validate] 为 true 时把问题标在对应的行上并返回 null。 */
    private fun buildEdit(original: SleepRecord, validate: Boolean): SleepRecord? {
        val adjusted = editMetadata()
        if (validate) {
            val failure = adjusted?.exceptionOrNull()
            if (failure is CompletedTimerDurationPreview.InvalidRange) {
                showFieldError(if (failure.startField) binding.rowStart else binding.rowEnd, R.string.timer_invalid_change)
                return null
            }
            if (adjusted == null && editEnd <= editStart) {
                showFieldError(binding.rowEnd, R.string.sleep_end_must_after_start)
                return null
            }
        }
        val duration = adjusted?.getOrNull()?.let { TimerCalculations.totalDuration(it) } ?: (editEnd - editStart)
        return original.copy(sleepStart = editStart, sleepEnd = editEnd, sleepDuration = duration, note = noteOf())
    }

    private fun deleteRecord() {
        val record = editingRecord ?: return
        val baby = babyId ?: return
        vm.delete(record, target(baby))
    }

    private fun onMutationState(state: RecordMutationController.State) {
        render()
        if (state !is RecordMutationController.State.Finished) return
        // 被别的页面盖住时不处理：这时调用 leave() 会把盖在上面的页面退掉，结果留到重新露出时再处理。
        if (isHidden) return
        // 别的页面实例留下的结果（离开后才写完）照样要消费并给出胶囊反馈，但不关闭当前新打开的实例。
        if (state.target.draftId != draftId) {
            if (vm.mutation.consume(state)) {
                val error = state.errorRes
                if (error != null) showMessage(error)
                else activity?.let { showOutcomeFeedback(it, state.outcome) }
            }
            return
        }
        if (!vm.mutation.consume(state)) return
        val error = state.errorRes
        if (error != null) {
            val row = when (state.field) {
                RecordMutationController.Field.START -> binding.rowStart
                RecordMutationController.Field.END -> binding.rowEnd
                else -> null
            }
            if (row != null && row.isShown) showFieldError(row, error) else showMessage(error)
            return
        }
        val activity = activity ?: return
        if (state.outcome != RecordMutationController.Outcome.HeldForCheck) committed = true
        when (val outcome = state.outcome) {
            RecordMutationController.Outcome.HeldForCheck -> binding.sleepScroll.smoothScrollTo(0, 0)
            null -> leave()
            else -> {
                leave()
                showOutcomeFeedback(activity, outcome)
            }
        }
    }

    private fun showOutcomeFeedback(activity: android.app.Activity, outcome: RecordMutationController.Outcome?) {
        when (outcome) {
            is RecordMutationController.Outcome.TimerSaved -> RecordFeedback.showTimerSaved(
                activity, getString(R.string.sleeping), outcome.durationMs,
                RecordUndo.ContinueTimer(TimerRecordKind.SLEEP, outcome.record.babyId, outcome.record.recordId)
            )
            is RecordMutationController.Outcome.Added -> RecordFeedback.showAdded(activity, outcome.record)
            is RecordMutationController.Outcome.Edited -> RecordFeedback.showEdited(activity, outcome.before, outcome.after)
            is RecordMutationController.Outcome.Deleted -> RecordFeedback.showDeleted(activity, RecordUndo.RestoreDeleted(outcome.deleted))
            RecordMutationController.Outcome.HeldForCheck, null -> Unit
        }
    }

    // ---------------------------------------------------------------- 返回

    override fun interceptsSystemBack(): Boolean = needsDiscardConfirm()

    override fun onSystemBackPressed(): Boolean {
        handleBack()
        return true
    }

    private fun handleBack() {
        if (needsDiscardConfirm()) confirmDiscardChanges() else leave()
    }

    /**
     * 补记填过东西、编辑时确实改了字段才提示放弃。计时中离开不提示：计时已落库，
     * 页面上的备注在 [onStop] 写进计时草稿。
     */
    private fun needsDiscardConfirm(): Boolean {
        if (view == null || vm.mutation.isPending) return false
        if (!isEdit) return dirty && backfillOpen && snapshot() == null
        val original = editingRecord ?: return false
        return editStart != original.sleepStart || editEnd != originalEnd(original) || noteOf() != original.note.trim()
    }

    /** 改了表单：记下「填过东西」，并让 Activity 重新决定返回由谁处理（系统在手势开始前就要知道）。 */
    private fun markDirty() {
        dirty = true
        syncBackInterception()
    }

    private fun syncBackInterception() {
        val intercepts = view != null && interceptsSystemBack()
        if (intercepts == lastInterceptsBack) return
        lastInterceptsBack = intercepts
        (activity as? MainActivity)?.onBackInterceptionChanged()
    }

    private fun confirmDiscardChanges() {
        dialogs.show(DIALOG_DISCARD_CHANGES) {
            BabyCareAlertDialog.showConfirm(
                context = requireContext(),
                title = getString(R.string.discard_changes_title),
                content = getString(R.string.discard_changes_message),
                confirmText = getString(R.string.action_discard),
                onConfirm = { leave() },
                isDestructive = true
            )
        }
    }

    private fun leave() {
        dirty = false
        syncBackInterception()
        dialogs.dismiss()
        if (view != null) mainVm.navigateBack()
    }

    // ---------------------------------------------------------------- 重建恢复

    private fun captureDraft(): Bundle = bundleOf(
        STATE_BABY to (babyId ?: 0),
        STATE_DRAFT_ID to draftId,
        STATE_BACKFILL_OPEN to backfillOpen,
        STATE_BACKFILL_START to (backfillStart ?: 0L),
        STATE_BACKFILL_END to (backfillEnd ?: 0L),
        STATE_EDIT_START to editStart,
        STATE_EDIT_END to editEnd,
        STATE_MORE_INFO to moreInfoOpen,
        STATE_SEGMENTS to segmentsOpen,
        STATE_DIRTY to dirty,
        STATE_PREFILLED to prefilledSession,
        STATE_EDITING to editingRecord?.let { Gson().toJson(it) },
        STATE_NOTE to binding.rowNote.value?.toString()
    )

    private fun restoreDraft(draft: Bundle) {
        programmatic = true
        draftId = draft.getString(STATE_DRAFT_ID) ?: draftId
        backfillOpen = draft.getBoolean(STATE_BACKFILL_OPEN)
        backfillStart = draft.getLong(STATE_BACKFILL_START).takeIf { it > 0L }
        backfillEnd = draft.getLong(STATE_BACKFILL_END).takeIf { it > 0L }
        editStart = draft.getLong(STATE_EDIT_START)
        editEnd = draft.getLong(STATE_EDIT_END)
        moreInfoOpen = draft.getBoolean(STATE_MORE_INFO)
        segmentsOpen = draft.getBoolean(STATE_SEGMENTS)
        dirty = draft.getBoolean(STATE_DIRTY)
        prefilledSession = draft.getString(STATE_PREFILLED)
        editingRecord = draft.getString(STATE_EDITING)?.let { Gson().fromJson(it, SleepRecord::class.java) }
            ?.takeIf { it.sleepId == editRecordId }
        binding.rowNote.value = draft.getString(STATE_NOTE)
        programmatic = false
    }

    // ---------------------------------------------------------------- 小工具

    private fun originalEnd(record: SleepRecord): Long = record.sleepEnd.takeIf { it > 0L } ?: record.sleepStart

    private fun originalMetadata(): TimerMetadata? = editingRecord?.timerData?.let {
        runCatching { TimerMetadataCodec.decode(it) }.getOrNull()
    }

    private fun originalSegments(): List<TimerSegment> =
        originalMetadata()?.takeIf { it.basis == DurationBasis.SEGMENTED }?.segments.orEmpty()

    /** 计时记下的分段按编辑后的起止时间调整；普通记录为 null。 */
    private fun editMetadata(): Result<TimerMetadata>? = runCatching {
        CompletedTimerDurationPreview.adjust(editingRecord?.timerData, editStart, editEnd)
    }.getOrElse { Result.failure(it) }

    /** 编辑时按分段算（扣掉夜醒）；补记和普通记录是醒来 − 入睡。 */
    private fun totalDuration(): Long? {
        if (isEdit) {
            val adjusted = editMetadata() ?: return (editEnd - editStart).takeIf { it > 0L }
            return adjusted.getOrNull()?.let { TimerCalculations.totalDuration(it) }
        }
        val start = backfillStart ?: return null
        return ((backfillEnd ?: backfillNow(System.currentTimeMillis())) - start).takeIf { it > 0L }
    }

    /** 补记醒来选「现在」时取到整分：入睡也是按分钟选的，时长就不会冒出零碎的秒（「2小时0分29秒」）。 */
    private fun backfillNow(now: Long): Long = now - now % MINUTE_MS

    /** 分段和夜醒的时长按分钟写；不到 1 分钟写秒，不写「0分」。 */
    private fun gapDuration(millis: Long): String =
        if (millis < MINUTE_MS) DurationText.precise(requireContext(), millis) else DurationText.compact(requireContext(), millis)

    private fun noteOf(): String = binding.rowNote.value?.toString()?.trim().orEmpty()

    private fun showFieldError(row: FormRowView, messageRes: Int) {
        BabyCareHaptics.perform(row, BabyCareHaptics.Moment.REJECT)
        row.setError(getString(messageRes))
        row.requestFocus()
    }

    private fun showMessage(messageRes: Int) {
        val anchor = view ?: return
        BabyCareSnackbar.show(anchor, getString(messageRes), anchorView = binding.actionBar)
    }

    private companion object {
        /** 补记时入睡滚轮的起始位置：醒来前 1 小时，只是方便滚动，不当默认值保存。 */
        const val DEFAULT_BACKFILL_MS = 60L * 60L * 1000L
        const val MINUTE_MS = 60_000L

        const val DIALOG_TIMES = "times"
        const val DIALOG_TIMER_START = "timer_start"
        const val DIALOG_TIMER_END = "timer_end"
        const val DIALOG_DISCARD_TIMER = "discard_timer"
        const val DIALOG_DISCARD_CHANGES = "discard_changes"
        const val DIALOG_START = "start"
        const val DIALOG_END = "end"
        const val ARG_REVIEW = "review"

        const val STATE_DRAFT = "sleep_draft"
        const val STATE_BABY = "baby"
        const val STATE_DRAFT_ID = "draft_id"
        const val STATE_BACKFILL_OPEN = "backfill_open"
        const val STATE_BACKFILL_START = "backfill_start"
        const val STATE_BACKFILL_END = "backfill_end"
        const val STATE_EDIT_START = "edit_start"
        const val STATE_EDIT_END = "edit_end"
        const val STATE_MORE_INFO = "more_info"
        const val STATE_SEGMENTS = "segments"
        const val STATE_DIRTY = "dirty"
        const val STATE_PREFILLED = "prefilled"
        const val STATE_EDITING = "editing"
        const val STATE_NOTE = "note"
    }
}
