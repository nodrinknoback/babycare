package com.zero.babydata.room

import android.content.Context
import androidx.room.withTransaction
import com.zero.babydata.entity.BabyInfo
import com.zero.babydata.entity.ChildDailyRecord
import com.zero.babydata.entity.EventRecord
import com.zero.babydata.entity.EventType
import com.zero.babydata.entity.FeedingRecord
import com.zero.babydata.entity.FeedingType
import com.zero.babydata.entity.SleepRecord
import com.zero.babydata.domain.RecordDurationCalculator
import com.zero.babydata.domain.RecordWriteException
import com.zero.babydata.domain.RecordWriteFailure
import com.zero.babydata.domain.RecordWritePayload
import com.zero.babydata.domain.TimerRecordNormalizer
import com.zero.babydata.domain.TimerMetadataCodec
import com.zero.babydata.domain.DurationBasis
import com.zero.babydata.domain.DeletedRecord
import com.zero.babydata.domain.FormulaAmountHistory
import com.zero.babydata.domain.StoredRecord
import com.zero.babydata.domain.TimerRecordKind
import com.zero.common.util.TimerClock
import com.zero.babydata.entity.RecordWriteReceipt
import com.zero.babydata.entity.BabyCreationReceipt
import com.zero.babydata.domain.BabyWriteException
import com.zero.babydata.domain.BabyWriteFailure
import java.util.UUID
import java.time.LocalDate
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * BabyCare 数据访问边界。
 *
 * 所有一次性 Room 操作都通过挂起函数暴露，让调用方获得真实的成功或失败结果；
 * 持续观察的数据使用 Flow，避免回调线程与生命周期脱节。
 */
class BabyRepository(private val database: BabyDatabase) {
    constructor(context: Context) : this(BabyDatabase.getInstance(context))

    /** 所有计时命令和未完成查询集中在同一 Room 边界，调用方不再直接写 MMKV 会话。 */
    val timers: RecordTimerRepository by lazy { RecordTimerRepository(database) }

    private val babyInfoDao = database.babyInfoDao()
    private val feedingRecordDao = database.feedingRecordDao()
    private val sleepRecordDao = database.sleepRecordDao()
    private val childDailyRecordDao = database.childDailyRecordDao()
    private val eventRecordDao = database.eventRecordDao()
    private val recordWriteReceiptDao = database.recordWriteReceiptDao()

    // ==================== BabyInfo ====================

    suspend fun insertBabyInfo(babyInfo: BabyInfo): Int {
        // 回填 Room 生成的主键，保证随后写入的记录不会继续引用 babyId=0。
        return babyInfoDao.insertBabyInfo(babyInfo).toInt().also { babyInfo.babyId = it }
    }

    /** stableId 随新建草稿保存；回执与宝宝同事务提交，重试保留后来编辑，删除后不复活。 */
    suspend fun insertBabyInfoOnce(babyInfo: BabyInfo): Int {
        val snapshot = babyInfo.copy(babyId = 0)
        val normalizedId = runCatching { UUID.fromString(snapshot.stableId).toString() }.getOrNull()
        if (normalizedId == null || normalizedId != snapshot.stableId ||
            !snapshot.birthWeight.isFinite() || !snapshot.birthHeight.isFinite()) {
            throw BabyWriteException(BabyWriteFailure.INVALID_REQUEST)
        }
        // 业务摘要刻意不含身份；历史 UUID 的大小写兼容不能改变既有回执摘要协议。
        val payloadHash = RecordWritePayload.baby(snapshot)
        return database.withTransaction {
            val receipts = database.babyCreationReceiptDao()
            val receipt = receipts.getReceipt(normalizedId)
            if (receipt != null) {
                if (receipt.payloadHash != payloadHash) throw BabyWriteException(BabyWriteFailure.CONTENT_CONFLICT)
                val saved = babyInfoDao.getBabyInfo(receipt.babyId)
                // 只承认回执原本地 ID 下的完整 UUID；删除或覆盖后的同 UUID 新行不能重绑。
                if (saved == null || !saved.stableId.equals(normalizedId, ignoreCase = true)) {
                    throw BabyWriteException(BabyWriteFailure.BABY_DELETED)
                }
                return@withTransaction receipt.babyId
            }
            // 已通过备份恢复的相同身份也不能重复创建；首次绑定时只接受完全相同的业务内容。
            val existing = babyInfoDao.findBabyByStableId(normalizedId) ?: run {
                // 历史备份允许大写 UUID；没有精确目标时只绑定唯一候选，不改写其原始身份。
                val candidates = babyInfoDao.findBabiesByStableIdIgnoringCase(normalizedId)
                if (candidates.size > 1) throw BabyWriteException(BabyWriteFailure.CONTENT_CONFLICT)
                candidates.singleOrNull()
            }
            if (existing != null && RecordWritePayload.baby(existing) != payloadHash) {
                throw BabyWriteException(BabyWriteFailure.CONTENT_CONFLICT)
            }
            val id = existing?.babyId ?: babyInfoDao.insertBabyInfo(snapshot).toInt()
            receipts.insertReceipt(BabyCreationReceipt(normalizedId, id, payloadHash))
            id
        }
    }

    /** 身份核验与更新同事务，删除/覆盖期间的旧编辑不能将零行更新当作成功。 */
    suspend fun updateBabyInfoIfPresent(babyInfo: BabyInfo): Boolean {
        val snapshot = babyInfo.copy()
        return database.withTransaction {
            if (babyInfoDao.getBabyInfo(snapshot.babyId)?.stableId != snapshot.stableId) return@withTransaction false
            babyInfoDao.updateBabyInfo(snapshot)
            true
        }
    }

    suspend fun updateBabyInfo(babyInfo: BabyInfo) = babyInfoDao.updateBabyInfo(babyInfo)

    suspend fun deleteBabyInfo(babyInfo: BabyInfo) = babyInfoDao.deleteBabyInfo(babyInfo)

    suspend fun getBabyInfo(babyId: Int): BabyInfo? = babyInfoDao.getBabyInfo(babyId)

    suspend fun getAllBabyInfo(): List<BabyInfo> = babyInfoDao.getAllBabyInfo()

    fun observeAllBabyInfo(): Flow<List<BabyInfo>> = babyInfoDao.observeAllBabyInfo()

    // ==================== FeedingRecord ====================

    suspend fun insertFeedingRecord(feedingRecord: FeedingRecord) {
        feedingRecordDao.insertFeedingRecord(feedingRecord)
    }

    /** 同一草稿的跨进程重试只提交一次；自增 ID 和创建时间不参与业务内容比较。 */
    suspend fun insertFeedingRecordOnce(record: FeedingRecord, requestId: String): Int {
        val snapshot = TimerRecordNormalizer.feeding(record.copy(feedingId = 0), null, TimerClock.snapshot())
        return insertRecordOnce(
            requestId, snapshot.babyId, RecordWritePayload.FEEDING, RecordWritePayload.feeding(snapshot),
            insert = { feedingRecordDao.insertFeedingRecord(snapshot) },
            recordOwner = { feedingRecordDao.getFeedingRecordById(it)?.babyId }
        )
    }

    /** 会话清理恢复只确认已有提交，不把未提交会话变成新记录。 */
    suspend fun findCommittedFeedingRecord(record: FeedingRecord, requestId: String): Int? {
        val snapshot = TimerRecordNormalizer.feeding(record.copy(), null, TimerClock.snapshot())
        return findCommittedRecord(requestId, snapshot.babyId, RecordWritePayload.FEEDING,
            RecordWritePayload.feeding(snapshot)) { feedingRecordDao.getFeedingRecordById(it)?.babyId }
    }

    /** 返回编辑前的那一行，撤销编辑时原样写回。 */
    suspend fun updateFeedingRecord(feedingRecord: FeedingRecord): FeedingRecord {
        val snapshot = feedingRecord.copy()
        return database.withTransaction {
            // 覆盖/删除可能先于排队的编辑提交；零行更新不能伪报保存成功，也不能迁移宝宝归属。
            val existing = feedingRecordDao.getFeedingRecordById(snapshot.feedingId)
            if (existing == null || existing.babyId != snapshot.babyId) {
                throw RecordWriteException(RecordWriteFailure.RECORD_DELETED)
            }
            feedingRecordDao.updateFeedingRecord(TimerRecordNormalizer.feeding(snapshot, existing, TimerClock.snapshot()))
            existing
        }
    }

    suspend fun deleteFeedingRecord(feedingRecord: FeedingRecord) =
        feedingRecordDao.deleteFeedingRecord(feedingRecord)

    suspend fun deleteFeedingRecordById(feedingId: Int) =
        feedingRecordDao.deleteFeedingRecordById(feedingId)

    suspend fun getAllFeedingRecords(babyId: Int): List<FeedingRecord> =
        feedingRecordDao.getAllFeedingRecords(babyId)

    suspend fun getFeedingRecordsForDay(
        babyId: Int,
        startOfDay: Long,
        endOfDay: Long
    ): List<FeedingRecord> = feedingRecordDao.getFeedingRecordsForDay(babyId, startOfDay, endOfDay)

    suspend fun getFeedingRecordsIntersectingDay(
        babyId: Int,
        startOfDay: Long,
        endOfDay: Long
    ): List<FeedingRecord> = feedingRecordDao.getFeedingRecordsIntersectingDay(babyId, startOfDay, endOfDay)

    suspend fun getFeedingRecordsIntersectingRange(
        babyId: Int,
        startTime: Long,
        endTime: Long
    ): List<FeedingRecord> = feedingRecordDao.getFeedingRecordsIntersectingRange(babyId, startTime, endTime)

    suspend fun getFeedingRecordsBetween(
        babyId: Int,
        startTime: Long,
        endTime: Long
    ): List<FeedingRecord> = feedingRecordDao.getFeedingRecordsBetween(babyId, startTime, endTime)

    /**
     * 配方奶表单的依据：近 [days] 天填过的奶量（新的在前，用来挑常用量）和最近一次的奶量（步进起点，不限时间）。
     */
    suspend fun getFormulaAmountHistory(babyId: Int, now: Long, days: Int = 30): FormulaAmountHistory {
        val since = now - java.util.concurrent.TimeUnit.DAYS.toMillis(days.toLong())
        return FormulaAmountHistory(
            recentMl = feedingRecordDao.getAmountsSince(babyId, FeedingType.FORMULA.type, since),
            lastMl = feedingRecordDao.getLastAmount(babyId, FeedingType.FORMULA.type)
        )
    }

    suspend fun getLastFeedingRecord(babyId: Int): FeedingRecord? =
        (listOfNotNull(feedingRecordDao.getLastFeedingRecord(babyId)) +
            feedingRecordDao.getRecentUnmeasuredFeedings(babyId, 1, FeedingType.entries.map { it.type }))
            .maxWithOrNull(compareBy<FeedingRecord> { com.zero.babydata.domain.RecordReferenceTime.feeding(it) }
                .thenBy { it.feedingStart }.thenBy { it.feedingId })

    suspend fun getRecentFeedings(babyId: Int, limit: Int): List<FeedingRecord> =
        feedingRecordDao.getRecentFeedings(babyId, limit)

    /** 最近一次已完成的母乳 / 混合喂养：喂奶页据此给上次那一侧标「上次」。 */
    suspend fun getLastBreastFeeding(babyId: Int): FeedingRecord? = feedingRecordDao.getRecentCompletedMilkFeedings(
        babyId, 1, listOf(FeedingType.BREAST.type, FeedingType.MIXED.type)).firstOrNull()

    /** 预测只使用最近已完成的奶类记录，限制在数据库筛选之后生效。 */
    suspend fun getRecentCompletedMilkFeedings(babyId: Int, limit: Int): List<FeedingRecord> {
        if (limit <= 0) return emptyList()
        val milkTypes = listOf(FeedingType.BREAST.type, FeedingType.FORMULA.type, FeedingType.MIXED.type)
        return (feedingRecordDao.getRecentCompletedMilkFeedings(babyId, limit, milkTypes) +
            feedingRecordDao.getRecentUnmeasuredFeedings(babyId, limit, milkTypes))
            .sortedWith(compareByDescending<FeedingRecord> { com.zero.babydata.domain.RecordReferenceTime.feeding(it) }
                .thenByDescending { it.feedingStart }.thenByDescending { it.feedingId }).take(limit)
    }

    suspend fun getFeedingRecordById(feedingId: Int): FeedingRecord? =
        feedingRecordDao.getFeedingRecordById(feedingId)

    // ==================== SleepRecord ====================

    suspend fun insertSleepRecord(sleepRecord: SleepRecord) {
        sleepRecordDao.insertSleepRecord(sleepRecord)
    }

    suspend fun insertSleepRecordOnce(record: SleepRecord, requestId: String): Int {
        val snapshot = TimerRecordNormalizer.sleep(record.copy(sleepId = 0), null, TimerClock.snapshot())
        return insertRecordOnce(
            requestId, snapshot.babyId, RecordWritePayload.SLEEP, RecordWritePayload.sleep(snapshot),
            insert = { sleepRecordDao.insertSleepRecord(snapshot) },
            recordOwner = { sleepRecordDao.getSleepRecordById(it)?.babyId }
        )
    }

    suspend fun findCommittedSleepRecord(record: SleepRecord, requestId: String): Int? {
        val snapshot = TimerRecordNormalizer.sleep(record.copy(), null, TimerClock.snapshot())
        return findCommittedRecord(requestId, snapshot.babyId, RecordWritePayload.SLEEP,
            RecordWritePayload.sleep(snapshot)) { sleepRecordDao.getSleepRecordById(it)?.babyId }
    }

    /** 返回编辑前的那一行，撤销编辑时原样写回。 */
    suspend fun updateSleepRecord(sleepRecord: SleepRecord): SleepRecord {
        val snapshot = sleepRecord.copy()
        return database.withTransaction {
            val existing = sleepRecordDao.getSleepRecordById(snapshot.sleepId)
            if (existing == null || existing.babyId != snapshot.babyId) {
                throw RecordWriteException(RecordWriteFailure.RECORD_DELETED)
            }
            sleepRecordDao.updateSleepRecord(TimerRecordNormalizer.sleep(snapshot, existing, TimerClock.snapshot()))
            existing
        }
    }

    suspend fun deleteSleepRecord(sleepRecord: SleepRecord) =
        sleepRecordDao.deleteSleepRecord(sleepRecord)

    suspend fun deleteSleepRecordById(sleepId: Int) =
        sleepRecordDao.deleteSleepRecordById(sleepId)

    suspend fun getAllSleepRecords(babyId: Int): List<SleepRecord> =
        sleepRecordDao.getAllSleepRecords(babyId)

    suspend fun getSleepRecordsForDay(
        babyId: Int,
        startOfDay: Long,
        endOfDay: Long
    ): List<SleepRecord> = sleepRecordDao.getSleepRecordsForDay(babyId, startOfDay, endOfDay)

    suspend fun getSleepRecordsIntersectingDay(
        babyId: Int,
        startOfDay: Long,
        endOfDay: Long
    ): List<SleepRecord> = sleepRecordDao.getSleepRecordsIntersectingDay(babyId, startOfDay, endOfDay)

    suspend fun getSleepRecordsIntersectingRange(
        babyId: Int,
        startTime: Long,
        endTime: Long
    ): List<SleepRecord> = sleepRecordDao.getSleepRecordsIntersectingRange(babyId, startTime, endTime)

    suspend fun getSleepRecordsBetween(
        babyId: Int,
        startTime: Long,
        endTime: Long
    ): List<SleepRecord> = sleepRecordDao.getSleepRecordsBetween(babyId, startTime, endTime)

    suspend fun getLastSleepRecord(babyId: Int): SleepRecord? =
        sleepRecordDao.getLastSleepRecord(babyId)

    suspend fun getRecentSleeps(babyId: Int, limit: Int): List<SleepRecord> =
        sleepRecordDao.getRecentSleeps(babyId, limit)

    suspend fun getRecentCompletedSleeps(babyId: Int, limit: Int): List<SleepRecord> =
        sleepRecordDao.getRecentCompletedSleeps(babyId, limit)

    suspend fun getSleepRecordById(sleepId: Int): SleepRecord? =
        sleepRecordDao.getSleepRecordById(sleepId)

    // ==================== ChildDailyRecord ====================

    suspend fun insertChildDailyRecord(record: ChildDailyRecord) =
        childDailyRecordDao.insertChildDailyRecord(record)

    suspend fun updateChildDailyRecord(record: ChildDailyRecord) =
        childDailyRecordDao.updateChildDailyRecord(record)

    suspend fun deleteChildDailyRecord(record: ChildDailyRecord) =
        childDailyRecordDao.deleteChildDailyRecord(record)

    suspend fun getChildDailyRecordByDate(babyId: Int, recordDate: Long): ChildDailyRecord? =
        childDailyRecordDao.getRecordByDate(babyId, recordDate)

    suspend fun getAllChildDailyRecords(babyId: Int): List<ChildDailyRecord> =
        childDailyRecordDao.getAllRecordsByBabyId(babyId)

    fun observeAllChildDailyRecords(babyId: Int): Flow<List<ChildDailyRecord>> =
        childDailyRecordDao.observeAllRecordsByBabyId(babyId)

    suspend fun updateOrInsertChildDailyRecord(
        babyId: Int,
        recordDate: Long,
        weight: Float? = null,
        height: Float? = null,
        headCircumference: Float? = null,
        pic: String? = null,
        extra: String? = null
    ) = childDailyRecordDao.updateOrInsert(
        babyId = babyId,
        recordDate = recordDate,
        weight = weight,
        height = height,
        headCircumference = headCircumference,
        pic = pic,
        extra = extra
    )

    // ==================== EventRecord ====================

    suspend fun insertEventRecord(record: EventRecord) {
        eventRecordDao.insertEventRecord(record)
    }

    suspend fun insertEventRecordOnce(record: EventRecord, requestId: String): Int {
        val snapshot = TimerRecordNormalizer.event(record.copy(eventId = 0), null, TimerClock.snapshot())
        return insertRecordOnce(
            requestId, snapshot.babyId, RecordWritePayload.EVENT, RecordWritePayload.event(snapshot),
            insert = { eventRecordDao.insertEventRecord(snapshot) },
            recordOwner = { eventRecordDao.getEventRecordById(it)?.babyId }
        )
    }

    /** 记录和回执一起提交或回滚；只保存摘要，避免重复保存敏感正文。 */
    private suspend fun insertRecordOnce(
        requestId: String,
        babyId: Int,
        recordType: Int,
        payloadHash: String,
        insert: suspend () -> Long,
        recordOwner: suspend (Int) -> Int?
    ): Int {
        val normalizedRequestId = RecordWritePayload.requestId(requestId, babyId)
        return database.withTransaction {
            // 覆盖导入/删除宝宝会使旧草稿的本机 ID 失效，不按姓名或备份身份转移写入目标。
            if (babyInfoDao.getBabyInfo(babyId) == null) {
                throw RecordWriteException(RecordWriteFailure.BABY_NOT_FOUND)
            }
            val receipt = recordWriteReceiptDao.getReceipt(normalizedRequestId)
            if (receipt != null) {
                return@withTransaction validateCommittedRecord(receipt, babyId, recordType, payloadHash, recordOwner)
            }
            val recordId = insert().toInt()
            recordWriteReceiptDao.insertReceipt(RecordWriteReceipt(
                requestId = normalizedRequestId,
                babyId = babyId,
                recordType = recordType,
                recordId = recordId,
                payloadHash = payloadHash
            ))
            recordId
        }
    }

    /** 损坏会话缺少冻结正文时只查询请求是否已提交，不向界面暴露回执摘要或业务内容。 */
    suspend fun hasRecordWriteReceipt(requestId: String): Boolean = database.withTransaction {
        // 此查询尚无宝宝信息；使用既有 UUID 校验，正数仅满足该工具的独立参数前置条件。
        val normalized = RecordWritePayload.requestId(requestId, babyId = 1)
        recordWriteReceiptDao.getReceipt(normalized) != null
    }

    private suspend fun findCommittedRecord(
        requestId: String,
        babyId: Int,
        recordType: Int,
        payloadHash: String,
        recordOwner: suspend (Int) -> Int?
    ): Int? = database.withTransaction {
        val normalized = RecordWritePayload.requestId(requestId, babyId)
        val receipt = recordWriteReceiptDao.getReceipt(normalized) ?: return@withTransaction null
        if (babyInfoDao.getBabyInfo(babyId) == null) {
            throw RecordWriteException(RecordWriteFailure.BABY_NOT_FOUND)
        }
        validateCommittedRecord(receipt, babyId, recordType, payloadHash, recordOwner)
    }

    /** 查询与重复插入采用同一核验次序；确认原请求成功时保留后来主动编辑的内容。 */
    private suspend fun validateCommittedRecord(
        receipt: RecordWriteReceipt,
        babyId: Int,
        recordType: Int,
        payloadHash: String,
        recordOwner: suspend (Int) -> Int?
    ): Int {
        if (receipt.babyId != babyId || receipt.recordType != recordType) {
            throw RecordWriteException(RecordWriteFailure.CONTENT_CONFLICT)
        }
        val owner = recordOwner(receipt.recordId)
            ?: throw RecordWriteException(RecordWriteFailure.RECORD_DELETED)
        if (owner != babyId || receipt.payloadHash != payloadHash) {
            throw RecordWriteException(RecordWriteFailure.CONTENT_CONFLICT)
        }
        return receipt.recordId
    }

    /** 返回编辑前的那一行，撤销编辑时原样写回。 */
    suspend fun updateEventRecord(record: EventRecord): EventRecord {
        val snapshot = record.copy()
        return database.withTransaction {
            val existing = eventRecordDao.getEventRecordById(snapshot.eventId)
            if (existing == null || existing.babyId != snapshot.babyId) {
                throw RecordWriteException(RecordWriteFailure.RECORD_DELETED)
            }
            eventRecordDao.updateEventRecord(TimerRecordNormalizer.event(snapshot, existing, TimerClock.snapshot()))
            existing
        }
    }

    suspend fun deleteEventRecord(record: EventRecord) = eventRecordDao.deleteEventRecord(record)

    suspend fun getAllEventRecords(babyId: Int): List<EventRecord> =
        eventRecordDao.getAllEventRecord(babyId)

    suspend fun getEventRecordsByType(babyId: Int, type: Int): List<EventRecord> =
        eventRecordDao.getAllEventRecordByType(babyId, type)

    suspend fun getLatestEventRecordsByType(
        babyId: Int,
        type: Int,
        limit: Int
    ): List<EventRecord> = eventRecordDao.getLatestEventRecordsByType(babyId, type, limit)

    suspend fun getEventRecordsForDay(
        babyId: Int,
        startOfDay: Long,
        endOfDay: Long
    ): List<EventRecord> = eventRecordDao.getEventRecordsForDay(babyId, startOfDay, endOfDay)

    suspend fun getEventRecordsBetween(
        babyId: Int,
        startTime: Long,
        endTime: Long
    ): List<EventRecord> = eventRecordDao.getEventRecordsBetween(babyId, startTime, endTime)

    /** 某一大类（EventType.CATEGORY_*）最近一条已完成记录的时间，首页「最近」行显示距上次。 */
    suspend fun getLatestEventTimeInCategory(babyId: Int, category: Int): Long? =
        eventRecordDao.getLatestEventTimeInTypeRange(babyId, category, category + 100)

    suspend fun deleteEventRecordById(eventId: Int) =
        eventRecordDao.deleteEventRecordById(eventId)

    suspend fun getEventRecordById(eventId: Int): EventRecord? =
        eventRecordDao.getEventRecordById(eventId)

    // ==================== 撤销 ====================

    /**
     * 删除一条已完成记录，并返回删除前的快照与宝宝 stableId，供胶囊提示里的「撤销」原样插回。
     * 未完成的计时不走这里：放弃计时必须先确认，不提供撤销。记录已不在或不属于该宝宝时返回 null。
     */
    suspend fun deleteRecordForUndo(kind: TimerRecordKind, recordId: Int, babyId: Int): DeletedRecord? =
        database.withTransaction {
            val baby = babyInfoDao.getBabyInfo(babyId) ?: return@withTransaction null
            val snapshot: StoredRecord = when (kind) {
                TimerRecordKind.FEEDING -> feedingRecordDao.getFeedingRecordById(recordId)?.let(StoredRecord::Feeding)
                TimerRecordKind.SLEEP -> sleepRecordDao.getSleepRecordById(recordId)?.let(StoredRecord::Sleep)
                TimerRecordKind.EVENT -> eventRecordDao.getEventRecordById(recordId)?.let(StoredRecord::Event)
            }?.takeIf { it.babyId == babyId } ?: return@withTransaction null
            if (timerStatusOf(snapshot) != com.zero.babydata.domain.TimerStatus.COMPLETED.code) {
                throw RecordWriteException(RecordWriteFailure.INVALID_REQUEST)
            }
            when (kind) {
                TimerRecordKind.FEEDING -> feedingRecordDao.deleteFeedingRecordById(recordId)
                TimerRecordKind.SLEEP -> sleepRecordDao.deleteSleepRecordById(recordId)
                TimerRecordKind.EVENT -> eventRecordDao.deleteEventRecordById(recordId)
            }
            DeletedRecord(snapshot, baby.stableId)
        }

    /**
     * 撤销删除：宝宝仍在、stableId 没变（没有被覆盖导入替换）时，按原快照和原 ID 插回。
     * 主键是自增且不复用的，原 ID 只会被这条记录自己占用；已经插回过就当作完成。
     */
    suspend fun restoreDeletedRecord(deleted: DeletedRecord) = database.withTransaction {
        val snapshot = deleted.snapshot
        val baby = babyInfoDao.getBabyInfo(snapshot.babyId)
        if (baby == null || baby.stableId != deleted.babyStableId) {
            throw RecordWriteException(RecordWriteFailure.BABY_NOT_FOUND)
        }
        when (snapshot) {
            is StoredRecord.Feeding -> if (feedingRecordDao.getFeedingRecordById(snapshot.recordId) == null)
                feedingRecordDao.insertFeedingRecord(snapshot.record.copy())
            is StoredRecord.Sleep -> if (sleepRecordDao.getSleepRecordById(snapshot.recordId) == null)
                sleepRecordDao.insertSleepRecord(snapshot.record.copy())
            is StoredRecord.Event -> if (eventRecordDao.getEventRecordById(snapshot.recordId) == null)
                eventRecordDao.insertEventRecord(snapshot.record.copy())
        }
    }

    /** 撤销刚新增的记录：仍属于该宝宝且已完成时删除；已经不在就当作完成。 */
    suspend fun removeInsertedRecord(kind: TimerRecordKind, recordId: Int, babyId: Int) {
        deleteRecordForUndo(kind, recordId, babyId)
    }

    /**
     * 撤销编辑：记录仍在、仍属于同一宝宝、仍是已完成状态时，整行写回编辑前的快照。
     * 记录已被删除或改成了进行中的计时，就不再覆盖。
     */
    suspend fun revertRecordEdit(before: StoredRecord) = database.withTransaction {
        val current: StoredRecord? = when (before) {
            is StoredRecord.Feeding -> feedingRecordDao.getFeedingRecordById(before.recordId)?.let(StoredRecord::Feeding)
            is StoredRecord.Sleep -> sleepRecordDao.getSleepRecordById(before.recordId)?.let(StoredRecord::Sleep)
            is StoredRecord.Event -> eventRecordDao.getEventRecordById(before.recordId)?.let(StoredRecord::Event)
        }
        if (current == null || current.babyId != before.babyId) {
            throw RecordWriteException(RecordWriteFailure.RECORD_DELETED)
        }
        if (timerStatusOf(current) != com.zero.babydata.domain.TimerStatus.COMPLETED.code) {
            throw RecordWriteException(RecordWriteFailure.CONTENT_CONFLICT)
        }
        // 计时记录的版本号继续往上加，不退回旧值：还开着旧版本的页面再保存时仍会被识别为过期。
        when (before) {
            is StoredRecord.Feeding -> feedingRecordDao.updateFeedingRecord(before.record.copy(
                timerRevision = nextUndoRevision(before.record.timerSessionId, (current as StoredRecord.Feeding).record.timerRevision)))
            is StoredRecord.Sleep -> sleepRecordDao.updateSleepRecord(before.record.copy(
                timerRevision = nextUndoRevision(before.record.timerSessionId, (current as StoredRecord.Sleep).record.timerRevision)))
            is StoredRecord.Event -> eventRecordDao.updateEventRecord(before.record.copy(
                timerRevision = nextUndoRevision(before.record.timerSessionId, (current as StoredRecord.Event).record.timerRevision)))
        }
    }

    private fun nextUndoRevision(sessionId: String?, currentRevision: Long): Long =
        if (sessionId == null) 0L else currentRevision + 1L

    private fun timerStatusOf(record: StoredRecord): Int = when (record) {
        is StoredRecord.Feeding -> record.record.timerStatus
        is StoredRecord.Sleep -> record.record.timerStatus
        is StoredRecord.Event -> record.record.timerStatus
    }

    // ==================== 统计页面相关查询 ====================

    /** 获取指定月份存在任意生活记录的日期集合。 */
    suspend fun getDatesWithRecords(babyId: Int, yearMonth: YearMonth, zone: ZoneId = ZoneId.systemDefault()): Set<LocalDate> {
        val startOfMonth = yearMonth.atDay(1)
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli()
        val endOfMonth = yearMonth.atEndOfMonth()
            .plusDays(1)
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli() - 1

        val feedingSpans = feedingRecordDao.getFeedingTimeSpans(babyId, startOfMonth, endOfMonth)
        val sleepSpans = sleepRecordDao.getSleepTimeSpans(babyId, startOfMonth, endOfMonth)
        val eventSpans = eventRecordDao.getEventTimeSpans(babyId, startOfMonth, endOfMonth)
        val context = currentCoroutineContext()

        return buildSet {
            fun addSpan(span: RecordTimeSpan) {
                context.ensureActive()
                val metadata = TimerMetadataCodec.decode(span.timerData)
                if (metadata?.basis == DurationBasis.SEGMENTED) {
                    // 次数与编辑入口仍归原开始日，即使首段为零；其他日期只沿有效段展开。
                    if (span.startTime in startOfMonth..endOfMonth)
                        add(Instant.ofEpochMilli(span.startTime).atZone(zone).toLocalDate())
                    // 整天处于暂停/夜醒时不点亮日历；只沿实际有效片段标记覆盖日期。
                    metadata.segments.filter { it.durationMs > 0L }.forEach { segment ->
                        addSpan(RecordTimeSpan(segment.startAt, requireNotNull(segment.endAt)))
                    }
                    return
                }
                // 旧未完成或倒置记录只标记开始日，仍能进入编辑，不向后扩散成持续事件。
                if (span.startTime in startOfMonth..endOfMonth) {
                    add(Instant.ofEpochMilli(span.startTime).atZone(zone).toLocalDate())
                }
                if (span.startTime <= 0L || span.endTime <= span.startTime) return
                val first = maxOf(span.startTime, startOfMonth)
                val last = minOf(span.endTime - 1L, endOfMonth)
                if (first > last) return
                var date = Instant.ofEpochMilli(first).atZone(zone).toLocalDate()
                val lastDate = Instant.ofEpochMilli(last).atZone(zone).toLocalDate()
                // 按本地日期递进并截在本月内，夏令时日不是固定 24 小时。
                while (date <= lastDate) {
                    add(date)
                    date = date.plusDays(1)
                }
            }
            feedingSpans.forEach(::addSpan)
            sleepSpans.forEach(::addSpan)
            eventSpans.forEach(::addSpan)
        }
    }

    data class DaySummaryData(
        val feedingCount: Int = 0,
        val feedingTotalMinutes: Int = 0,
        val feedingTotalMl: Int = 0,
        val sleepCount: Int = 0,
        val sleepTotalMinutes: Int = 0,
        val diaperWetCount: Int = 0,
        val diaperDirtyCount: Int = 0,
        val diaperMixedCount: Int = 0,
        val diaperDryCount: Int = 0,
        val otherEventCount: Int = 0
    )

    /** 统计日视图的一次快照：宝宝资料和当天发生或持续到当天的记录（时间线与 24 小时作息条共用）。 */
    data class StatisticsDaySnapshot(val baby: BabyInfo?, val timeline: List<TimelineRecord>)

    /**
     * 统计周 / 月 / 年视图的一次快照（都只含已完成的记录）。
     * @property feedings 从 extendedStart 起开始的喂养（次数、奶量按开始时间归属到范围内的日子；
     *   范围之前的只给作息图第一行和上一周期对比用）
     * @property sleeps 与范围有交集的睡眠（时长按重叠部分分摊到每一天）
     * @property events 在范围内的事件
     * @property lastVaccineTime 范围结束前最近一次接种的时间，没接种过为 null
     */
    data class StatisticsRangeSnapshot(
        val baby: BabyInfo?,
        val feedings: List<FeedingRecord>,
        val sleeps: List<SleepRecord>,
        val events: List<EventRecord>,
        val lastVaccineTime: Long?
    )

    /**
     * 成长页的一次快照：宝宝资料（性别、生日决定能否画 WHO 百分位带）和全部已完成的体重、身高、头围记录。
     */
    data class GrowthSnapshot(
        val baby: BabyInfo?,
        val records: List<EventRecord>
    )

    /** 资料和测量记录在同一个事务里读，补填生日与新增测量同时发生时页面不会拼出前后不一致的内容。 */
    suspend fun getGrowthSnapshot(babyId: Int): GrowthSnapshot =
        database.withTransaction {
            GrowthSnapshot(
                baby = getBabyInfo(babyId),
                records = listOf(EventType.GROWTH_WEIGHT, EventType.GROWTH_HEIGHT, EventType.GROWTH_HEAD)
                    .flatMap { eventRecordDao.getAllEventRecordByType(babyId, it) }
            )
        }

    /** 一次读取日视图需要的数据库事实，避免保存发生在两次查询之间造成作息条与时间线不一致。 */
    suspend fun getStatisticsDay(babyId: Int, date: LocalDate, zone: ZoneId): StatisticsDaySnapshot =
        database.withTransaction {
            StatisticsDaySnapshot(getBabyInfo(babyId), getTimelineRecords(babyId, date, zone))
        }

    /**
     * 一次读取周期视图的数据库事实；范围两端都是闭区间毫秒。
     * [extendedStart] 可以早于 [start]：「和上一周期比」要读上一周期的睡眠，作息图 20 点起时第一行从前一天晚上开始；
     * [end] 可以晚于周期末尾，留给作息图 6 点起时最后一行的清晨。
     */
    /**
     * 读取周期统计快照。
     * @param vaccineEnd 最近接种查询的截止时刻，默认与 end 一致；周/月/年视图扩展睡眠/作息查询边界时需传真实周期末，避免混入下一周期的接种记录。
     */
    suspend fun getStatisticsRange(
        babyId: Int,
        extendedStart: Long,
        start: Long,
        end: Long,
        vaccineEnd: Long = end
    ): StatisticsRangeSnapshot =
        database.withTransaction {
            val from = minOf(extendedStart, start)
            StatisticsRangeSnapshot(
                baby = getBabyInfo(babyId),
                feedings = getFeedingRecordsBetween(babyId, from, end),
                sleeps = getSleepRecordsIntersectingRange(babyId, from, end),
                events = getEventRecordsBetween(babyId, start, end),
                lastVaccineTime = eventRecordDao.getAllEventRecordByType(babyId, EventType.HEALTH_VACCINE)
                    .filter { it.time <= vaccineEnd }.maxOfOrNull { it.time }
            )
        }

    /** 获取当日喂养、睡眠、排泄与其他事件摘要。 */
    suspend fun getDaySummary(babyId: Int, date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): DaySummaryData {
        val startOfDay = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val endOfDay = date.plusDays(1)
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli() - 1

        val feedings = feedingRecordDao.getFeedingRecordsForDay(babyId, startOfDay, endOfDay)
        val sleeps = sleepRecordDao.getSleepRecordsForDay(babyId, startOfDay, endOfDay)
        // 次数按开始日计入，时长按当天重叠区间分摊，避免跨夜睡眠全部归到前一天。
        val overlappingFeedings = feedingRecordDao.getFeedingRecordsIntersectingDay(babyId, startOfDay, endOfDay)
        val overlappingSleeps = sleepRecordDao.getSleepRecordsIntersectingDay(babyId, startOfDay, endOfDay)
        val events = eventRecordDao.getEventRecordsForDay(babyId, startOfDay, endOfDay)

        var diaperWetCount = 0
        var diaperDirtyCount = 0
        var diaperMixedCount = 0
        var diaperDryCount = 0
        var otherEventCount = 0
        events.forEach { event ->
            when (event.type) {
                EventType.DIAPER_WET -> diaperWetCount++
                EventType.DIAPER_DIRTY -> diaperDirtyCount++
                EventType.DIAPER_MIXED -> diaperMixedCount++
                EventType.DIAPER_DRY -> diaperDryCount++
                else -> otherEventCount++
            }
        }

        return DaySummaryData(
            feedingCount = feedings.size,
            feedingTotalMinutes = TimeUnit.MILLISECONDS.toMinutes(overlappingFeedings.sumOf {
                RecordDurationCalculator.feedingDuration(it, startOfDay, endOfDay) ?: 0L
            }).toInt(),
            feedingTotalMl = feedings
                .filter {
                    it.feedingType == FeedingType.FORMULA.type ||
                        it.feedingType == FeedingType.MIXED.type
                }
                .sumOf { it.feedingAmount ?: 0 },
            sleepCount = sleeps.size,
            sleepTotalMinutes = TimeUnit.MILLISECONDS.toMinutes(overlappingSleeps.sumOf {
                RecordDurationCalculator.sleepDuration(it, startOfDay, endOfDay) ?: 0L
            }).toInt(),
            diaperWetCount = diaperWetCount,
            diaperDirtyCount = diaperDirtyCount,
            diaperMixedCount = diaperMixedCount,
            diaperDryCount = diaperDryCount,
            otherEventCount = otherEventCount
        )
    }

    sealed class TimelineRecord(open val time: Long) {
        data class Feeding(val record: FeedingRecord) : TimelineRecord(record.feedingStart)
        data class Sleep(val record: SleepRecord) : TimelineRecord(record.sleepStart)
        data class Event(val record: EventRecord) : TimelineRecord(record.time)
    }

    /** 返回当天发生或持续至当天的原记录，保留编辑身份和原始起止时间。 */
    suspend fun getTimelineRecords(babyId: Int, date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): List<TimelineRecord> {
        val startOfDay = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val endOfDay = date.plusDays(1)
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli() - 1

        val feedings = feedingRecordDao.getFeedingRecordsCoveringDay(babyId, startOfDay, endOfDay)
            .filter { it.feedingStart in startOfDay..endOfDay || (RecordDurationCalculator.feedingDuration(it, startOfDay, endOfDay) ?: 0L) > 0L }
            .map { TimelineRecord.Feeding(it) }
        val sleeps = sleepRecordDao.getSleepRecordsCoveringDay(babyId, startOfDay, endOfDay)
            .filter { it.sleepStart in startOfDay..endOfDay || (RecordDurationCalculator.sleepDuration(it, startOfDay, endOfDay) ?: 0L) > 0L }
            .map { TimelineRecord.Sleep(it) }
        val events = eventRecordDao.getEventRecordsCoveringDay(babyId, startOfDay, endOfDay)
            .filter { it.time in startOfDay..endOfDay || (RecordDurationCalculator.eventDuration(it, startOfDay, endOfDay) ?: 0L) > 0L }
            .map { TimelineRecord.Event(it) }
        return (feedings + sleeps + events).sortedByDescending { it.time }
    }
}
