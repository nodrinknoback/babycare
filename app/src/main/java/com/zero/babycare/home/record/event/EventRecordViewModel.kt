package com.zero.babycare.home.record.event

import androidx.lifecycle.viewModelScope
import com.zero.babycare.home.BabyRecordChangeBus
import com.zero.babycare.home.record.EditRecordKey
import com.zero.babycare.home.record.PersistentTimerEditor
import com.zero.babycare.home.record.RecordMutationController
import com.zero.babycare.home.record.RecordReadController
import com.zero.babycare.home.record.SessionCommitCoordinator
import com.zero.babycare.home.record.TimerRoomSync
import com.zero.babydata.domain.BabyDataHelper
import com.zero.babydata.domain.RecordWriteException
import com.zero.babydata.domain.RecordWriteFailure
import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.entity.EventRecord
import com.zero.babydata.room.BabyRepository
import com.zero.common.R
import com.zero.components.base.vm.BaseViewModel

/**
 * 活动 / 护理计时页（户外、趴卧练习、游泳、玩耍、洗澡、抚触）的数据与写入：计时命令经 [timer]，
 * 保存与删除经 [sessions] 的写入任务，结果带撤销信息。
 *
 * 作用域在 Activity 上（保存要在离开页面后继续完成），6 种活动共用这一个实例：
 * 每种活动各占一个计时槽位，页面打开时用 [observeTimer] 指定跟随哪一种。
 */
class EventRecordViewModel(private val injectedRepository: BabyRepository? = null) : BaseViewModel() {
    // 延迟获取默认数据源，让草稿状态恢复独立于数据库初始化，并支持隔离的数据层验证。
    private val repository by lazy { injectedRepository ?: BabyDataHelper.repository }
    internal val timer = PersistentTimerEditor(viewModelScope, { repository }, TimerRecordKind.EVENT)
    internal val sessions = SessionCommitCoordinator(viewModelScope, { repository }, TimerRecordKind.EVENT, timer)
    internal val mutation get() = sessions.mutation
    private val roomSync = TimerRoomSync(viewModelScope, { repository }, TimerRecordKind.EVENT, timer, { mutation })

    internal val editedRecord = RecordReadController<EditRecordKey, EventRecord>(viewModelScope) {
        repository.getEventRecordById(it.recordId)
    }

    /** 第一次从 Room 读到这个宝宝、这种活动的计时状态之前为 false：页面先不画「未开始」，免得闪一下。 */
    internal val timerLoaded get() = roomSync.loaded

    /** 页面打开时调用：开始跟随这个宝宝的这种活动的计时。 */
    internal fun observeTimer(babyId: Int, eventType: Int) = roomSync.observe(babyId, eventType)

    /** 保存活动记录：计时（[sessionId] 非空）、补记和历史编辑共用。 */
    internal fun save(record: EventRecord, target: RecordMutationController.Target, sessionId: String? = null) {
        sessions.submitEvent(record.copy(), target, sessionId)
    }

    /** 删除历史记录：不弹确认，出栈后胶囊提示里可以撤销（按原快照和原 ID 插回）。 */
    internal fun delete(record: EventRecord, target: RecordMutationController.Target) {
        mutation.submitWithOutcome(target, RecordMutationController.Kind.DELETE, R.string.record_delete_failed) {
            val deleted = repository.deleteRecordForUndo(TimerRecordKind.EVENT, record.eventId, record.babyId)
                ?: throw RecordWriteException(RecordWriteFailure.RECORD_DELETED)
            BabyRecordChangeBus.notifyChanged(target.babyId)
            RecordMutationController.Outcome.Deleted(deleted)
        }
    }

    internal fun loadEventRecordById(key: EditRecordKey) = editedRecord.load(key)
}
