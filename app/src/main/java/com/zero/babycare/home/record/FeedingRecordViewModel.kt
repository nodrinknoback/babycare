package com.zero.babycare.home.record

import androidx.lifecycle.viewModelScope
import com.zero.babycare.home.BabyRecordChangeBus
import com.zero.babycare.home.OngoingRecordManager
import com.zero.babydata.domain.BabyDataHelper
import com.zero.babydata.domain.BreastSide
import com.zero.babydata.domain.FormulaAmountHistory
import com.zero.babydata.domain.RecordWriteException
import com.zero.babydata.domain.RecordWriteFailure
import com.zero.babydata.domain.TimerPart
import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.domain.TimerRecordSnapshot
import com.zero.babydata.entity.FeedingRecord
import com.zero.babydata.room.BabyRepository
import com.zero.common.R
import com.zero.components.base.vm.BaseViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 喂奶页的数据与写入：计时命令经 [timer]，保存与删除经 [sessions] 的写入任务，结果带撤销信息。
 *
 * 计时以 Room 为准：页面打开后持续观察这个宝宝未完成的喂奶计时，首页、通知栏改了计时
 * （暂停、结束、核对）页面立即跟上；本页命令进行中或正在保存时不覆盖，等命令落库后再对齐。
 */
class FeedingRecordViewModel(private val injectedRepository: BabyRepository? = null) : BaseViewModel() {
    // 延迟获取默认数据源，让草稿状态恢复独立于数据库初始化，并支持隔离的数据层验证。
    private val repository by lazy { injectedRepository ?: BabyDataHelper.repository }
    internal val timer = PersistentTimerEditor(viewModelScope, { repository }, TimerRecordKind.FEEDING)
    internal val sessions = SessionCommitCoordinator(viewModelScope, { repository }, OngoingRecordManager.RecordType.FEEDING, timer)
    internal val mutation get() = sessions.mutation

    internal val lastRecord = RecordReadController<Int, FeedingRecord>(viewModelScope) { repository.getLastFeedingRecord(it) }
    /** 上次母乳 / 混合最后喂的一侧（最近一次可能是配方奶，所以单独查）。 */
    internal val lastBreastSide = RecordReadController<Int, TimerPart>(viewModelScope) { babyId ->
        repository.getLastBreastFeeding(babyId)?.let(BreastSide::lastOf)
    }
    internal val editedRecord = RecordReadController<EditRecordKey, FeedingRecord>(viewModelScope) { repository.getFeedingRecordById(it.recordId) }
    internal val formulaHistory = RecordReadController<Int, FormulaAmountHistory>(viewModelScope) {
        repository.getFormulaAmountHistory(it, System.currentTimeMillis())
    }

    private val observedBaby = MutableStateFlow<Int?>(null)
    private val mutableTimerLoaded = MutableStateFlow(false)

    /** 第一次从 Room 读到这个宝宝的计时状态之前为 false：页面先不画「未开始」，免得闪一下。 */
    internal val timerLoaded: StateFlow<Boolean> = mutableTimerLoaded.asStateFlow()

    init {
        viewModelScope.launch {
            @OptIn(ExperimentalCoroutinesApi::class)
            val room = observedBaby.flatMapLatest { babyId ->
                if (babyId == null) flowOf(null to null)
                else repository.timers.observeUnfinished(babyId)
                    .map { list -> babyId to list.firstOrNull { it.ref.kind == TimerRecordKind.FEEDING } }
            }
            combine(room, timer.state, mutation.state) { (babyId, snapshot), state, _ -> Triple(babyId, snapshot, state) }
                .collect { (babyId, snapshot, state) ->
                    if (babyId == null || state.busy || mutation.isPending) return@collect
                    if (state.babyId != babyId || !sameSnapshot(state.snapshot, snapshot)) timer.adopt(snapshot, babyId)
                    mutableTimerLoaded.value = true
                }
        }
    }

    /** 页面打开或切换宝宝时调用：开始跟随这个宝宝的喂奶计时。 */
    internal fun observeTimer(babyId: Int) {
        if (observedBaby.value != babyId) mutableTimerLoaded.value = false
        observedBaby.value = babyId
    }

    private fun sameSnapshot(a: TimerRecordSnapshot?, b: TimerRecordSnapshot?): Boolean =
        a?.ref?.sessionId == b?.ref?.sessionId && a?.ref?.revision == b?.ref?.revision && a?.status == b?.status

    /**
     * 保存喂奶记录：计时（[sessionId] 非空）、补记、配方奶等瞬时记录和历史编辑共用。
     * 编辑时未展示的旧字段只从同宝宝、同记录的原快照保留，不能跨目标复制。
     */
    internal fun save(
        feedingRecord: FeedingRecord,
        target: RecordMutationController.Target,
        sessionId: String? = null,
        originalRecord: FeedingRecord? = null,
        allowLong: Boolean = false
    ) {
        val original = originalRecord?.takeIf {
            target.recordId != null && it.feedingId == target.recordId &&
                it.feedingId == feedingRecord.feedingId && it.babyId == target.babyId &&
                it.babyId == feedingRecord.babyId
        }
        val frozenRecord = if (original == null) feedingRecord.copy() else feedingRecord.copy(
            babyMood = original.babyMood,
            feedingLocation = original.feedingLocation,
            createdAt = original.createdAt,
            timerData = feedingRecord.timerData ?: original.timerData,
            timerSessionId = original.timerSessionId, timerRevision = original.timerRevision
        )
        sessions.submitFeeding(frozenRecord, target, sessionId, allowLong)
    }

    /** 删除历史记录：不弹确认，出栈后胶囊提示里可以撤销（按原快照和原 ID 插回）。 */
    internal fun delete(record: FeedingRecord, target: RecordMutationController.Target) {
        mutation.submitWithOutcome(target, RecordMutationController.Kind.DELETE, R.string.record_delete_failed) {
            val deleted = repository.deleteRecordForUndo(TimerRecordKind.FEEDING, record.feedingId, record.babyId)
                ?: throw RecordWriteException(RecordWriteFailure.RECORD_DELETED)
            BabyRecordChangeBus.notifyChanged(target.babyId)
            RecordMutationController.Outcome.Deleted(deleted)
        }
    }

    fun loadLastFeedingRecord(babyId: Int) {
        lastRecord.load(babyId)
        lastBreastSide.load(babyId)
    }

    internal fun loadFeedingRecordById(key: EditRecordKey) = editedRecord.load(key)

    internal fun loadFormulaHistory(babyId: Int) = formulaHistory.load(babyId)
}
