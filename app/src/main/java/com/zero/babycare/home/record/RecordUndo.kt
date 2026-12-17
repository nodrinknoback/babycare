package com.zero.babycare.home.record

import android.os.Handler
import android.os.Looper
import androidx.annotation.StringRes
import com.zero.babycare.home.BabyRecordChangeBus
import com.zero.babydata.domain.BabyDataHelper
import com.zero.babydata.domain.DeletedRecord
import com.zero.babydata.domain.RecordWriteException
import com.zero.babydata.domain.StoredRecord
import com.zero.babydata.domain.TimerFailure
import com.zero.babydata.domain.TimerOperationException
import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.room.BabyRepository
import com.zero.common.R
import com.zero.common.util.FailureLog
import com.zero.common.util.TimerClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 胶囊提示里「撤销」「继续计时」要执行的反向操作（规则见 docs/ui-guidelines.md「确认与撤销」）。
 * 只带记录快照和身份，不持有页面：发起操作的页面在 5 秒内出栈或旋转重建，反向操作照常完成。
 */
internal sealed interface RecordUndo {
    val babyId: Int

    /** 撤销刚新增的一条记录（一键尿布、配方奶面板、小表单）：直接删掉它。 */
    data class RemoveInserted(val kind: TimerRecordKind, override val babyId: Int, val recordId: Int) : RecordUndo

    /** 撤销删除：宝宝没被覆盖导入替换时，按原快照和原 ID 插回。 */
    data class RestoreDeleted(val deleted: DeletedRecord) : RecordUndo {
        override val babyId: Int get() = deleted.snapshot.babyId
    }

    /** 撤销编辑：把编辑前的整行写回去。 */
    data class RevertEdit(val before: StoredRecord) : RecordUndo {
        override val babyId: Int get() = before.babyId
    }

    /**
     * 计时「结束并保存」后的「继续计时」：同一槽位没被新计时占用时改回进行中，换新的 sessionId。
     * [eventType] 只对活动计时有意义：活动按事件类型各占一个槽位。
     */
    data class ContinueTimer(val kind: TimerRecordKind, override val babyId: Int, val recordId: Int,
        val eventType: Int? = null) : RecordUndo
}

/**
 * 在进程级作用域里执行 [RecordUndo]：胶囊提示可能比页面活得久（页面出栈后提示还在），
 * 所以不用页面或 ViewModel 的作用域。写库后经 [BabyRecordChangeBus] 刷新首页、提醒和计时通知。
 */
internal object RecordUndoRunner {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    // 快速连点「撤销」或多个提示先后触发时按顺序执行。
    private val mutex = Mutex()

    /**
     * @param onFailure 失败时在主线程回调要显示的文案；成功不回调，界面由 Room 和变更总线自己刷新
     */
    fun run(
        undo: RecordUndo,
        repository: () -> BabyRepository = { BabyDataHelper.repository },
        onFailure: (messageRes: Int) -> Unit = {}
    ) {
        scope.launch {
            val failure = try {
                mutex.withLock { execute(undo, repository()) }
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                FailureLog.warning(FailureLog.RECORD_UNDO) { error.javaClass.simpleName }
                messageFor(undo, error)
            }
            runCatching { BabyRecordChangeBus.notifyChanged(undo.babyId) }
            if (failure != null) mainHandler.post { onFailure(failure) }
        }
    }

    /**
     * 「继续计时」的槽位守望：同一宝宝的同一计时槽位出现了别的进行中记录（如提示还在时又开始了一次喂奶），
     * 在主线程回调 [onOccupied]，胶囊提示随即关闭，不再提供这个动作。提示关闭时取消返回的 Job。
     * 守望之外的竞争（通知按钮恰好同时开始）仍由 RecordTimerRepository.reopenCompleted 的事务兜底。
     */
    fun watchSlot(
        undo: RecordUndo.ContinueTimer,
        repository: () -> BabyRepository = { BabyDataHelper.repository },
        onOccupied: () -> Unit
    ): Job = scope.launch {
        repository().timers.observeUnfinished(undo.babyId).first { timers ->
            timers.any { it.ref.kind == undo.kind && it.ref.recordId != undo.recordId &&
                (undo.kind != TimerRecordKind.EVENT || it.event?.type == undo.eventType) }
        }
        mainHandler.post(onOccupied)
    }

    private suspend fun execute(undo: RecordUndo, repository: BabyRepository) {
        when (undo) {
            is RecordUndo.RemoveInserted -> repository.removeInsertedRecord(undo.kind, undo.recordId, undo.babyId)
            is RecordUndo.RestoreDeleted -> repository.restoreDeletedRecord(undo.deleted)
            is RecordUndo.RevertEdit -> repository.revertRecordEdit(undo.before)
            is RecordUndo.ContinueTimer ->
                repository.timers.reopenCompleted(undo.kind, undo.babyId, undo.recordId, TimerClock.snapshot())
        }
    }

    @StringRes
    private fun messageFor(undo: RecordUndo, error: Exception): Int = when {
        undo is RecordUndo.ContinueTimer &&
            (error as? TimerOperationException)?.reason == TimerFailure.SLOT_OCCUPIED -> R.string.timer_continue_slot_busy
        undo is RecordUndo.ContinueTimer -> R.string.timer_continue_failed
        error is RecordWriteException -> R.string.undo_record_changed
        else -> R.string.undo_failed
    }
}
