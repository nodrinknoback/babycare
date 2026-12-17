package com.zero.babycare.home.record

import com.zero.babycare.navigation.NavTarget
import com.zero.babydata.domain.DeletedRecord
import com.zero.babydata.domain.RecordWriteException
import com.zero.babydata.domain.RecordWriteFailure
import com.zero.babydata.domain.StoredRecord
import com.zero.common.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/** 写操作独立于 Fragment 存活；完成结果保留到页面恢复后消费，防止旋转重入和旧回调抢导航。 */
internal class RecordMutationController(private val scope: CoroutineScope) {
    data class Target(
        val draftId: String,
        val babyId: Int,
        val recordId: Int?,
        val source: NavTarget,
        val destination: NavTarget
    ) {
        /** 结果只能驱动发起操作的那一份表单，防止离开/换宝宝后完成事件抢走导航。 */
        fun belongsTo(draftId: String, babyId: Int?, source: NavTarget): Boolean =
            this.draftId == draftId && this.babyId == babyId && this.source == source
    }

    enum class Kind { SAVE, DELETE }

    enum class Field { START, END, LEFT_DURATION, RIGHT_DURATION, AMOUNT }
    class ValidationFailure(val messageRes: Int, val field: Field) : IllegalArgumentException()

    /**
     * 写入成功后的结果，页面出栈时据此给胶囊提示（docs/ui-guidelines.md「确认与撤销」）。
     * 常规保存不再弹确认框：新增、编辑、删除都可以在提示里撤销，计时保存可以「继续计时」。
     */
    sealed interface Outcome {
        /** 新增：「已记录 … · 撤销」。 */
        data class Added(val record: StoredRecord) : Outcome
        /** 编辑：「已修改 … · 撤销」，按改后的 [after] 称呼，撤销时写回 [before]。 */
        data class Edited(val before: StoredRecord, val after: StoredRecord) : Outcome
        /** 删除：「已删除 … · 撤销」。 */
        data class Deleted(val deleted: DeletedRecord) : Outcome
        /** 计时保存：「已保存 母乳 12分08秒 · 继续计时」。 */
        data class TimerSaved(val record: StoredRecord, val durationMs: Long) : Outcome
        /** 喂奶计时超过 2 小时：只停下、不保存，页面留在待保存态提示「时间对吗？」，用户再点「保存」才入库。 */
        data object HeldForCheck : Outcome
    }

    sealed interface State {
        data object Idle : State
        data class Running(val target: Target, val kind: Kind, val operationId: Long) : State
        data class Finished(val target: Target, val kind: Kind, val operationId: Long, val errorRes: Int? = null,
            val field: Field? = null, val outcome: Outcome? = null) : State
    }

    private val mutableState = MutableStateFlow<State>(State.Idle)
    private val sequence = AtomicLong()
    val state: StateFlow<State> = mutableState.asStateFlow()
    val isPending: Boolean get() = mutableState.value != State.Idle

    /** 没有撤销信息的写入（旧页面）：结果里不带 [Outcome]。 */
    fun submit(target: Target, kind: Kind, errorRes: Int, operation: suspend () -> Unit): Boolean =
        submitWithOutcome(target, kind, errorRes) { operation(); null }

    /** 原子占用一直保持到结果被消费，同一 ViewModel 的重复点击/重建无法插入第二次写入。 */
    fun submitWithOutcome(target: Target, kind: Kind, errorRes: Int, operation: suspend () -> Outcome?): Boolean {
        val operationId = sequence.incrementAndGet()
        val running = State.Running(target, kind, operationId)
        if (!mutableState.compareAndSet(State.Idle, running)) return false
        scope.launch {
            try {
                val outcome = operation()
                mutableState.value = State.Finished(target, kind, operationId, outcome = outcome)
            } catch (cancelled: CancellationException) {
                mutableState.compareAndSet(running, State.Idle)
                throw cancelled
            } catch (failure: ValidationFailure) {
                mutableState.value = State.Finished(target, kind, operationId, failure.messageRes, failure.field)
            } catch (failure: CompletedTimerDurationPreview.InvalidRange) {
                mutableState.value = State.Finished(target, kind, operationId, R.string.timer_invalid_change,
                    if (failure.startField) Field.START else Field.END)
            } catch (failure: com.zero.babydata.domain.TimerOperationException) {
                val message = when (failure.reason) {
                    com.zero.babydata.domain.TimerFailure.NEEDS_REVIEW -> R.string.timer_review_required
                    com.zero.babydata.domain.TimerFailure.STALE_REVISION,
                    com.zero.babydata.domain.TimerFailure.NOT_FOUND -> R.string.record_draft_already_saved
                    else -> R.string.timer_invalid_change
                }
                mutableState.value = State.Finished(target, kind, operationId, message)
            } catch (failure: RecordWriteException) {
                // 冷进程恢复后的旧草稿不能覆盖已修改或已删除的记录，页面保留输入并解释原因。
                val message = when (failure.reason) {
                    RecordWriteFailure.CONTENT_CONFLICT -> R.string.record_draft_already_saved
                    RecordWriteFailure.RECORD_DELETED -> R.string.record_draft_record_deleted
                    else -> errorRes
                }
                mutableState.value = State.Finished(target, kind, operationId, message)
            } catch (_: Exception) {
                mutableState.value = State.Finished(target, kind, operationId, errorRes)
            }
        }
        return true
    }

    /** 验证失败也沿用同一个一次性结果通道，不保存 Fragment 回调。 */
    fun reject(target: Target, kind: Kind, errorRes: Int) {
        mutableState.compareAndSet(State.Idle, State.Finished(target, kind, sequence.incrementAndGet(), errorRes))
    }

    fun consume(result: State.Finished): Boolean = mutableState.compareAndSet(result, State.Idle)
}
