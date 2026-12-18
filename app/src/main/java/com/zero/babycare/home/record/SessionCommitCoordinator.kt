package com.zero.babycare.home.record

import com.zero.babycare.home.OngoingRecordManager
import com.zero.babycare.home.OngoingRecordManager.OngoingSession
import com.zero.babydata.domain.*
import com.zero.babydata.entity.EventRecord
import com.zero.babydata.entity.FeedingRecord
import com.zero.babydata.entity.SleepRecord
import com.zero.babydata.room.BabyRepository
import com.zero.common.R
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 完整计时记录编辑任务：冻结输入、停止、校验与完成均由同一生命周期协调。
 * 停止是独立持久化事实；写入失败保留草稿，正式写入仍保持幂等。
 * 常规保存不弹确认框，结果以 [RecordMutationController.Outcome] 交给页面给出可撤销的胶囊提示。 */
internal class SessionCommitCoordinator(
    private val scope: CoroutineScope,
    private val repository: () -> BabyRepository,
    kind: TimerRecordKind,
    private val timer: PersistentTimerEditor = PersistentTimerEditor(scope, repository, kind)
) {
    val mutation = RecordMutationController(scope)

    /**
     * View 提交一次输入快照，此后停止与保存不会再次读取 View 或修改草稿归属。
     * 计时超过 2 小时且 [allowLong] 为 false 时只停下不保存（[RecordMutationController.Outcome.HeldForCheck]），
     * 页面在待保存态提示「时间对吗？」，用户看过再点「保存」时传 true。
     */
    fun submitFeeding(record: FeedingRecord, target: RecordMutationController.Target, sessionId: String?,
        allowLong: Boolean = false) {
        val frozen = record.copy()
        mutation.submitWithOutcome(target, RecordMutationController.Kind.SAVE, R.string.save_failed) {
            require(frozen.babyId == target.babyId && (target.recordId == null || frozen.feedingId == target.recordId))
            val stopped = if (sessionId != null) requireNotNull(timer.stopForSave(sessionId)) else null
            if (stopped?.metadata?.requiresReview == true) throw TimerOperationException(TimerFailure.NEEDS_REVIEW)
            val prepared = stopped?.let {
                frozen.copy(feedingStart = it.startAt, feedingEnd = it.endAt ?: 0L, feedingDuration = it.durationMs,
                    feedingDurationBreastLeft = TimerCalculations.partDuration(it.metadata, TimerPart.LEFT),
                    feedingDurationBreastRight = TimerCalculations.partDuration(it.metadata, TimerPart.RIGHT),
                    timerData = TimerMetadataCodec.encode(it.metadata))
            } ?: frozen
            val unmeasured = sessionId == null && prepared.feedingType != com.zero.babydata.entity.FeedingType.BREAST.type &&
                prepared.feedingEnd == 0L && (target.recordId == null ||
                    TimerMetadataCodec.decode(prepared.timerData)?.basis == DurationBasis.UNMEASURED)
            validateTime(prepared.feedingStart, prepared.feedingEnd, unmeasured)
            if (!unmeasured && stopped == null) {
                val preview = CompletedTimerDurationPreview.calculate(prepared.timerData,
                    prepared.feedingStart, prepared.feedingEnd)?.getOrThrow()
                prepared.feedingDuration = preview?.durationMs
                    ?: TimerSessionPolicy.calculateSavedDuration(TimerMode.FEEDING, prepared.feedingStart,
                        prepared.feedingEnd, prepared.feedingDuration).valueMs
                // 分段记录的左右时长来自调整后的片段，与数据层最终投影保持一致。
                if (preview != null) {
                    prepared.feedingDurationBreastLeft = preview.leftMs
                    prepared.feedingDurationBreastRight = preview.rightMs
                }
            }
            // 母乳和混合都记左右两侧：两侧之和不能超过总时长。
            if ((prepared.feedingType == com.zero.babydata.entity.FeedingType.BREAST.type ||
                    prepared.feedingType == com.zero.babydata.entity.FeedingType.MIXED.type) &&
                prepared.feedingDurationBreastLeft + prepared.feedingDurationBreastRight > prepared.feedingDuration) {
                throw RecordMutationController.ValidationFailure(R.string.breast_duration_exceed,
                    if (prepared.feedingDurationBreastRight > 0L) RecordMutationController.Field.RIGHT_DURATION else RecordMutationController.Field.LEFT_DURATION)
            }
            if (stopped != null && !allowLong && prepared.feedingDuration > MAX_FEEDING_DURATION_MS) {
                com.zero.babycare.home.BabyRecordChangeBus.notifyChanged(target.babyId)
                return@submitWithOutcome RecordMutationController.Outcome.HeldForCheck
            }
            val outcome = if (target.recordId != null) {
                RecordMutationController.Outcome.Edited(StoredRecord.Feeding(repository().updateFeedingRecord(prepared)),
                    after = StoredRecord.Feeding(prepared))
            } else {
                val saved = saveFeeding(prepared, target.draftId, sessionId)
                if (sessionId != null) RecordMutationController.Outcome.TimerSaved(StoredRecord.Feeding(saved), saved.feedingDuration)
                else RecordMutationController.Outcome.Added(StoredRecord.Feeding(saved))
            }
            com.zero.babycare.home.BabyRecordChangeBus.notifyChanged(target.babyId)
            outcome
        }
    }

    fun submitSleep(record: SleepRecord, target: RecordMutationController.Target, sessionId: String?) {
        val frozen = record.copy()
        mutation.submitWithOutcome(target, RecordMutationController.Kind.SAVE, R.string.save_failed) {
            require(frozen.babyId == target.babyId && (target.recordId == null || frozen.sleepId == target.recordId))
            val stopped = if (sessionId != null) requireNotNull(timer.stopForSave(sessionId)) else null
            if (stopped?.metadata?.requiresReview == true) throw TimerOperationException(TimerFailure.NEEDS_REVIEW)
            val prepared = stopped?.let {
                frozen.copy(sleepStart = it.startAt, sleepEnd = it.endAt ?: 0L, sleepDuration = it.durationMs,
                    timerData = TimerMetadataCodec.encode(it.metadata))
            } ?: frozen
            validateTime(prepared.sleepStart, prepared.sleepEnd, false)
            if (stopped == null) prepared.sleepDuration = CompletedTimerDurationPreview.calculate(prepared.timerData,
                prepared.sleepStart, prepared.sleepEnd)?.getOrThrow()?.durationMs
                ?: TimerSessionPolicy.calculateSavedDuration(TimerMode.SLEEP, prepared.sleepStart,
                    prepared.sleepEnd, prepared.sleepDuration).valueMs
            val outcome = if (target.recordId != null) {
                RecordMutationController.Outcome.Edited(StoredRecord.Sleep(repository().updateSleepRecord(prepared)),
                    after = StoredRecord.Sleep(prepared))
            } else {
                val saved = saveSleep(prepared, target.draftId, sessionId)
                if (sessionId != null) RecordMutationController.Outcome.TimerSaved(StoredRecord.Sleep(saved), saved.sleepDuration)
                else RecordMutationController.Outcome.Added(StoredRecord.Sleep(saved))
            }
            com.zero.babycare.home.BabyRecordChangeBus.notifyChanged(target.babyId)
            outcome
        }
    }

    /**
     * 6 种活动 / 护理（[com.zero.babydata.entity.EventType.hasDuration]）：计时（[sessionId] 非空）、补记和历史编辑共用。
     * 活动不设时长上限；编辑时计时记下的分段按新的起止时间调整，有效时长由数据层按分段重算。
     */
    fun submitEvent(record: EventRecord, target: RecordMutationController.Target, sessionId: String?) {
        val frozen = record.copy()
        mutation.submitWithOutcome(target, RecordMutationController.Kind.SAVE, R.string.save_failed) {
            require(frozen.babyId == target.babyId && (target.recordId == null || frozen.eventId == target.recordId))
            val stopped = if (sessionId != null) requireNotNull(timer.stopForSave(sessionId)) else null
            if (stopped?.metadata?.requiresReview == true) throw TimerOperationException(TimerFailure.NEEDS_REVIEW)
            val prepared = stopped?.let {
                frozen.copy(time = it.startAt, endTime = it.endAt ?: 0L, activeDurationMs = it.durationMs,
                    timerData = TimerMetadataCodec.encode(it.metadata))
            } ?: frozen
            validateTime(prepared.time, prepared.endTime, false)
            if (stopped == null) prepared.activeDurationMs = CompletedTimerDurationPreview.calculate(prepared.timerData,
                prepared.time, prepared.endTime)?.getOrThrow()?.durationMs ?: (prepared.endTime - prepared.time)
            val outcome = if (target.recordId != null) {
                RecordMutationController.Outcome.Edited(StoredRecord.Event(repository().updateEventRecord(prepared)),
                    after = StoredRecord.Event(prepared))
            } else {
                val saved = saveEvent(prepared, target.draftId, sessionId)
                val duration = saved.activeDurationMs ?: (saved.endTime - saved.time)
                if (sessionId != null) RecordMutationController.Outcome.TimerSaved(StoredRecord.Event(saved), duration)
                else RecordMutationController.Outcome.Added(StoredRecord.Event(saved))
            }
            com.zero.babycare.home.BabyRecordChangeBus.notifyChanged(target.babyId)
            outcome
        }
    }

    /** 表单语法由输入控件提示；跨字段与时间约束在任务边界统一校验。 */
    private fun validateTime(start: Long, end: Long, unmeasured: Boolean) {
        // 允许 1 秒以内的 NTP 校时微幅偏差，与 TimerTransitions 的时钟漂移容差保持一致。
        val allowedNow = System.currentTimeMillis() + CLOCK_TOLERANCE_MS
        fun invalid(message: Int, field: RecordMutationController.Field): Nothing =
            throw RecordMutationController.ValidationFailure(message, field)
        if (start <= 0L) invalid(R.string.start_time_required, RecordMutationController.Field.START)
        if (start > allowedNow) invalid(R.string.time_cannot_be_future, RecordMutationController.Field.START)
        if (unmeasured) return
        if (end <= 0L) invalid(R.string.end_time_required, RecordMutationController.Field.END)
        if (end > allowedNow) invalid(R.string.time_cannot_be_future, RecordMutationController.Field.END)
        if (end <= start) invalid(R.string.end_time_must_after_start, RecordMutationController.Field.END)
    }

    private companion object {
        const val MAX_FEEDING_DURATION_MS = 120L * 60L * 1000L
        const val CLOCK_TOLERANCE_MS = 1_000L
    }

    data class Recovery(
        val target: RecordMutationController.Target,
        val loading: Boolean,
        val session: OngoingSession? = null,
        val committed: Boolean = false,
        val errorRes: Int? = null
    )
    private val mutableRecovery = MutableStateFlow<Recovery?>(null)
    val recovery = mutableRecovery.asStateFlow()
    private val mutableCommitting = MutableStateFlow<Set<String>>(emptySet())
    val committingSessions = mutableCommitting.asStateFlow()
    private var recoveryJob: Job? = null

    fun recover(target: RecordMutationController.Target, expectedSessionId: String? = null) {
        recoveryJob?.cancel()
        mutableRecovery.value = Recovery(target, true)
        recoveryJob = scope.launch {
            try {
                val snapshot = timer.recoverSession(target.babyId, expectedSessionId)
                val completed = snapshot?.status == com.zero.babydata.domain.TimerStatus.COMPLETED
                mutableRecovery.value = Recovery(target, false,
                    snapshot?.takeUnless { completed }?.let(OngoingRecordManager::fromSnapshot), completed)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { mutableRecovery.value = Recovery(target, false, errorRes = R.string.data_load_failed) }
        }
    }

    /** 返回入库后的整行（含 ID 和规整后的时长），撤销与胶囊提示都用它。 */
    suspend fun saveFeeding(record: FeedingRecord, draftId: String, sessionId: String?): FeedingRecord {
        if (sessionId == null) {
            val id = repository().insertFeedingRecordOnce(record, draftId)
            return repository().getFeedingRecordById(id) ?: record.copy(feedingId = id)
        }
        return committing(sessionId) {
            timer.stopForSave(sessionId)
            requireNotNull(timer.finishFeeding(record, draftId, sessionId).feeding)
        }
    }
    suspend fun saveSleep(record: SleepRecord, draftId: String, sessionId: String?): SleepRecord {
        if (sessionId == null) {
            val id = repository().insertSleepRecordOnce(record, draftId)
            return repository().getSleepRecordById(id) ?: record.copy(sleepId = id)
        }
        return committing(sessionId) {
            timer.stopForSave(sessionId)
            requireNotNull(timer.finishSleep(record, draftId, sessionId).sleep)
        }
    }
    suspend fun saveEvent(record: EventRecord, draftId: String, sessionId: String?): EventRecord {
        if (sessionId == null) {
            val id = repository().insertEventRecordOnce(record, draftId)
            return repository().getEventRecordById(id) ?: record.copy(eventId = id)
        }
        return committing(sessionId) {
            timer.stopForSave(sessionId)
            requireNotNull(timer.finishEvent(record, draftId, sessionId).event)
        }
    }
    private suspend fun <T> committing(sessionId: String, action: suspend () -> T): T {
        mutableCommitting.value = mutableCommitting.value + sessionId
        try { return action() } finally { mutableCommitting.value = mutableCommitting.value - sessionId }
    }
}
