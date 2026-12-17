package com.zero.babycare.home

import com.zero.babycare.home.bean.DashboardData
import com.zero.babycare.home.bean.DashboardData.OngoingState
import java.util.concurrent.TimeUnit

/**
 * 首页状态卡上半部分（「现在」）与卡片下方计时横条的语义映射。只决定显示哪种状态、哪个数字、主按钮做什么，
 * 文案由 Fragment 按资源拼接。
 *
 * 规则（见 UI 重构方案「今天（首页）」）：
 * - 喂奶或睡眠有没结束的计时时，状态卡显示它（运行中的优先，其次开始得晚的）；其余没结束的计时进横条。
 * - 没有计时：最近 24 小时内有睡醒记录 → 「醒着 · 16:12 醒来」和醒着时长；
 *   没有可信的睡醒时间但记过喂奶 → 不说醒着 / 睡着，大数字改为距上次喂奶；两样都没有 → 空状态。
 * - 主按钮：醒着「开始睡觉」、睡着「醒了」、喂奶「结束」、待保存「去保存」、待核对「去核对」。
 */
internal object DashboardStatusMapper {

    enum class Kind { FEEDING, SLEEP, EVENT }

    data class Status(
        val headline: Headline,
        val action: Action,
        /** 今日已睡分钟数（含进行中的睡眠）；空状态为 null，右上角不显示 */
        val todaySleepMinutes: Long?,
        val bars: List<TimerBar>
    )

    sealed interface Headline {
        /** 醒着，[wokeAt] 是上次睡醒时间 */
        data class Awake(val wokeAt: Long, val elapsedMillis: Long) : Headline

        /** 没有可信的睡醒时间，大数字是距上次喂奶 */
        data class SinceFeeding(val elapsedMillis: Long) : Headline

        /** 喂奶、睡眠都还没有记录：大数字的位置换成「记第一次喂奶」 */
        data object Empty : Headline

        /** 喂奶或睡眠计时 */
        data class Timing(
            val kind: Kind,
            val state: OngoingState,
            val startAt: Long,
            val durationMillis: Long,
            val side: DashboardData.Side?
        ) : Headline
    }

    sealed interface Action {
        data object StartSleep : Action
        /** 结束并保存：睡眠是「醒了」，喂奶是「结束」 */
        data class Finish(val kind: Kind) : Action
        data class GoSave(val kind: Kind) : Action
        data class GoReview(val kind: Kind) : Action
    }

    /** 状态卡下方的计时横条；活动计时带 [eventType] */
    data class TimerBar(
        val kind: Kind,
        val eventType: Int?,
        val state: OngoingState,
        val durationMillis: Long,
        val side: DashboardData.Side?
    )

    /** 睡醒超过这么久就不再说「醒着」：长时间没记录不代表宝宝一直醒着 */
    private val STALE_WAKE_MILLIS = TimeUnit.DAYS.toMillis(1)

    fun map(data: DashboardData, nowMillis: Long): Status {
        val feeding = data.ongoingFeedingState?.let {
            Headline.Timing(Kind.FEEDING, it, data.ongoingFeedingStartAt ?: nowMillis,
                data.ongoingFeedingDurationMillis ?: 0L, data.ongoingFeedingSide)
        }
        val sleep = data.ongoingSleepState?.let {
            Headline.Timing(Kind.SLEEP, it, data.ongoingSleepStartAt ?: nowMillis, data.ongoingSleepDurationMillis ?: 0L, null)
        }
        // 与 DashboardDurationMapper 的 currentStatus 同一顺序：运行中的优先，其次开始得晚的。
        val timing = when (data.currentStatus) {
            DashboardData.BabyStatus.FEEDING -> feeding
            DashboardData.BabyStatus.SLEEPING -> sleep
            DashboardData.BabyStatus.AWAKE -> null
        }
        val headline: Headline = timing ?: idleHeadline(data, nowMillis)
        val others = listOfNotNull(feeding, sleep).filter { it !== timing }.map {
            TimerBar(it.kind, null, it.state, it.durationMillis, it.side)
        }
        val events = data.eventTimers.map { TimerBar(Kind.EVENT, it.eventType, it.state, it.durationMillis, null) }
        return Status(
            headline = headline,
            action = actionOf(headline),
            todaySleepMinutes = data.displaySleepMinutes.takeUnless { headline == Headline.Empty },
            bars = others + events
        )
    }

    private fun idleHeadline(data: DashboardData, nowMillis: Long): Headline {
        val wokeAt = data.lastSleepEndTime?.takeIf { nowMillis - it in 0 until STALE_WAKE_MILLIS }
        if (wokeAt != null) return Headline.Awake(wokeAt, nowMillis - wokeAt)
        val lastFeeding = data.lastFeedingEndTime ?: return Headline.Empty
        return Headline.SinceFeeding((nowMillis - lastFeeding).coerceAtLeast(0L))
    }

    private fun actionOf(headline: Headline): Action = when (headline) {
        is Headline.Timing -> when (headline.state) {
            OngoingState.NEEDS_REVIEW -> Action.GoReview(headline.kind)
            OngoingState.STOPPED -> Action.GoSave(headline.kind)
            OngoingState.RUNNING, OngoingState.PAUSED -> Action.Finish(headline.kind)
        }
        else -> Action.StartSleep
    }
}
