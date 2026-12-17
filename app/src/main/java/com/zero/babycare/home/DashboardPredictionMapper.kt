package com.zero.babycare.home

import com.zero.babycare.home.bean.DashboardData
import com.zero.babycare.home.prediction.PredictionResult
import com.zero.babycare.home.prediction.PredictionSource
import java.util.concurrent.TimeUnit

/**
 * 状态卡底部双列预测带（「接下来」）的映射，只消费同一次状态快照，不改变预测区间。
 *
 * 规则（见 UI 重构方案「今天（首页）· 预测带规则」）：
 * - 某类有没结束的计时（进行中、暂停、待保存、待核对）时隐藏这一类的预测。
 * - 第三行平时是倒计时，数到窗口开始；进入窗口显示「现在」，过了窗口显示「已过预计时间」；
 *   按月龄估算或规律还不稳定时改为一句说明，代替倒计时（已过窗口仍说已过）。
 * - 剩一项时单行；两项都没有时隐藏；还没有任何预测（新宝宝的前几天）时显示一行引导。
 * - 窗口结束超过 [STALE_AFTER_MILLIS] 的预测不再显示：区间只写时分，隔天的旧窗口会被误读成今天，
 *   长时间没记录时旧预测也没有参考价值。
 */
internal object DashboardPredictionMapper {

    enum class Kind { FEEDING, SLEEP }

    sealed interface Countdown {
        /** 窗口开始前，[millis] 是到窗口开始的剩余时间 */
        data class Before(val millis: Long) : Countdown
        data object Now : Countdown
        data object Overdue : Countdown
        /** 按月龄的一般规律估算 */
        data object AgeBased : Countdown
        /** 有个人记录，但规律还不稳定 */
        data object Weak : Countdown
    }

    data class Item(val kind: Kind, val prediction: PredictionResult, val countdown: Countdown)

    data class Band(val items: List<Item>, val needMoreRecords: Boolean)

    /** 低于这个置信度就不给倒计时，与依据面板里「规律还不稳定」同一阈值 */
    const val WEAK_CONFIDENCE = 0.6f

    /** 「已过预计时间」只在窗口结束后的这段时间里显示 */
    private val STALE_AFTER_MILLIS = TimeUnit.HOURS.toMillis(3)

    fun map(data: DashboardData, nowMillis: Long): Band {
        val feedingTiming = data.ongoingFeedingState != null
        val sleepTiming = data.ongoingSleepState != null
        // 先到的排在前面（左列），两列不固定类别。
        fun visible(prediction: PredictionResult?, timing: Boolean) = prediction?.takeUnless {
            timing || nowMillis - it.latestTime.time > STALE_AFTER_MILLIS
        }
        val items = listOfNotNull(
            visible(data.sleepPrediction, sleepTiming)?.let { Item(Kind.SLEEP, it, countdown(it, nowMillis)) },
            visible(data.feedingPrediction, feedingTiming)?.let { Item(Kind.FEEDING, it, countdown(it, nowMillis)) }
        ).sortedBy { it.prediction.earliestTime.time }
        val needMore = items.isEmpty() && !feedingTiming && !sleepTiming &&
            data.feedingPrediction == null && data.sleepPrediction == null
        return Band(items, needMore)
    }

    /** 依据是否来自宝宝自己的记录；按月龄估算时依据面板也不写「基于最近 N次记录」 */
    fun isAgeBased(prediction: PredictionResult): Boolean =
        prediction.source == PredictionSource.POPULATION_STATS || prediction.evidenceCount <= 0

    private fun countdown(prediction: PredictionResult, nowMillis: Long): Countdown {
        val start = prediction.earliestTime.time
        val end = prediction.latestTime.time
        return when {
            nowMillis > end -> Countdown.Overdue
            isAgeBased(prediction) -> Countdown.AgeBased
            prediction.confidence < WEAK_CONFIDENCE -> Countdown.Weak
            nowMillis < start -> Countdown.Before(start - nowMillis)
            else -> Countdown.Now
        }
    }
}
