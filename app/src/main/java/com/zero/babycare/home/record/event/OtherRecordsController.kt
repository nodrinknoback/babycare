package com.zero.babycare.home.record.event

import androidx.annotation.StringRes
import com.zero.babycare.home.BabyRecordChangeBus
import com.zero.babycare.home.record.QuickRecordCommands
import com.zero.babydata.domain.BabyDataHelper
import com.zero.babydata.domain.DeletedRecord
import com.zero.babydata.domain.RecordWriteException
import com.zero.babydata.domain.RecordWriteFailure
import com.zero.babydata.domain.StoredRecord
import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.entity.EventRecord
import com.zero.babydata.entity.EventType
import com.zero.babydata.room.BabyRepository
import com.zero.common.R
import com.zero.common.util.FailureLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 「其他记录」的读写编排：首页打开分组面板、选子项、尿布补充详情，以及小表单的新增 / 修改 / 删除；
 * 统计页时间轴编辑瞬时事件也走这里。
 *
 * 跑在宿主 ViewModel 的作用域里，旋转不打断写入；结果经 [results] 交给页面弹面板或显示胶囊提示。
 * 同一时间只跑一个动作，读写中再点被忽略（防连点产生重复记录）。
 */
internal class OtherRecordsController(
    private val scope: CoroutineScope,
    private val repository: () -> BabyRepository = { BabyDataHelper.repository },
    private val quickRecords: QuickRecordCommands = QuickRecordCommands(repository),
    private val now: () -> Long = System::currentTimeMillis
) {

    sealed interface Result {
        data class OpenSheet(val data: OtherRecordsSheet.Data) : Result
        /** 6 种带持久计时的活动 / 护理：进完整计时页。 */
        data class OpenTimer(val type: Int) : Result
        data class OpenForm(val form: EventFormSheet.Form) : Result
        data class Added(val record: StoredRecord) : Result
        data class Edited(val before: StoredRecord, val after: StoredRecord) : Result
        data class Deleted(val deleted: DeletedRecord) : Result
        data class Failed(@param:StringRes val messageRes: Int) : Result
    }

    private val channel = Channel<Result>(Channel.BUFFERED)
    val results: Flow<Result> = channel.receiveAsFlow()
    private var openJob: Job? = null
    // 写库操作（保存 / 删除）按锁串行执行，避免面板已收起后因前序读写尚未结束而静默丢单。
    private val writeMutex = Mutex()

    /** 打开面板前读一次：常用 4 项按近 30 天次数排序，里程碑取第一次达成的日期。 */
    fun openSheet(babyId: Int) = runOpen(R.string.data_load_failed) {
        val end = now()
        val counts = repository().getEventRecordsBetween(babyId, end - OtherRecordsCatalog.FREQUENT_WINDOW_MS, end)
            .groupingBy { it.type }.eachCount()
        val milestoneDates = EventSubtype.getSubtypes(EventCategory.MILESTONE)
            .map { it.type }
            .filter { it != EventType.MILESTONE_CUSTOM }
            .mapNotNull { type ->
                repository().getEventRecordsByType(babyId, type).minOfOrNull { it.time }?.let { type to it }
            }
            .toMap()
        Result.OpenSheet(OtherRecordsSheet.Data(OtherRecordsCatalog.frequent(counts), milestoneDates))
    }

    /** 面板里点了一项：计时类进计时页，其余打开小表单（带上次的记录，用于「上次 6.6 kg」和默认测温部位）。 */
    fun pick(babyId: Int, type: Int) {
        if (OtherRecordsCatalog.isTimed(type)) {
            channel.trySend(Result.OpenTimer(type))
            return
        }
        runOpen(R.string.data_load_failed) {
            val previous = repository().getLatestEventRecordsByType(babyId, type, 1).firstOrNull()
            Result.OpenForm(EventFormSheet.Form.create(type, presetTime = null, previous = previous))
        }
    }

    /** 尿布面板长按：带着面板上选好的时间打开尿布小表单，补充颜色、性状和量。 */
    fun openDiaperDetails(type: Int, presetTime: Long?) {
        channel.trySend(Result.OpenForm(EventFormSheet.Form.create(type, presetTime, previous = null)))
    }

    /** 时间轴点瞬时事件：读出整行再打开小表单的编辑态。 */
    fun openEdit(recordId: Int) = runOpen(R.string.data_load_failed) {
        val record = repository().getEventRecordById(recordId)
            ?: throw RecordWriteException(RecordWriteFailure.RECORD_DELETED)
        Result.OpenForm(EventFormSheet.Form.edit(record))
    }

    /** eventId 为 0 是新增（「已记录 … · 撤销」），否则是修改（「已修改 … · 撤销」）。 */
    fun save(babyId: Int, record: EventRecord) = runWrite(R.string.save_failed) {
        if (record.eventId == 0) {
            Result.Added(quickRecords.addEvent(record.copy(babyId = babyId)))
        } else {
            val before = repository().updateEventRecord(record)
            val after = repository().getEventRecordById(record.eventId) ?: record
            notifyChanged(record.babyId)
            Result.Edited(StoredRecord.Event(before), StoredRecord.Event(after))
        }
    }

    /** 删除不弹确认，靠「已删除 … · 撤销」挽回。 */
    fun delete(record: EventRecord) = runWrite(R.string.record_delete_failed) {
        val deleted = repository().deleteRecordForUndo(TimerRecordKind.EVENT, record.eventId, record.babyId)
            ?: throw RecordWriteException(RecordWriteFailure.RECORD_DELETED)
        notifyChanged(record.babyId)
        Result.Deleted(deleted)
    }

    /** 统计页时间线长按「删除」：喂奶、睡眠、事件都走这里，同样靠「已删除 … · 撤销」挽回。 */
    fun deleteRecord(kind: TimerRecordKind, recordId: Int, babyId: Int) = runWrite(R.string.record_delete_failed) {
        val deleted = repository().deleteRecordForUndo(kind, recordId, babyId)
            ?: throw RecordWriteException(RecordWriteFailure.RECORD_DELETED)
        notifyChanged(babyId)
        Result.Deleted(deleted)
    }

    /** 打开面板 / 表单的只读查询：重复连点时忽略，避免弹出两层面板。 */
    private fun runOpen(@StringRes failureRes: Int, action: suspend () -> Result) {
        if (openJob?.isActive == true) return
        openJob = scope.launch {
            val result = try {
                withContext(Dispatchers.IO) { action() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                FailureLog.warning(FailureLog.QUICK_RECORD) { failure.javaClass.simpleName }
                Result.Failed(failureRes)
            }
            channel.send(result)
        }
    }

    /** 写入与删除：串行排队，确保用户已确认的提交一定落库并返回反馈。 */
    private fun runWrite(@StringRes failureRes: Int, action: suspend () -> Result) {
        scope.launch {
            writeMutex.withLock {
                val result = try {
                    withContext(Dispatchers.IO) { action() }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    FailureLog.warning(FailureLog.QUICK_RECORD) { failure.javaClass.simpleName }
                    Result.Failed(failureRes)
                }
                channel.send(result)
            }
        }
    }

    /** 刷新首页派生状态并重排提醒；刷新失败不影响已经提交的写入。 */
    private fun notifyChanged(babyId: Int) {
        runCatching { BabyRecordChangeBus.notifyChanged(babyId) }
    }
}
