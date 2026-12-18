package com.zero.babycare.home.record

import com.blankj.utilcode.util.Utils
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

        /** 暂停、继续、换侧已写库，或计时已经处在目标状态（别的入口先按了），界面按 Room 刷新即可 */
        data object Changed : Outcome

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

    /**
     * 结束并保存计时，对应首页的「结束」「醒了」和计时通知上的「结束」「醒了」。
     * 活动计时每种一个槽位，要带 [eventType]；[sessionId] 给通知用：按钮属于已经结束的旧会话时不动新的计时。
     */
    suspend fun finish(babyId: Int, kind: TimerRecordKind, eventType: Int? = null, sessionId: String? = null): Outcome = command(babyId) {
        val timers = repository().timers
        val current = find(kind, babyId, eventType, sessionId) ?: return@command Outcome.Gone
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
            TimerRecordKind.EVENT -> {
                val draft = requireNotNull(stopped.event)
                timers.finalize(stopped.ref, event = draft.copy(time = stopped.startAt,
                    endTime = requireNotNull(stopped.endAt), activeDurationMs = stopped.durationMs,
                    timerData = TimerMetadataCodec.encode(stopped.metadata)))
            }
        }
        Outcome.Saved(kind, stopped.feedingType, stopped.durationMs, babyId, stopped.ref.recordId)
    }

    /**
     * 计时通知上的「暂停」「夜间醒了」。暂停时发现跨了重启或改过系统时间会打上待核对标记，
     * 这时返回 [Outcome.NeedsPage]，通知随后按 Room 换成「去核对」，不从后台打开 App。
     */
    suspend fun pause(babyId: Int, kind: TimerRecordKind, eventType: Int?, sessionId: String): Outcome = command(babyId) {
        val current = find(kind, babyId, eventType, sessionId) ?: return@command Outcome.Gone
        if (current.status != TimerStatus.RUNNING) return@command Outcome.Changed
        val paused = repository().timers.pause(current.ref, TimerClock.snapshot())
        if (paused.metadata.requiresReview) Outcome.NeedsPage(kind) else Outcome.Changed
    }

    /** 计时通知上的「继续」「再次入睡」；带待核对标记时不能继续，交给记录页。 */
    suspend fun resume(babyId: Int, kind: TimerRecordKind, eventType: Int?, sessionId: String): Outcome = command(babyId) {
        val current = find(kind, babyId, eventType, sessionId) ?: return@command Outcome.Gone
        if (current.status != TimerStatus.PAUSED) return@command Outcome.Changed
        if (current.metadata.requiresReview) return@command Outcome.NeedsPage(kind)
        repository().timers.resume(current.ref, TimerClock.snapshot())
        Outcome.Changed
    }

    /** 计时通知上的「换侧」：只对按左右侧计时、正在进行的母乳有效。 */
    suspend fun switchSide(babyId: Int, sessionId: String): Outcome = command(babyId) {
        val current = find(TimerRecordKind.FEEDING, babyId, null, sessionId) ?: return@command Outcome.Gone
        val next = when (current.part) {
            TimerPart.LEFT -> TimerPart.RIGHT
            TimerPart.RIGHT -> TimerPart.LEFT
            else -> return@command Outcome.Changed
        }
        if (current.status != TimerStatus.RUNNING) return@command Outcome.Changed
        val switched = repository().timers.switchPart(current.ref, next, TimerClock.snapshot())
        if (switched.metadata.requiresReview) Outcome.NeedsPage(TimerRecordKind.FEEDING) else Outcome.Changed
    }

    private suspend fun find(kind: TimerRecordKind, babyId: Int, eventType: Int?, sessionId: String?): TimerRecordSnapshot? {
        require(kind != TimerRecordKind.EVENT || eventType != null) { "活动计时要指明是哪一种" }
        return repository().timers.findUnfinished(kind, babyId, eventType)
            ?.takeIf { sessionId == null || it.ref.sessionId == sessionId }
    }

    /** 与记录页保存前的时间校验一致：起止都有、不在未来（含 1 秒校时容差）、结束晚于开始。 */
    private fun hasValidTimes(snapshot: TimerRecordSnapshot): Boolean {
        val allowedNow = System.currentTimeMillis() + CLOCK_TOLERANCE_MS
        val end = snapshot.endAt ?: return false
        return snapshot.startAt in 1..allowedNow && end <= allowedNow && end > snapshot.startAt
    }

    private suspend fun command(babyId: Int, action: suspend () -> Outcome): Outcome = mutex.withLock {
        val outcome = try {
            withContext(Dispatchers.IO) {
                // 后台入口（通知按钮、小组件、磁贴）进程刚拉起时确保计时基准时钟已初始化。
                TimerClock.ensureInitialized(Utils.getApp())
                action()
            }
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

    internal companion object {
        /** 喂奶超过 2 小时多半是忘了结束，交给记录页确认（与记录页的长时长确认同一阈值）；计时通知按它显示「去核对」 */
        const val MAX_QUICK_FEEDING_MS = 120L * 60L * 1000L
        private const val CLOCK_TOLERANCE_MS = 1_000L
    }
}
