package com.zero.babycare.home.record

import com.zero.babycare.home.BabyRecordChangeBus
import com.zero.babydata.domain.BabyDataHelper
import com.zero.babydata.domain.TimerCalculations
import com.zero.babydata.domain.TimerMetadataCodec
import com.zero.babydata.domain.TimerPart
import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.domain.TimerRecordSnapshot
import com.zero.babydata.domain.TimerStatus
import com.zero.babydata.entity.FeedingRecord
import com.zero.babydata.entity.SleepRecord
import com.zero.babydata.room.BabyRepository
import com.zero.common.util.FailureLog
import com.zero.common.util.TimerClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 不经过记录页的一键计时命令：首页状态卡主按钮和「喂奶」行的「+」在用，
 * 之后的计时通知按钮、小组件和磁贴也走这里，保证各入口的规则一致。
 *
 * 只在不需要家长判断时直接写库。待核对、待保存、喂奶超过 2 小时、时间无效这几种情况
 * 先把计时停在 STOPPED，再返回 [Outcome.NeedsPage] 让界面打开记录页处理，不在后台静默保存。
 */
internal class QuickTimerCommands(
    private val repository: () -> BabyRepository = { BabyDataHelper.repository }
) {
    sealed interface Outcome {
        data object Started : Outcome

        /**
         * 已保存；[feedingType] 只对喂奶有意义，用来在胶囊提示里写「母乳」「配方奶」；
         * [babyId]、[recordId] 给胶囊提示的「继续计时」用。
         */
        data class Saved(val kind: TimerRecordKind, val feedingType: Int, val durationMs: Long,
            val babyId: Int, val recordId: Int) : Outcome

        /** 需要家长在记录页里确认或核对 */
        data class NeedsPage(val kind: TimerRecordKind) : Outcome

        /** 槽位里已经没有这条计时（别处刚保存或放弃），界面刷新即可 */
        data object Gone : Outcome
    }

    // 首页连点或多个入口同时触发时按顺序执行；Room 的 revision 校验兜住跨进程的并发。
    private val mutex = Mutex()

    suspend fun startSleep(babyId: Int): Outcome = command(babyId) {
        val timers = repository().timers
        if (timers.findUnfinished(TimerRecordKind.SLEEP, babyId) != null) return@command Outcome.NeedsPage(TimerRecordKind.SLEEP)
        val now = TimerClock.snapshot()
        timers.startSleep(SleepRecord(babyId = babyId, sleepStart = now.wallTimeMs, createdAt = now.wallTimeMs),
            now, automaticStart = true)
        Outcome.Started
    }

    /** 按上次的喂养方式开始计时；只给母乳和混合用，配方奶、辅食和其他不计时。 */
    suspend fun startFeeding(babyId: Int, feedingType: Int, part: TimerPart): Outcome = command(babyId) {
        val timers = repository().timers
        if (timers.findUnfinished(TimerRecordKind.FEEDING, babyId) != null) return@command Outcome.NeedsPage(TimerRecordKind.FEEDING)
        val now = TimerClock.snapshot()
        timers.startFeeding(FeedingRecord(babyId = babyId, feedingType = feedingType, feedingStart = now.wallTimeMs,
            createdAt = now.wallTimeMs), now, part, automaticStart = true)
        Outcome.Started
    }

    /** 结束并保存喂奶或睡眠计时，对应首页的「结束」「醒了」。 */
    suspend fun finish(babyId: Int, kind: TimerRecordKind): Outcome = command(babyId) {
        require(kind != TimerRecordKind.EVENT) { "活动计时从记录页结束" }
        val timers = repository().timers
        val current = timers.findUnfinished(kind, babyId) ?: return@command Outcome.Gone
        // 待保存说明家长已经在记录页停下来准备核对，首页不替他保存。
        if (current.metadata.requiresReview || current.status == TimerStatus.STOPPED) return@command Outcome.NeedsPage(kind)
        val stopped = timers.stop(current.ref, TimerClock.snapshot())
        if (stopped.metadata.requiresReview || !hasValidTimes(stopped)) return@command Outcome.NeedsPage(kind)
        when (kind) {
            TimerRecordKind.FEEDING -> {
                if (stopped.durationMs > MAX_QUICK_FEEDING_MS) return@command Outcome.NeedsPage(kind)
                val draft = requireNotNull(stopped.feeding)
                // 混合喂养的奶量留空，不记 0；家长之后点这条记录补填。
                timers.finalize(stopped.ref, feeding = draft.copy(feedingStart = stopped.startAt,
                    feedingEnd = requireNotNull(stopped.endAt), feedingDuration = stopped.durationMs,
                    feedingDurationBreastLeft = TimerCalculations.partDuration(stopped.metadata, TimerPart.LEFT),
                    feedingDurationBreastRight = TimerCalculations.partDuration(stopped.metadata, TimerPart.RIGHT),
                    timerData = TimerMetadataCodec.encode(stopped.metadata)))
            }
            TimerRecordKind.SLEEP -> {
                val draft = requireNotNull(stopped.sleep)
                timers.finalize(stopped.ref, sleep = draft.copy(sleepStart = stopped.startAt,
                    sleepEnd = requireNotNull(stopped.endAt), sleepDuration = stopped.durationMs,
                    timerData = TimerMetadataCodec.encode(stopped.metadata)))
            }
            TimerRecordKind.EVENT -> error("unreachable")
        }
        Outcome.Saved(kind, stopped.feedingType, stopped.durationMs, babyId, stopped.ref.recordId)
    }

    /** 与记录页保存前的时间校验一致：起止都有、不在未来、结束晚于开始。 */
    private fun hasValidTimes(snapshot: TimerRecordSnapshot): Boolean {
        val now = System.currentTimeMillis()
        val end = snapshot.endAt ?: return false
        return snapshot.startAt in 1..now && end <= now && end > snapshot.startAt
    }

    private suspend fun command(babyId: Int, action: suspend () -> Outcome): Outcome = mutex.withLock {
        val outcome = try {
            withContext(Dispatchers.IO) { action() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            FailureLog.warning(FailureLog.QUICK_TIMER) { failure.javaClass.simpleName }
            throw failure
        }
        // 写库后（包括停在待保存）刷新首页派生状态并重排提醒；提醒刷新失败不影响已经提交的写入。
        runCatching { BabyRecordChangeBus.notifyChanged(babyId) }
        outcome
    }

    private companion object {
        /** 喂奶超过 2 小时多半是忘了结束，交给记录页确认（与记录页的长时长确认同一阈值） */
        const val MAX_QUICK_FEEDING_MS = 120L * 60L * 1000L
    }
}
