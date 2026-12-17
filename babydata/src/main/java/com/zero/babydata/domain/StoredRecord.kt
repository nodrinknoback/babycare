package com.zero.babydata.domain

import com.zero.babydata.entity.EventRecord
import com.zero.babydata.entity.FeedingRecord
import com.zero.babydata.entity.SleepRecord

/**
 * 一条已保存记录的完整快照（含原 ID）。撤销删除、撤销编辑都按它原样写回，
 * 不经过表单重新拼装，所以页面上没展示的旧字段（场景、心情、计时片段）也不会丢。
 */
sealed interface StoredRecord {
    val kind: TimerRecordKind
    val babyId: Int
    val recordId: Int

    data class Feeding(val record: FeedingRecord) : StoredRecord {
        override val kind get() = TimerRecordKind.FEEDING
        override val babyId get() = record.babyId
        override val recordId get() = record.feedingId
    }

    data class Sleep(val record: SleepRecord) : StoredRecord {
        override val kind get() = TimerRecordKind.SLEEP
        override val babyId get() = record.babyId
        override val recordId get() = record.sleepId
    }

    data class Event(val record: EventRecord) : StoredRecord {
        override val kind get() = TimerRecordKind.EVENT
        override val babyId get() = record.babyId
        override val recordId get() = record.eventId
    }
}

/**
 * 删除时一起记下宝宝的 stableId：覆盖导入会删掉宝宝再按备份重建，
 * 撤销前比对 stableId，宝宝已被替换就不再把旧记录插回去。
 */
data class DeletedRecord(val snapshot: StoredRecord, val babyStableId: String)
