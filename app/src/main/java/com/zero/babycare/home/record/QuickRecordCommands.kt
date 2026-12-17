package com.zero.babycare.home.record

import com.zero.babycare.home.BabyRecordChangeBus
import com.zero.babydata.domain.BabyDataHelper
import com.zero.babydata.domain.StoredRecord
import com.zero.babydata.entity.EventRecord
import com.zero.babydata.entity.FeedingRecord
import com.zero.babydata.room.BabyRepository
import com.zero.common.util.FailureLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID

/**
 * 不经过记录页的瞬时新增：首页一键尿布、配方奶面板、其他记录的小表单。
 * 点一下就保存、不弹确认，返回保存后的完整快照，界面拿它显示「已记录 … · 撤销」。
 *
 * 每次调用用新的 requestId 写入回执；连点由界面 500ms 防抖和这里的顺序锁一起挡住。
 */
internal class QuickRecordCommands(
    private val repository: () -> BabyRepository = { BabyDataHelper.repository }
) {
    private val mutex = Mutex()

    suspend fun addEvent(record: EventRecord): StoredRecord.Event = write(record.babyId) {
        val id = repository().insertEventRecordOnce(record.copy(eventId = 0), UUID.randomUUID().toString())
        StoredRecord.Event(requireNotNull(repository().getEventRecordById(id)))
    }

    suspend fun addFeeding(record: FeedingRecord): StoredRecord.Feeding = write(record.babyId) {
        val id = repository().insertFeedingRecordOnce(record.copy(feedingId = 0), UUID.randomUUID().toString())
        StoredRecord.Feeding(requireNotNull(repository().getFeedingRecordById(id)))
    }

    private suspend fun <T : StoredRecord> write(babyId: Int, action: suspend () -> T): T = mutex.withLock {
        val saved = try {
            withContext(Dispatchers.IO) { action() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            FailureLog.warning(FailureLog.QUICK_RECORD) { failure.javaClass.simpleName }
            throw failure
        }
        // 刷新首页派生状态并重排提醒；刷新失败不影响已经提交的写入。
        runCatching { BabyRecordChangeBus.notifyChanged(babyId) }
        saved
    }
}
