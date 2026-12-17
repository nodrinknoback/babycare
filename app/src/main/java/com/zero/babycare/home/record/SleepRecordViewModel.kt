package com.zero.babycare.home.record

import androidx.lifecycle.viewModelScope
import com.zero.babycare.home.BabyRecordChangeBus
import com.zero.babycare.home.OngoingRecordManager
import com.zero.babydata.domain.BabyDataHelper
import com.zero.babydata.domain.RecordWriteException
import com.zero.babydata.domain.RecordWriteFailure
import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.entity.SleepRecord
import com.zero.babydata.room.BabyRepository
import com.zero.common.R
import com.zero.components.base.vm.BaseViewModel

/**
 * 睡眠页的数据与写入：计时命令经 [timer]，保存与删除经 [sessions] 的写入任务，结果带撤销信息。
 * 计时以 Room 为准，首页、通知栏改了计时页面立即跟上（见 [TimerRoomSync]）。
 */
class SleepRecordViewModel(private val injectedRepository: BabyRepository? = null) : BaseViewModel() {
    // 延迟获取默认数据源，让草稿状态恢复独立于数据库初始化，并支持隔离的数据层验证。
    private val repository by lazy { injectedRepository ?: BabyDataHelper.repository }
    internal val timer = PersistentTimerEditor(viewModelScope, { repository }, TimerRecordKind.SLEEP)
    internal val sessions = SessionCommitCoordinator(viewModelScope, { repository }, OngoingRecordManager.RecordType.SLEEP, timer)
    internal val mutation get() = sessions.mutation
    private val roomSync = TimerRoomSync(viewModelScope, { repository }, TimerRecordKind.SLEEP, timer, { mutation })

    internal val editedRecord = RecordReadController<EditRecordKey, SleepRecord>(viewModelScope) { repository.getSleepRecordById(it.recordId) }

    /** 第一次从 Room 读到这个宝宝的计时状态之前为 false：页面先不画「未开始」，免得闪一下。 */
    internal val timerLoaded get() = roomSync.loaded

    /** 页面打开时调用：开始跟随这个宝宝的睡眠计时。 */
    internal fun observeTimer(babyId: Int) = roomSync.observe(babyId)

    /** 保存睡眠记录：计时（[sessionId] 非空）、补记和历史编辑共用。 */
    internal fun save(sleepRecord: SleepRecord, target: RecordMutationController.Target, sessionId: String? = null) {
        sessions.submitSleep(sleepRecord.copy(), target, sessionId)
    }

    /** 删除历史记录：不弹确认，出栈后胶囊提示里可以撤销（按原快照和原 ID 插回）。 */
    internal fun delete(record: SleepRecord, target: RecordMutationController.Target) {
        mutation.submitWithOutcome(target, RecordMutationController.Kind.DELETE, R.string.record_delete_failed) {
            val deleted = repository.deleteRecordForUndo(TimerRecordKind.SLEEP, record.sleepId, record.babyId)
                ?: throw RecordWriteException(RecordWriteFailure.RECORD_DELETED)
            BabyRecordChangeBus.notifyChanged(target.babyId)
            RecordMutationController.Outcome.Deleted(deleted)
        }
    }

    internal fun loadSleepRecordById(key: EditRecordKey) = editedRecord.load(key)
}
