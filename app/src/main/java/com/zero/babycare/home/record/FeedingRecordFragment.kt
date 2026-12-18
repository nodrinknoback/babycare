package com.zero.babycare.home.record

import android.os.Bundle
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.activityViewModels
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.gson.Gson
import com.zero.babycare.MainActivity
import com.zero.babycare.MainViewModel
import com.zero.babycare.databinding.FragmentFeedingRecordBinding
import com.zero.babycare.home.record.formula.FormulaFormView
import com.zero.babycare.home.record.timer.TimerSectionView
import com.zero.babycare.home.record.timer.TimerTimesSheet
import com.zero.babycare.navigation.BackPressHandler
import com.zero.babycare.navigation.NavTarget
import com.zero.babycare.navigation.PageStackNavigator
import com.zero.babydata.domain.DurationBasis
import com.zero.babydata.domain.StoredRecord
import com.zero.babydata.domain.TimerMetadata
import com.zero.babydata.domain.TimerMetadataCodec
import com.zero.babydata.domain.TimerPart
import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.domain.TimerRecordSnapshot
import com.zero.babydata.domain.TimerSegment
import com.zero.babydata.domain.TimerStatus
import com.zero.babydata.entity.FeedingRecord
import com.zero.babydata.entity.FeedingType
import com.zero.common.R
import com.zero.common.ext.setOnGuardedClickListener
import com.zero.common.util.DateUtils
import com.zero.common.util.DurationText
import com.zero.components.base.applyNavigationBarOrImeMargin
import com.zero.components.dialog.BabyCareAlertDialog
import com.zero.components.dialog.BabyCareChoiceSheet
import com.zero.components.dialog.BabyCareDateTimeSheet
import com.zero.components.dialog.ChoiceOption
import com.zero.components.dialog.DateTimeMode
import com.zero.components.dialog.DialogRestorer
import com.zero.components.motion.BabyCareHaptics
import com.zero.components.motion.BabyCareMotion
import com.zero.components.widget.BabyCareSnackbar
import com.zero.components.widget.CategoryIconView
import com.zero.components.widget.FormRowView
import kotlinx.coroutines.flow.combine
import java.util.UUID

/**
 * 喂奶页（方案「喂奶与睡眠」，规则见 docs/ui-guidelines.md「记录与计时」）：计时优先，兼顾补记、瞬时记录和历史编辑。
 *
 * - 计时以 Room 为准：[FeedingRecordViewModel] 持续观察这个宝宝的喂奶计时，本页只画快照、发命令；离开页面计时继续。
 * - 方式：未开始时 5 个 chip（记住上次）；计时中收成「母乳 ›」，只在母乳和混合之间切换，计时不中断。
 * - 母乳、混合：计时环 + 左右两侧 + 底部「暂停 / 结束并保存」；未开始时点一侧直接开始，或展开「补记」。混合多一行奶量。
 * - 配方奶、辅食、其他不计时，只记时间。旧版留下的这三种计时用单环显示，照常结束保存。
 * - 历史编辑：不显示计时环，改为起止时间和左右分钟（计时记下的分段只读）。
 * - 保存不弹确认：出栈后胶囊提示里可撤销或「继续计时」；计时超过 2 小时先停在待保存态，看过「时间对吗？」再保存。
 */
class FeedingRecordFragment : TimerPageFragment<FragmentFeedingRecordBinding>(), BackPressHandler {

    // 保存在 ViewModel 里进行，离开页面后要继续完成：作用域放在 Activity 上。
    private val vm by activityViewModels<FeedingRecordViewModel>()
    private val mainVm by activityViewModels<MainViewModel>()
    private val dialogs = DialogRestorer()
    private var timesSheet: TimerTimesSheet? = null
    private var pendingDialog: Pair<String, Bundle?>? = null

    // 页面栈里每次打开都是新实例，中途不换宝宝和目标。
    private var babyId: Int? = null
    private var editRecordId: Int? = null
    private val isEdit get() = editRecordId != null
    private var editingRecord: FeedingRecord? = null
    private var draftId = UUID.randomUUID().toString()

    private var selectedType = FeedingType.BREAST
    /** 用户点过方式 chip（或从首页「+」带来了方式）后，上次记录晚到也不再改选中项。 */
    private var typeChosen = false
    private var backfillOpen = false
    /** 补记的开始时间；为空时按「现在 − 左右分钟之和」算，补的是刚结束的一次。 */
    private var backfillStart: Long? = null
    /** 辅食、其他的时间；为空表示「现在」。 */
    private var untimedTime: Long? = null
    private var editStart = 0L
    private var editEnd = 0L
    private var leftInput = RecordNumberInput(MINUTE_UNIT)
    private var rightInput = RecordNumberInput(MINUTE_UNIT)
    /** 新建时用户填过东西（补记分钟、表单、备注）；计时本身已落库，不算。 */
    private var dirty = false
    private var programmatic = false
    /** 计时中的备注和混合奶量按会话回填一次，之后以页面输入为准。 */
    private var prefilledSession: String? = null
    private var lastInterceptsBack = false
    /** 这次会话已经保存（或删除）成功：离开时不再往计时草稿补写，旧快照可能还没被 Room 的新状态替换。 */
    private var committed = false

    override fun initView(view: View, savedInstanceState: Bundle?) {
        super.initView(view, savedInstanceState)
        binding.actionBar.applyNavigationBarOrImeMargin()
        val target = PageStackNavigator.targetOf(this) as? NavTarget.FeedingRecord
        editRecordId = target?.editRecordId
        val stateBundle = savedInstanceState ?: consumeNightRecreateState()
        val restored = stateBundle?.getBundle(STATE_DRAFT)
        babyId = restored?.getInt(STATE_BABY)?.takeIf { it > 0 } ?: mainVm.getCurrentBabyInfo()?.babyId
        setupToolbar()
        setupTypeChips()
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
        else target?.preSelectedType?.takeIf { !isEdit }?.let {
            selectedType = FeedingType.fromType(it)
            typeChosen = true
        }
        checkTypeChip(selectedType)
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
        persistTimerInputs()
    }

    override fun onDestroyView() {
        dialogs.dismiss()
        timesSheet = null
        binding.timerSection.listener = null
        super.onDestroyView()
    }

    // ---------------------------------------------------------------- 初始化

    private fun setupToolbar() {
        binding.toolbar.title = getString(R.string.feeding)
        binding.toolbar.showBackButton { handleBack() }
    }

    private fun setupTypeChips() {
        TYPES.forEach { type ->
            binding.typeChips.addView(Chip(binding.typeChips.context).apply {
                id = View.generateViewId()
                tag = type
                text = getString(type.displayNameResId)
                isCheckable = true
            })
        }
        binding.typeChips.setOnCheckedStateChangeListener { group, ids ->
            if (programmatic) return@setOnCheckedStateChangeListener
            val type = ids.firstOrNull()?.let { group.findViewById<Chip>(it).tag as FeedingType }
                ?: return@setOnCheckedStateChangeListener
            selectedType = type
            typeChosen = true
            render()
        }
        binding.btnTypeLocked.setOnGuardedClickListener { openTypeChoice() }
    }

    private fun setupTimer() {
        with(binding.timerSection) {
            tone = CategoryIconView.Tone.FEEDING
            longThresholdMs = LONG_FEEDING_MS
            listener = object : TimerSectionView.Listener {
                override fun onStartAtClick() {
                    val snapshot = snapshot() ?: return
                    if (snapshot.status == TimerStatus.STOPPED) openTimes(snapshot.metadata.requiresReview)
                    else openTimerPicker(start = true)
                }

                override fun onSideClick(part: TimerPart) {
                    if (busy()) return
                    val snapshot = snapshot()
                    when {
                        snapshot == null -> startTimer(part)
                        snapshot.metadata.requiresReview -> openTimes(review = true)
                        snapshot.status == TimerStatus.RUNNING || snapshot.status == TimerStatus.PAUSED -> vm.timer.switchPart(part)
                        else -> Unit
                    }
                }

                override fun onReviewClick() = openTimes(review = true)

                override fun onAdjustEndClick() = openTimerPicker(start = false)
            }
        }
        binding.btnBackfill.setOnClickListener {
            backfillOpen = true
            render()
            binding.rowBackfillLeft.editText.requestFocus()
        }
    }

    private fun setupForms() {
        // 行内输入框的 id 是运行时生成的，系统按位置找「下一项」时会跳过半截露出的右侧行：显式连起来。
        linkNext(binding.rowBackfillLeft, binding.rowBackfillRight)
        linkNext(binding.rowEditLeft, binding.rowEditRight)
        listOf(binding.rowBackfillLeft, binding.rowBackfillRight).forEach { row ->
            row.editText.doAfterTextChanged {
                if (programmatic) return@doAfterTextChanged
                row.setError(null)
                markDirty()
                renderBackfillStart()
            }
        }
        binding.rowBackfillStart.setOnClickListener { openFormPicker(DIALOG_BACKFILL_START) }
        binding.rowEditStart.setOnClickListener { openFormPicker(DIALOG_EDIT_START) }
        binding.rowEditEnd.setOnClickListener { openFormPicker(DIALOG_EDIT_END) }
        binding.rowUntimedTime.setOnClickListener { openFormPicker(DIALOG_UNTIMED_TIME) }
        listOf(binding.rowEditLeft, binding.rowEditRight, binding.rowTimedNote, binding.rowOtherName, binding.rowUntimedNote)
            .forEach { row ->
                row.editText.doAfterTextChanged {
                    if (programmatic) return@doAfterTextChanged
                    row.setError(null)
                    markDirty()
                    if (row === binding.rowEditLeft || row === binding.rowEditRight) renderEditTotal()
                }
            }
        binding.rowMixedAmount.onChanged = {
            if (!programmatic) {
                markDirty()
                // 未开始混合喂养时调大奶量立刻露出底部「保存」，支持仅记瓶喂奶量或继续开始计时。
                if (!isEdit && snapshot() == null) renderActions(null, currentType(null), vm.timerLoaded.value)
            }
        }
        with(binding.formulaForm) {
            setSurface(FormulaFormView.Surface.PAGE)
            setSaveButtonVisible(false)
            onChanged = { if (!programmatic) markDirty() }
            onTimeClick = { openFormPicker(DIALOG_FORMULA_TIME) }
        }
        binding.solidForm.onChanged = { if (!programmatic) markDirty() }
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
            if (editingRecord == null) vm.loadFeedingRecordById(EditRecordKey(requireNotNull(editRecordId), baby, draftId))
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
            vm.loadLastFeedingRecord(baby)
            observeRecordRead(vm.lastRecord, accepts = { it == baby }) { _, record -> onLastRecord(record) }
            observeRecordRead(vm.lastBreastSide, accepts = { it == baby }) { _, side ->
                binding.timerSection.lastUsedSide = side
                render()
            }
        }
        vm.loadFormulaHistory(baby)
        observeRecordRead(vm.formulaHistory, accepts = { it == baby }) { _, history -> binding.formulaForm.bind(history) }
        launchInLifecycle { vm.mutation.state.collect(::onMutationState) }
    }

    // ---------------------------------------------------------------- 渲染

    private fun snapshot(): TimerRecordSnapshot? =
        if (isEdit) null else vm.timer.state.value.takeIf { it.babyId == babyId }?.snapshot

    /** 计时命令写库中或正在保存：点击不响应（不变灰，免得毫秒级的写入让界面闪一下）。 */
    private fun busy(): Boolean = (!isEdit && vm.timer.state.value.busy) || vm.mutation.isPending

    private fun currentType(snapshot: TimerRecordSnapshot? = snapshot()): FeedingType =
        snapshot?.let { FeedingType.fromType(it.feedingType) } ?: selectedType

    private fun render() {
        if (view == null) return
        val snapshot = snapshot()
        val timing = snapshot != null
        val type = currentType(snapshot)
        val timed = type.isTimed()
        // 第一次从 Room 读到计时状态前先不画计时区，免得在「未开始」和「进行中」之间闪一下。
        val ready = isEdit || vm.timerLoaded.value
        with(binding) {
            typeChipsScroll.isVisible = !timing && !isEdit && ready
            btnTypeLocked.isVisible = (timing || isEdit) && ready
            btnTypeLocked.text = getString(type.displayNameResId)
            val switchable = typeOptions(type).size > 1 && (isEdit || snapshot?.status != TimerStatus.STOPPED)
            btnTypeLocked.isClickable = switchable
            btnTypeLocked.icon =
                if (switchable) ContextCompat.getDrawable(btnTypeLocked.context, R.drawable.ic_sym_chevron_right) else null

            timerSection.isVisible = ready && !isEdit && (timing || timed)
            timerSection.showSides = timed
            timerSection.render(snapshot, interactive = !busy())

            btnBackfill.isVisible = ready && !isEdit && !timing && timed && !backfillOpen
            groupBackfill.isVisible = !isEdit && !timing && timed && backfillOpen
            if (groupBackfill.isVisible) renderBackfillStart()

            groupEditTimes.isVisible = isEdit && timed && editingRecord != null
            if (groupEditTimes.isVisible) renderEditTimes() else tvEditTotal.isVisible = false

            groupMixedAmount.isVisible = ready && type == FeedingType.MIXED && (!isEdit || editingRecord != null)
            groupTimedNote.isVisible = when {
                isEdit -> timed && editingRecord != null
                timing -> snapshot?.status == TimerStatus.STOPPED
                else -> timed && backfillOpen
            }
            val formReady = !timing && (!isEdit || editingRecord != null)
            formulaForm.isVisible = formReady && type == FeedingType.FORMULA
            solidForm.isVisible = formReady && type == FeedingType.SOLID_FOOD
            groupOther.isVisible = formReady && type == FeedingType.OTHER
            groupUntimed.isVisible = formReady && (type == FeedingType.SOLID_FOOD || type == FeedingType.OTHER)
            rowUntimedTime.value = untimedTime?.let { RecordTimeText.dayTime(requireContext(), it) }
                ?: getString(R.string.time_chip_now)
        }
        renderActions(snapshot, type, ready)
        renderDestructive(snapshot)
        syncBackInterception()
    }

    private data class Action(val textRes: Int, val iconRes: Int?)

    private fun renderActions(snapshot: TimerRecordSnapshot?, type: FeedingType, ready: Boolean) {
        val save = Action(R.string.save, R.drawable.ic_sym_check)
        val endAndSave = Action(R.string.timer_end_and_save, R.drawable.ic_sym_check)
        val review = Action(R.string.timer_action_go_review, R.drawable.ic_sym_clock_4)
        val canSaveMixedMilk = type == FeedingType.MIXED && (binding.rowMixedAmount.amountMl() ?: 0) > 0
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
            type.isTimed() -> null to save.takeIf { backfillOpen || canSaveMixedMilk }
            else -> null to save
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

    /** 补记的开始时间：没选过就显示按分钟倒推出来的时间，分钟一改跟着变。 */
    private fun renderBackfillStart() {
        val start = backfillStart ?: (System.currentTimeMillis() - backfillMinutes() * MINUTE_MS)
        binding.rowBackfillStart.value = RecordTimeText.dayTime(requireContext(), start)
    }

    private fun renderEditTimes() {
        binding.rowEditStart.value = RecordTimeText.dayTime(requireContext(), editStart)
        binding.rowEditEnd.value = RecordTimeText.dayTime(requireContext(), editEnd)
        // 计时记下的分段由片段推算，两侧分钟只读，改起止时间时一起预览。
        val segmented = segmented()
        listOf(binding.rowEditLeft, binding.rowEditRight).forEach { row ->
            row.isEnabled = !segmented
            row.editText.isEnabled = !segmented
        }
        editPreview()?.let { preview ->
            programmatic = true
            binding.rowEditLeft.value = minutesText(preview.leftMs)
            binding.rowEditRight.value = minutesText(preview.rightMs)
            programmatic = false
        }
        renderEditTotal()
    }

    private fun renderEditTotal() {
        val duration = editDuration()
        binding.tvEditTotal.text = duration?.let { getString(R.string.timer_total_format, DurationText.precise(requireContext(), it)) }
        binding.tvEditTotal.isVisible = binding.groupEditTimes.isVisible && duration != null
    }

    // ---------------------------------------------------------------- 数据回来

    private fun onLastRecord(record: FeedingRecord?) {
        // 「记住上次的选择」：没从首页带方式、用户也没点过时，按上次记录的方式选中。
        if (!typeChosen && !dirty && record != null && snapshot() == null) {
            selectedType = FeedingType.fromType(record.feedingType)
            checkTypeChip(selectedType)
        }
        render()
    }

    /** 计时中的备注和混合奶量：每个计时会话从记录里回填一次。 */
    private fun prefillFromSession(snapshot: TimerRecordSnapshot?) {
        val session = snapshot?.ref?.sessionId ?: return
        if (prefilledSession == session) return
        prefilledSession = session
        val record = snapshot.feeding ?: return
        programmatic = true
        binding.rowTimedNote.value = record.note
        binding.rowMixedAmount.setAmountMl(record.feedingAmount)
        programmatic = false
    }

    private fun fillEdit(record: FeedingRecord) {
        programmatic = true
        selectedType = FeedingType.fromType(record.feedingType)
        when (selectedType) {
            FeedingType.BREAST, FeedingType.MIXED -> {
                editStart = record.feedingStart
                editEnd = record.feedingEnd.takeIf { it > 0L } ?: record.feedingStart
                val left = minutesText(record.feedingDurationBreastLeft)
                val right = minutesText(record.feedingDurationBreastRight)
                leftInput = RecordNumberInput(MINUTE_UNIT).withOriginal(left, record.feedingDurationBreastLeft)
                rightInput = RecordNumberInput(MINUTE_UNIT).withOriginal(right, record.feedingDurationBreastRight)
                binding.rowEditLeft.value = left
                binding.rowEditRight.value = right
                binding.rowTimedNote.value = record.note
                binding.rowMixedAmount.setAmountMl(record.feedingAmount)
            }
            FeedingType.FORMULA -> {
                binding.formulaForm.fill(record.feedingAmount, record.feedingStart, record.note)
                // 同步瞬时通用字段，编辑时在配方奶 / 辅食 / 其他之间切换不丢失时间与备注。
                untimedTime = record.feedingStart
                binding.rowUntimedNote.value = record.note
            }
            FeedingType.SOLID_FOOD, FeedingType.OTHER -> {
                binding.solidForm.fill(record)
                binding.rowOtherName.value = record.foodName.orEmpty()
                untimedTime = record.feedingStart
                binding.rowUntimedNote.value = record.note
                binding.formulaForm.fill(record.feedingAmount, record.feedingStart, record.note)
            }
        }
        programmatic = false
    }

    // ---------------------------------------------------------------- 计时命令

    private fun startTimer(part: TimerPart) {
        val baby = babyId ?: return
        val now = System.currentTimeMillis()
        backfillOpen = false
        vm.timer.startFeeding(FeedingRecord(babyId = baby, feedingType = selectedType.type, feedingStart = now,
            feedingAmount = binding.rowMixedAmount.amountMl().takeIf { selectedType == FeedingType.MIXED },
            createdAt = now), automaticStart = true, part = part)
    }

    private fun onPrimary() {
        if (busy()) return
        val snapshot = snapshot()
        when {
            isEdit -> saveEdit()
            snapshot != null -> when {
                snapshot.metadata.requiresReview -> openTimes(review = true)
                // 待保存态已经显示了起止时间和「时间对吗？」，这时点「保存」就照实保存。
                else -> saveTimer(snapshot, allowLong = snapshot.status == TimerStatus.STOPPED)
            }
            selectedType.isTimed() -> saveBackfill()
            else -> saveUntimed()
        }
    }

    private fun onSecondary() {
        if (busy()) return
        val snapshot = snapshot() ?: return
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

    /** 母乳 ↔ 混合（计时中、编辑计时记录），配方奶 / 辅食 / 其他之间（编辑瞬时记录）。 */
    private fun openTypeChoice() {
        val current = currentType()
        val options = typeOptions(current)
        if (options.size <= 1) return
        dialogs.show(DIALOG_TYPE) {
            BabyCareChoiceSheet.show(
                context = requireContext(),
                title = getString(R.string.feeding_type),
                options = options.map { ChoiceOption(it, getString(it.displayNameResId)) },
                selectedValue = current,
                onSelected = { type -> changeType(type) }
            )
        }
    }

    private fun changeType(type: FeedingType) {
        if (type == currentType()) return
        if (snapshot() != null) {
            vm.timer.updateFeedingType(type.type)
        } else {
            selectedType = type
            markDirty()
            render()
        }
    }

    // ---------------------------------------------------------------- 时间面板

    /** 计时中「开始于 ›」和超时提示的「调整结束时间」：直接弹滚轮，改完写库。 */
    private fun openTimerPicker(start: Boolean) {
        val snapshot = snapshot() ?: return
        val session = snapshot.ref.sessionId
        val now = System.currentTimeMillis()
        val segments = snapshot.metadata.segments
        dialogs.show(if (start) DIALOG_TIMER_START else DIALOG_TIMER_END) {
            BabyCareDateTimeSheet.show(
                context = requireContext(),
                title = getString(if (start) R.string.start_time else R.string.endTime),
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

    /** 补记、编辑和辅食 / 其他 / 配方奶表单里的时间行。 */
    private fun openFormPicker(key: String) {
        val now = System.currentTimeMillis()
        val segments = if (isEdit) originalSegments() else emptyList()
        val (title, initial) = when (key) {
            DIALOG_BACKFILL_START -> R.string.start_time to (backfillStart ?: (now - backfillMinutes() * MINUTE_MS))
            DIALOG_EDIT_START -> R.string.start_time to editStart
            DIALOG_EDIT_END -> R.string.endTime to editEnd
            DIALOG_FORMULA_TIME -> R.string.record_time_label to binding.formulaForm.pickerInitialTime()
            else -> R.string.record_time_label to (untimedTime ?: now)
        }
        dialogs.show(key) {
            BabyCareDateTimeSheet.show(
                context = requireContext(),
                title = getString(title),
                initialTime = initial,
                mode = DateTimeMode.DAY_CHIP_TIME,
                // 多段计时记录的起止时间边界对齐首末片段，与睡眠页/活动页一致，避免滚轮选出非法区间。
                minTime = if (key == DIALOG_EDIT_END) listOfNotNull(editStart, segments.lastOrNull()?.startAt).maxOrNull() else null,
                maxTime = if (key == DIALOG_EDIT_START) listOfNotNull(editEnd, segments.firstOrNull()?.endAt, now).min() else now,
                onConfirm = { time -> onFormTimePicked(key, time) }
            )
        }
    }

    private fun onFormTimePicked(key: String, time: Long) {
        when (key) {
            DIALOG_BACKFILL_START -> {
                backfillStart = time
                binding.rowBackfillStart.setError(null)
            }
            DIALOG_EDIT_START -> {
                editStart = time
                binding.rowEditStart.setError(null)
            }
            DIALOG_EDIT_END -> {
                editEnd = time
                binding.rowEditEnd.setError(null)
            }
            DIALOG_FORMULA_TIME -> binding.formulaForm.setExactTime(time)
            else -> untimedTime = time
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
            DIALOG_TYPE -> openTypeChoice()
            DIALOG_DISCARD_TIMER -> confirmDiscardTimer()
            DIALOG_DISCARD_CHANGES -> confirmDiscardChanges()
            DIALOG_BACKFILL_START, DIALOG_EDIT_START, DIALOG_EDIT_END, DIALOG_UNTIMED_TIME, DIALOG_FORMULA_TIME ->
                openFormPicker(key)
        }
    }

    // ---------------------------------------------------------------- 保存

    private fun target(baby: Int) = RecordMutationController.Target(
        draftId, baby, editRecordId, PageStackNavigator.targetOf(this) ?: NavTarget.FeedingRecord(), NavTarget.Dashboard
    )

    private fun saveTimer(snapshot: TimerRecordSnapshot, allowLong: Boolean) {
        val baby = babyId ?: return
        val base = snapshot.feeding ?: return
        val (amount, note) = timerInputs(snapshot, base)
        vm.save(base.copy(note = note, feedingAmount = amount), target(baby), sessionId = snapshot.ref.sessionId,
            allowLong = allowLong)
    }

    /** 页面上计时会话的奶量（只有混合）和备注（只在待保存时可填）；其余沿用计时草稿里的值。 */
    private fun timerInputs(snapshot: TimerRecordSnapshot, base: FeedingRecord): Pair<Int?, String> {
        val amount = if (FeedingType.fromType(snapshot.feedingType) == FeedingType.MIXED) binding.rowMixedAmount.amountMl()
            else base.feedingAmount
        val note = if (binding.groupTimedNote.isVisible) noteOf(binding.rowTimedNote) else base.note
        return amount to note
    }

    /** 离开页面或退到后台时，把还没写进计时草稿的奶量和备注补写进去。 */
    private fun persistTimerInputs() {
        if (view == null || isEdit || committed) return
        val snapshot = snapshot() ?: return
        if (snapshot.status == TimerStatus.COMPLETED) return
        val base = snapshot.feeding ?: return
        val (amount, note) = timerInputs(snapshot, base)
        if (amount != base.feedingAmount || note != base.note) vm.timer.updateFeedingInputs(amount, note)
    }

    /** 补记：开始时间 + 左右分钟，结束 = 开始 + 两侧之和；混合模式只填了奶量时允许直接按瞬时记录保存。 */
    private fun saveBackfill() {
        val baby = babyId ?: return
        val left = if (backfillOpen) minutesOf(binding.rowBackfillLeft) else 0
        val right = if (backfillOpen) minutesOf(binding.rowBackfillRight) else 0
        val mixedAmount = binding.rowMixedAmount.amountMl()?.takeIf { selectedType == FeedingType.MIXED && it > 0 }
        val now = System.currentTimeMillis()
        if (left + right <= 0) {
            if (mixedAmount != null) {
                val start = backfillStart ?: now
                vm.save(FeedingRecord(
                    babyId = baby,
                    feedingType = FeedingType.MIXED.type,
                    feedingStart = start,
                    feedingEnd = 0L,
                    feedingDuration = 0L,
                    feedingAmount = mixedAmount,
                    note = if (backfillOpen) noteOf(binding.rowTimedNote) else "",
                    timerData = TimerMetadataCodec.encode(TimerMetadata(basis = DurationBasis.UNMEASURED)),
                    createdAt = now
                ), target(baby))
                return
            }
            showFieldError(binding.rowBackfillLeft, R.string.breast_minutes_required)
            return
        }
        val total = (left + right) * MINUTE_MS
        val start = backfillStart ?: (now - total)
        if (start + total > now) {
            showFieldError(binding.rowBackfillStart, R.string.backfill_ends_in_future)
            return
        }
        vm.save(FeedingRecord(babyId = baby, feedingType = selectedType.type, feedingStart = start, feedingEnd = start + total,
            feedingDuration = total, feedingDurationBreastLeft = left * MINUTE_MS, feedingDurationBreastRight = right * MINUTE_MS,
            feedingAmount = mixedAmount,
            note = noteOf(binding.rowTimedNote), createdAt = now), target(baby))
    }

    /** 配方奶、辅食、其他：只记时间（结束时间为 0，按发生时刻统计）。 */
    private fun saveUntimed() {
        val baby = babyId ?: return
        val now = System.currentTimeMillis()
        val record = buildUntimed(FeedingRecord(babyId = baby, createdAt = now), selectedType, now) ?: return
        vm.save(record, target(baby))
    }

    private fun buildUntimed(base: FeedingRecord, type: FeedingType, now: Long): FeedingRecord? {
        val record = when (type) {
            FeedingType.FORMULA -> binding.formulaForm.currentInput().let { input ->
                base.copy(feedingStart = input.time, feedingAmount = input.amountMl, note = input.note,
                    solidFoodType = null, foodName = null, isFirstTime = false)
            }
            FeedingType.SOLID_FOOD -> binding.solidForm.values().let { values ->
                base.copy(feedingStart = untimedTime ?: now, solidFoodType = values.subtype, foodName = values.foodName,
                    feedingAmount = values.amount, isFirstTime = values.firstTime, note = noteOf(binding.rowUntimedNote))
            }
            FeedingType.OTHER -> base.copy(feedingStart = untimedTime ?: now,
                foodName = binding.rowOtherName.value?.toString()?.trim()?.takeIf { it.isNotEmpty() },
                feedingAmount = null, solidFoodType = null, isFirstTime = false, note = noteOf(binding.rowUntimedNote))
            else -> return null
        }
        return record.copy(feedingType = type.type, feedingEnd = 0L, feedingDuration = 0L,
            feedingDurationBreastLeft = 0L, feedingDurationBreastRight = 0L,
            timerData = TimerMetadataCodec.encode(TimerMetadata(basis = DurationBasis.UNMEASURED)))
    }

    private fun saveEdit() {
        val original = editingRecord ?: return
        val baby = babyId ?: return
        val record = buildEdit(original, validate = true) ?: return
        vm.save(record, target(baby), originalRecord = original)
    }

    /** 按编辑表单拼出整条记录；[validate] 为 true 时把问题标在对应的行上并返回 null。 */
    private fun buildEdit(original: FeedingRecord, validate: Boolean): FeedingRecord? {
        val type = selectedType
        if (!type.isTimed()) return buildUntimed(original, type, System.currentTimeMillis())
        if (validate && editEnd <= editStart && !segmented()) {
            showFieldError(binding.rowEditEnd, R.string.end_time_must_after_start)
            return null
        }
        val preview = editPreview()
        val left = preview?.leftMs ?: leftInput.durationMillis(binding.rowEditLeft.value?.toString().orEmpty())
        val right = preview?.rightMs ?: rightInput.durationMillis(binding.rowEditRight.value?.toString().orEmpty())
        return original.copy(feedingType = type.type, feedingStart = editStart, feedingEnd = editEnd,
            feedingDuration = preview?.durationMs ?: (editEnd - editStart), feedingDurationBreastLeft = left,
            feedingDurationBreastRight = right,
            feedingAmount = if (type == FeedingType.MIXED) binding.rowMixedAmount.amountMl() else null,
            note = noteOf(binding.rowTimedNote), solidFoodType = null, foodName = null, isFirstTime = false)
    }

    private fun deleteRecord() {
        val record = editingRecord ?: return
        val baby = babyId ?: return
        vm.delete(record, target(baby))
    }

    private fun onMutationState(state: RecordMutationController.State) {
        render()
        if (state !is RecordMutationController.State.Finished) return
        // 别的页面实例留下的结果（离开后才写完）照样要消费并展示反馈，但不关闭当前新打开的页面实例。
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
                RecordMutationController.Field.START -> if (isEdit) binding.rowEditStart else binding.rowBackfillStart
                RecordMutationController.Field.END -> binding.rowEditEnd
                RecordMutationController.Field.LEFT_DURATION -> if (isEdit) binding.rowEditLeft else binding.rowBackfillLeft
                RecordMutationController.Field.RIGHT_DURATION -> if (isEdit) binding.rowEditRight else binding.rowBackfillRight
                else -> null
            }
            if (row != null && row.isShown) showFieldError(row, error) else showMessage(error)
            return
        }
        val activity = activity ?: return
        if (state.outcome != RecordMutationController.Outcome.HeldForCheck) committed = true
        when (val outcome = state.outcome) {
            // 只停下没保存：页面已经是待保存态，超时提示就在环下面。
            RecordMutationController.Outcome.HeldForCheck -> binding.feedingScroll.smoothScrollTo(0, 0)
            null -> leave()
            else -> {
                leave()
                showOutcomeFeedback(activity, outcome)
            }
        }
    }

    private fun showOutcomeFeedback(activity: android.app.Activity, outcome: RecordMutationController.Outcome?) {
        when (outcome) {
            is RecordMutationController.Outcome.TimerSaved -> {
                val type = (outcome.record as? StoredRecord.Feeding)?.record?.feedingType ?: FeedingType.BREAST.type
                RecordFeedback.showTimerSaved(activity, getString(FeedingType.fromType(type).displayNameResId), outcome.durationMs,
                    RecordUndo.ContinueTimer(TimerRecordKind.FEEDING, outcome.record.babyId, outcome.record.recordId))
            }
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
     * 新建时填过东西、编辑时确实改了字段才提示放弃。计时中离开不提示：计时已落库，
     * 页面上的奶量和备注在 [onStop] 写进计时草稿。
     */
    private fun needsDiscardConfirm(): Boolean {
        if (view == null || vm.mutation.isPending) return false
        if (!isEdit) return dirty && snapshot() == null
        val original = editingRecord ?: return false
        val built = buildEdit(original, validate = false) ?: return true
        return built.feedingType != original.feedingType || built.feedingStart != original.feedingStart ||
            built.feedingEnd != original.feedingEnd ||
            built.feedingDurationBreastLeft != original.feedingDurationBreastLeft ||
            built.feedingDurationBreastRight != original.feedingDurationBreastRight ||
            built.feedingAmount != original.feedingAmount || built.note != original.note.trim() ||
            built.solidFoodType != original.solidFoodType || built.foodName.orEmpty() != original.foodName.orEmpty().trim() ||
            built.isFirstTime != original.isFirstTime
    }

    /** 改了表单：新建时记下「填过东西」，并让 Activity 重新决定返回由谁处理（系统在手势开始前就要知道）。 */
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
        STATE_TYPE to selectedType.type,
        STATE_TYPE_CHOSEN to typeChosen,
        STATE_BACKFILL_OPEN to backfillOpen,
        STATE_BACKFILL_START to (backfillStart ?: 0L),
        STATE_UNTIMED_TIME to (untimedTime ?: 0L),
        STATE_EDIT_START to editStart,
        STATE_EDIT_END to editEnd,
        STATE_DIRTY to dirty,
        STATE_PREFILLED to prefilledSession,
        STATE_LEFT_INPUT to Gson().toJson(leftInput),
        STATE_RIGHT_INPUT to Gson().toJson(rightInput),
        STATE_EDITING to editingRecord?.let { Gson().toJson(it) },
        STATE_TEXTS to bundleOf(*textRows().map { (key, row) -> key to row.value?.toString() }.toTypedArray()),
        STATE_MIXED_ML to (binding.rowMixedAmount.amountMl() ?: 0),
        STATE_FORMULA to binding.formulaForm.saveState(),
        STATE_SOLID to binding.solidForm.saveState()
    )

    private fun restoreDraft(draft: Bundle) {
        programmatic = true
        draftId = draft.getString(STATE_DRAFT_ID) ?: draftId
        selectedType = FeedingType.fromType(draft.getInt(STATE_TYPE))
        typeChosen = draft.getBoolean(STATE_TYPE_CHOSEN)
        backfillOpen = draft.getBoolean(STATE_BACKFILL_OPEN)
        backfillStart = draft.getLong(STATE_BACKFILL_START).takeIf { it > 0L }
        untimedTime = draft.getLong(STATE_UNTIMED_TIME).takeIf { it > 0L }
        editStart = draft.getLong(STATE_EDIT_START)
        editEnd = draft.getLong(STATE_EDIT_END)
        dirty = draft.getBoolean(STATE_DIRTY)
        prefilledSession = draft.getString(STATE_PREFILLED)
        draft.getString(STATE_LEFT_INPUT)?.let { leftInput = Gson().fromJson(it, RecordNumberInput::class.java) }
        draft.getString(STATE_RIGHT_INPUT)?.let { rightInput = Gson().fromJson(it, RecordNumberInput::class.java) }
        editingRecord = draft.getString(STATE_EDITING)?.let { Gson().fromJson(it, FeedingRecord::class.java) }
            ?.takeIf { it.feedingId == editRecordId }
        draft.getBundle(STATE_TEXTS)?.let { texts -> textRows().forEach { (key, row) -> row.value = texts.getString(key) } }
        binding.rowMixedAmount.setAmountMl(draft.getInt(STATE_MIXED_ML).takeIf { it > 0 })
        binding.formulaForm.restoreState(draft.getBundle(STATE_FORMULA))
        binding.solidForm.restoreState(draft.getBundle(STATE_SOLID))
        programmatic = false
    }

    private fun textRows(): List<Pair<String, FormRowView>> = listOf(
        "backfill_left" to binding.rowBackfillLeft, "backfill_right" to binding.rowBackfillRight,
        "edit_left" to binding.rowEditLeft, "edit_right" to binding.rowEditRight,
        "timed_note" to binding.rowTimedNote, "other_name" to binding.rowOtherName, "untimed_note" to binding.rowUntimedNote
    )

    // ---------------------------------------------------------------- 小工具

    private fun checkTypeChip(type: FeedingType) {
        programmatic = true
        for (index in 0 until binding.typeChips.childCount) {
            val chip = binding.typeChips.getChildAt(index) as Chip
            if (chip.tag == type) binding.typeChips.check(chip.id)
        }
        programmatic = false
    }

    private fun FeedingType.isTimed() = this == FeedingType.BREAST || this == FeedingType.MIXED

    /** 计时中只在母乳和混合之间切换；编辑时在同一类（计时类 / 瞬时类）里切换。 */
    private fun typeOptions(current: FeedingType): List<FeedingType> = when {
        current.isTimed() -> listOf(FeedingType.BREAST, FeedingType.MIXED)
        isEdit -> listOf(FeedingType.FORMULA, FeedingType.SOLID_FOOD, FeedingType.OTHER)
        else -> listOf(current)
    }

    private fun originalSegments(): List<TimerSegment> = editingRecord?.timerData
        ?.let { runCatching { TimerMetadataCodec.decode(it) }.getOrNull() }
        ?.takeIf { it.basis == DurationBasis.SEGMENTED }?.segments.orEmpty()

    private fun segmented(): Boolean = editingRecord?.timerData?.let {
        runCatching { TimerMetadataCodec.decode(it)?.basis == DurationBasis.SEGMENTED }.getOrDefault(false)
    } == true

    private fun editPreview(): CompletedTimerDurationPreview.Value? =
        if (!segmented()) null
        else CompletedTimerDurationPreview.calculate(editingRecord?.timerData, editStart, editEnd)?.getOrNull()

    private fun editDuration(): Long? = editPreview()?.durationMs ?: (editEnd - editStart).takeIf { it > 0L && !segmented() }

    private fun backfillMinutes(): Int = minutesOf(binding.rowBackfillLeft) + minutesOf(binding.rowBackfillRight)

    private fun minutesOf(row: FormRowView): Int = row.value?.toString()?.toIntOrNull()?.coerceAtLeast(0) ?: 0

    private fun minutesText(millis: Long): String = if (millis > 0L) DateUtils.millisecondsToMinutes(millis).toString() else ""

    private fun noteOf(row: FormRowView): String = row.value?.toString()?.trim().orEmpty()

    private fun linkNext(from: FormRowView, to: FormRowView) {
        from.editText.nextFocusForwardId = to.editText.id
        from.editText.nextFocusDownId = to.editText.id
    }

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
        val TYPES = listOf(FeedingType.BREAST, FeedingType.FORMULA, FeedingType.MIXED, FeedingType.SOLID_FOOD, FeedingType.OTHER)
        const val MINUTE_UNIT = "min"
        const val MINUTE_MS = 60_000L
        /** 喂奶超过 2 小时提示「时间对吗？」，「结束并保存」先停在待保存态。 */
        const val LONG_FEEDING_MS = 2L * 60L * 60L * 1000L

        const val DIALOG_TIMES = "times"
        const val DIALOG_TIMER_START = "timer_start"
        const val DIALOG_TIMER_END = "timer_end"
        const val DIALOG_TYPE = "type"
        const val DIALOG_DISCARD_TIMER = "discard_timer"
        const val DIALOG_DISCARD_CHANGES = "discard_changes"
        const val DIALOG_BACKFILL_START = "backfill_start"
        const val DIALOG_EDIT_START = "edit_start"
        const val DIALOG_EDIT_END = "edit_end"
        const val DIALOG_UNTIMED_TIME = "untimed_time"
        const val DIALOG_FORMULA_TIME = "formula_time"
        const val ARG_REVIEW = "review"

        const val STATE_DRAFT = "feeding_draft"
        const val STATE_BABY = "baby"
        const val STATE_DRAFT_ID = "draft_id"
        const val STATE_TYPE = "type"
        const val STATE_TYPE_CHOSEN = "type_chosen"
        const val STATE_BACKFILL_OPEN = "backfill_open"
        const val STATE_BACKFILL_START = "backfill_start"
        const val STATE_UNTIMED_TIME = "untimed_time"
        const val STATE_EDIT_START = "edit_start"
        const val STATE_EDIT_END = "edit_end"
        const val STATE_DIRTY = "dirty"
        const val STATE_PREFILLED = "prefilled_session"
        const val STATE_LEFT_INPUT = "left_input"
        const val STATE_RIGHT_INPUT = "right_input"
        const val STATE_EDITING = "editing_record"
        const val STATE_TEXTS = "texts"
        const val STATE_MIXED_ML = "mixed_ml"
        const val STATE_FORMULA = "formula"
        const val STATE_SOLID = "solid"
    }
}
