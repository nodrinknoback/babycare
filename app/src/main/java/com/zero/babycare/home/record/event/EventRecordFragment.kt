package com.zero.babycare.home.record.event

import android.os.Bundle
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.activityViewModels
import com.google.android.material.button.MaterialButton
import com.google.gson.Gson
import com.zero.babycare.MainActivity
import com.zero.babycare.MainViewModel
import com.zero.babycare.databinding.FragmentEventRecordBinding
import com.zero.babycare.home.record.CompletedTimerDurationPreview
import com.zero.babycare.home.record.EditRecordKey
import com.zero.babycare.home.record.RecordFeedback
import com.zero.babycare.home.record.RecordMutationController
import com.zero.babycare.home.record.RecordTimeText
import com.zero.babycare.home.record.RecordUndo
import com.zero.babycare.home.record.TimerPageFragment
import com.zero.babycare.home.record.observeRecordRead
import com.zero.babycare.home.record.timer.TimerSectionView
import com.zero.babycare.home.record.timer.TimerTimesSheet
import com.zero.babycare.navigation.BackPressHandler
import com.zero.babycare.navigation.NavTarget
import com.zero.babycare.navigation.PageStackNavigator
import com.zero.babydata.domain.DurationBasis
import com.zero.babydata.domain.TimerCalculations
import com.zero.babydata.domain.TimerMetadata
import com.zero.babydata.domain.TimerMetadataCodec
import com.zero.babydata.domain.TimerPart
import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.domain.TimerRecordSnapshot
import com.zero.babydata.domain.TimerSegment
import com.zero.babydata.domain.TimerStatus
import com.zero.babydata.entity.EventRecord
import com.zero.babydata.entity.EventType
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
import com.zero.components.widget.FormRowView
import kotlinx.coroutines.flow.combine
import java.util.UUID

/**
 * 活动 / 护理计时页（户外、趴卧练习、游泳、玩耍、洗澡、抚触，即 [EventType.hasDuration]）：单环计时，兼顾补记和历史编辑。
 * 其余瞬时、数值类记录走「其他记录」的小表单（[EventFormSheet]），不进这个页面。
 *
 * - 计时以 Room 为准：[EventRecordViewModel] 持续观察这个宝宝这种活动的计时（每种活动一个槽位），本页只画快照、发命令；离开页面计时继续。
 * - 圆环用这种活动的类别色（护理蓝 / 活动紫），不显示左右侧；不设时长上限。
 * - 主按钮「结束并保存」：不弹确认，出栈后胶囊提示里可「继续计时」。
 * - 未开始时可展开「补记」，选开始、结束时间补一段已经结束的活动；备注收在「补充信息」里。
 * - 历史编辑：不显示计时环，改为开始、结束两行；计时记下的暂停分段跟着起止时间预览。
 */
class EventRecordFragment : TimerPageFragment<FragmentEventRecordBinding>(), BackPressHandler {

    // 保存在 ViewModel 里进行，离开页面后要继续完成：作用域放在 Activity 上。
    private val vm by activityViewModels<EventRecordViewModel>()
    private val mainVm by activityViewModels<MainViewModel>()
    private val dialogs = DialogRestorer()
    private var timesSheet: TimerTimesSheet? = null
    private var pendingDialog: Pair<String, Bundle?>? = null

    // 页面栈里每次打开都是新实例，中途不换宝宝、活动和目标。
    private var babyId: Int? = null
    private var eventType = 0
    private var editRecordId: Int? = null
    private val isEdit get() = editRecordId != null
    private var editingRecord: EventRecord? = null
    private var draftId = UUID.randomUUID().toString()

    private var backfillOpen = false
    /** 补记的开始时间；没选之前为空，保存时提示去选。 */
    private var backfillStart: Long? = null
    /** 补记的结束时间；为空表示「现在」（刚结束）。 */
    private var backfillEnd: Long? = null
    private var editStart = 0L
    /** 编辑的结束时间；0 表示旧记录没有记结束时间，保存前要选。 */
    private var editEnd = 0L
    /** 「补充信息」已展开（点过，或备注本来就有内容）。 */
    private var moreInfoOpen = false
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
        val target = PageStackNavigator.targetOf(this) as? NavTarget.EventRecord
        editRecordId = target?.editRecordId
        eventType = target?.eventType ?: 0
        val stateBundle = savedInstanceState ?: consumeNightRecreateState()
        val restored = stateBundle?.getBundle(STATE_DRAFT)
        babyId = restored?.getInt(STATE_BABY)?.takeIf { it > 0 } ?: mainVm.getCurrentBabyInfo()?.babyId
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
        // 只有 6 种计时活动进这个页面；新建时必须带上活动类型，编辑时类型以记录为准。
        if (baby == null || (!isEdit && !EventType.hasDuration(eventType))) {
            mainVm.navigateBack()
            return
        }
        editingRecord?.let { eventType = it.type }
        applyType()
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
            showSides = false
            // 活动不设时长上限：户外、玩耍几个小时也正常。
            longThresholdMs = null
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

    /** 标题和圆环颜色跟着活动类型走：护理类是护理蓝，活动类是活动紫。 */
    private fun applyType() {
        val subtype = EventSubtype.fromType(eventType) ?: return
        binding.toolbar.title = getString(subtype.nameResId)
        binding.timerSection.tone = subtype.category.tone
    }

    private fun observeData(baby: Int) {
        if (isEdit) {
            observeRecordRead(vm.editedRecord, accepts = { it.recordId == editRecordId && it.draftId == draftId }) { _, record ->
                if (record == null || record.babyId != baby || !EventType.hasDuration(record.type)) {
                    mainVm.navigateBack()
                    return@observeRecordRead
                }
                val first = editingRecord == null
                editingRecord = record
                eventType = record.type
                applyType()
                if (first) fillEdit(record)
                render()
                reopenPendingDialog()
            }
            if (editingRecord == null) vm.loadEventRecordById(EditRecordKey(requireNotNull(editRecordId), baby, draftId))
            else reopenPendingDialog()
        } else {
            vm.observeTimer(baby, eventType)
            launchInLifecycle {
                combine(vm.timer.state, vm.timerLoaded) { state, loaded -> state to loaded }.collect { (state, loaded) ->
                    if (state.babyId != baby) return@collect
                    state.errorRes?.let {
                        showMessage(it)
                        vm.timer.clearError()
                    }
                    val snapshot = snapshot()
                    prefillFromSession(snapshot)
                    render()
                    timesSheet?.let { sheet -> snapshot?.let(sheet::update) ?: sheet.dismiss() }
                    if (loaded) reopenPendingDialog()
                }
            }
        }
        launchInLifecycle { vm.mutation.state.collect(::onMutationState) }
    }

    // ---------------------------------------------------------------- 渲染

    /** 只认这种活动的计时：6 种活动共用一个 ViewModel，换页面后的头一刻手里可能还是上一种的快照。 */
    private fun snapshot(): TimerRecordSnapshot? =
        if (isEdit) null else vm.timer.state.value.takeIf { it.babyId == babyId }?.snapshot
            ?.takeIf { it.event?.type == eventType }

    /** 计时命令写库中或正在保存：点击不响应（不变灰，免得毫秒级的写入让界面闪一下）。 */
    private fun busy(): Boolean = (!isEdit && vm.timer.state.value.busy) || vm.mutation.isPending

    private fun render() {
        if (view == null) return
        val snapshot = snapshot()
        val timing = snapshot != null
        // 第一次从 Room 读到计时状态前先不画计时区，免得在「未开始」和「计时中」之间闪一下。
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
        renderActions(snapshot, ready)
        renderDestructive(snapshot)
        syncBackInterception()
    }

    private data class Action(val textRes: Int, val iconRes: Int?)

    private fun renderActions(snapshot: TimerRecordSnapshot?, ready: Boolean) {
        val save = Action(R.string.save, R.drawable.ic_sym_check)
        val endAndSave = Action(R.string.timer_end_and_save, R.drawable.ic_sym_check)
        val review = Action(R.string.timer_action_go_review, R.drawable.ic_sym_clock_4)
        val start = Action(R.string.timer_action_start, R.drawable.ic_sym_play)
        val (secondary, primary) = when {
            !ready -> null to null
            isEdit -> null to save.takeIf { editingRecord != null }
            snapshot?.status == TimerStatus.RUNNING -> Action(R.string.timer_pause, R.drawable.ic_sym_pause) to
                if (snapshot.metadata.requiresReview) review else endAndSave
            snapshot?.status == TimerStatus.PAUSED -> Action(R.string.timer_resume, R.drawable.ic_sym_play) to
                if (snapshot.metadata.requiresReview) review else endAndSave
            snapshot?.status == TimerStatus.STOPPED -> Action(R.string.timer_adjust_time, null) to
                if (snapshot.metadata.requiresReview) review else save
            snapshot != null -> null to null
            // 展开补记后主按钮是「保存」，「开始计时」留在次按钮。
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

    /** 补记和编辑的开始、结束两行，以及下面的「共 X」。 */
    private fun renderTimes() {
        val context = requireContext()
        val start = if (isEdit) editStart else backfillStart
        binding.rowStart.value = start?.let { RecordTimeText.dayTime(context, it) }
        binding.rowEnd.value = if (isEdit) {
            editEnd.takeIf { it > 0L }?.let { RecordTimeText.dayTime(context, it) }
        } else {
            backfillEnd?.let { RecordTimeText.dayTime(context, it) } ?: getString(R.string.time_chip_now)
        }
        val duration = totalDuration()
        binding.tvTotal.text = duration?.let { getString(R.string.timer_total_format, durationText(it)) }
        binding.tvTotal.isVisible = duration != null
    }

    // ---------------------------------------------------------------- 数据回来

    /** 计时中的备注：每个计时会话从记录里回填一次，有内容就展开「补充信息」。 */
    private fun prefillFromSession(snapshot: TimerRecordSnapshot?) {
        val session = snapshot?.ref?.sessionId ?: return
        if (prefilledSession == session) return
        prefilledSession = session
        val note = snapshot.event?.note.orEmpty()
        programmatic = true
        binding.rowNote.value = note
        programmatic = false
        if (note.isNotBlank()) moreInfoOpen = true
    }

    private fun fillEdit(record: EventRecord) {
        editStart = record.time
        editEnd = record.endTime
        programmatic = true
        binding.rowNote.value = record.note
        programmatic = false
        if (record.note.isNotBlank()) moreInfoOpen = true
    }

    // ---------------------------------------------------------------- 计时命令

    private fun startTimer() {
        val baby = babyId ?: return
        BabyCareHaptics.perform(binding.btnPrimary, BabyCareHaptics.Moment.CONFIRM)
        val now = System.currentTimeMillis()
        // 补记时写了备注又改成直接开始：备注带进这次计时。
        val note = if (binding.groupNote.isVisible) noteOf() else ""
        backfillOpen = false
        backfillStart = null
        backfillEnd = null
        dirty = false
        vm.timer.startEvent(EventRecord(babyId = baby, type = eventType, time = now, note = note, createdAt = now),
            automaticStart = true)
    }

    private fun onPrimary() {
        if (busy()) return
        val snapshot = snapshot()
        when {
            isEdit -> saveEdit()
            snapshot != null -> if (snapshot.metadata.requiresReview) openTimes(review = true) else saveTimer(snapshot)
            backfillOpen -> saveBackfill()
            else -> startTimer()
        }
    }

    private fun onSecondary() {
        if (busy()) return
        val snapshot = snapshot()
        if (snapshot == null) {
            if (!isEdit && backfillOpen) startTimer()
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
                title = getString(if (start) R.string.start_time else R.string.event_end_time),
                initialTime = if (start) snapshot.startAt else snapshot.endAt ?: now,
                mode = DateTimeMode.DAY_CHIP_TIME,
                minTime = if (start) null else segments.lastOrNull()?.startAt,
                // 开始时间不能晚于第一段的结束（或现在），再晚就把已记下的片段吞掉了。
                maxTime = if (start) minOf(now, segments.firstOrNull()?.endAt ?: now) else now,
                onConfirm = { time ->
                    if (snapshot()?.ref?.sessionId == session) {
                        if (start) vm.timer.editStart(time) else vm.timer.editEnd(time)
                    }
                }
            )
        }
    }

    /** 待保存的「调整时间」和待核对的「核对」：开始、结束两行的面板。 */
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

    /** 补记和编辑的开始、结束两行。 */
    private fun openFormPicker(key: String) {
        val now = System.currentTimeMillis()
        val start = key == DIALOG_START
        val currentStart = if (isEdit) editStart else backfillStart
        val currentEnd = if (isEdit) editEnd.takeIf { it > 0L } else backfillEnd ?: backfillNow(now)
        // 计时记下的暂停分段：开始不能晚于第一段的结束，结束不能早于最后一段的开始。
        val segments = if (isEdit) originalSegments() else emptyList()
        dialogs.show(key) {
            BabyCareDateTimeSheet.show(
                context = requireContext(),
                title = getString(if (start) R.string.start_time else R.string.event_end_time),
                initialTime = if (start) currentStart ?: ((currentEnd ?: now) - DEFAULT_BACKFILL_MS)
                    else currentEnd ?: minOf(now, (currentStart ?: now) + DEFAULT_BACKFILL_MS),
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
        draftId, baby, editRecordId, PageStackNavigator.targetOf(this) ?: NavTarget.EventRecord(eventType), NavTarget.Dashboard
    )

    private fun saveTimer(snapshot: TimerRecordSnapshot) {
        val baby = babyId ?: return
        val base = snapshot.event ?: return
        vm.save(base.copy(note = timerNote(base)), target(baby), sessionId = snapshot.ref.sessionId)
    }

    /** 「补充信息」展开过才以页面上的备注为准，否则沿用计时草稿里的。 */
    private fun timerNote(base: EventRecord): String = if (moreInfoOpen) noteOf() else base.note

    /** 离开页面或退到后台时，把还没写进计时草稿的备注补写进去（通知上「结束」保存时也带上）。 */
    private fun persistTimerNote() {
        if (view == null || isEdit || committed) return
        val snapshot = snapshot() ?: return
        if (snapshot.status == TimerStatus.COMPLETED) return
        val base = snapshot.event ?: return
        val note = timerNote(base)
        if (note != base.note) vm.timer.updateEventNote(note)
    }

    /** 补记：开始必选，结束默认「现在」。 */
    private fun saveBackfill() {
        val baby = babyId ?: return
        val start = backfillStart
        if (start == null) {
            showFieldError(binding.rowStart, R.string.start_time_required)
            return
        }
        val now = System.currentTimeMillis()
        val end = backfillEnd ?: backfillNow(now)
        if (end <= start) {
            showFieldError(binding.rowEnd, R.string.end_time_must_after_start)
            return
        }
        vm.save(EventRecord(babyId = baby, type = eventType, time = start, endTime = end,
            activeDurationMs = end - start, note = noteOf(), createdAt = now), target(baby))
    }

    private fun saveEdit() {
        val original = editingRecord ?: return
        val baby = babyId ?: return
        val record = buildEdit(original, validate = true) ?: return
        vm.save(record, target(baby))
    }

    /** 按编辑表单拼出整条记录；[validate] 为 true 时把问题标在对应的行上并返回 null。 */
    private fun buildEdit(original: EventRecord, validate: Boolean): EventRecord? {
        if (validate && editEnd <= 0L) {
            showFieldError(binding.rowEnd, R.string.end_time_required)
            return null
        }
        val adjusted = editMetadata()
        if (validate) {
            val failure = adjusted?.exceptionOrNull()
            if (failure is CompletedTimerDurationPreview.InvalidRange) {
                showFieldError(if (failure.startField) binding.rowStart else binding.rowEnd, R.string.timer_invalid_change)
                return null
            }
            if (adjusted == null && editEnd <= editStart) {
                showFieldError(binding.rowEnd, R.string.end_time_must_after_start)
                return null
            }
        }
        val duration = adjusted?.getOrNull()?.let { TimerCalculations.totalDuration(it) } ?: (editEnd - editStart)
        return original.copy(time = editStart, endTime = editEnd, activeDurationMs = duration, note = noteOf())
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
        // 别的页面实例留下的结果（离开后才写完）照样要消费并展示反馈，但不关闭当前新打开的实例。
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
            RecordMutationController.Outcome.HeldForCheck -> binding.eventScroll.smoothScrollTo(0, 0)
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
                activity, typeName(), outcome.durationMs,
                RecordUndo.ContinueTimer(TimerRecordKind.EVENT, outcome.record.babyId, outcome.record.recordId, eventType)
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
        return editStart != original.time || editEnd != original.endTime || noteOf() != original.note.trim()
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
        dirty = draft.getBoolean(STATE_DIRTY)
        prefilledSession = draft.getString(STATE_PREFILLED)
        editingRecord = draft.getString(STATE_EDITING)?.let { Gson().fromJson(it, EventRecord::class.java) }
            ?.takeIf { it.eventId == editRecordId }
        binding.rowNote.value = draft.getString(STATE_NOTE)
        programmatic = false
    }

    // ---------------------------------------------------------------- 小工具

    private fun typeName(): String = EventSubtype.fromType(eventType)?.let { getString(it.nameResId) }
        ?: getString(R.string.event_category_activity)

    private fun originalSegments(): List<TimerSegment> = editingRecord?.timerData
        ?.let { runCatching { TimerMetadataCodec.decode(it) }.getOrNull() }
        ?.takeIf { it.basis == DurationBasis.SEGMENTED }?.segments.orEmpty()

    /** 计时记下的分段按编辑后的起止时间调整；普通记录或还没选结束时间时为 null。 */
    private fun editMetadata(): Result<TimerMetadata>? {
        if (editEnd <= 0L) return null
        return runCatching { CompletedTimerDurationPreview.adjust(editingRecord?.timerData, editStart, editEnd) }
            .getOrElse { Result.failure(it) }
    }

    /** 编辑时按分段算（扣掉暂停）；补记和普通记录是结束 − 开始。 */
    private fun totalDuration(): Long? {
        if (isEdit) {
            if (editEnd <= 0L) return null
            val adjusted = editMetadata() ?: return (editEnd - editStart).takeIf { it > 0L }
            return adjusted.getOrNull()?.let { TimerCalculations.totalDuration(it) }
        }
        val start = backfillStart ?: return null
        return ((backfillEnd ?: backfillNow(System.currentTimeMillis())) - start).takeIf { it > 0L }
    }

    /** 「共 X」按分钟写；不到 1 分钟写秒（趴卧练习常常只有几十秒），不写「0分」。 */
    private fun durationText(millis: Long): String =
        if (millis < MINUTE_MS) DurationText.precise(requireContext(), millis) else DurationText.compact(requireContext(), millis)

    /** 补记结束选「现在」时取到整分：开始也是按分钟选的，时长就不会冒出零碎的秒。 */
    private fun backfillNow(now: Long): Long = now - now % MINUTE_MS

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
        /** 补记时滚轮的起始位置：离另一端 30 分钟，只是方便滚动，不当默认值保存。 */
        const val DEFAULT_BACKFILL_MS = 30L * 60L * 1000L
        const val MINUTE_MS = 60_000L

        const val DIALOG_TIMES = "times"
        const val DIALOG_TIMER_START = "timer_start"
        const val DIALOG_TIMER_END = "timer_end"
        const val DIALOG_DISCARD_TIMER = "discard_timer"
        const val DIALOG_DISCARD_CHANGES = "discard_changes"
        const val DIALOG_START = "start"
        const val DIALOG_END = "end"
        const val ARG_REVIEW = "review"

        const val STATE_DRAFT = "event_draft"
        const val STATE_BABY = "baby"
        const val STATE_DRAFT_ID = "draft_id"
        const val STATE_BACKFILL_OPEN = "backfill_open"
        const val STATE_BACKFILL_START = "backfill_start"
        const val STATE_BACKFILL_END = "backfill_end"
        const val STATE_EDIT_START = "edit_start"
        const val STATE_EDIT_END = "edit_end"
        const val STATE_MORE_INFO = "more_info"
        const val STATE_DIRTY = "dirty"
        const val STATE_PREFILLED = "prefilled"
        const val STATE_EDITING = "editing"
        const val STATE_NOTE = "note"
    }
}
