package com.zero.babydata.domain

/**
 * 睡眠里的夜醒：相邻两段睡眠之间的空档就是清醒间隔（「夜间醒了」暂停、「再次入睡」继续时产生），不计入睡眠时长。
 * 只算已经结束的空档；正在醒着（暂停中）的那一段由页面单独显示。
 */
object SleepWakeGaps {
    data class Gap(val startAt: Long, val endAt: Long) {
        val durationMs: Long get() = endAt - startAt
    }

    fun of(metadata: TimerMetadata?): List<Gap> {
        val segments = metadata?.takeIf { it.basis == DurationBasis.SEGMENTED }?.segments ?: return emptyList()
        return segments.zipWithNext().mapNotNull { (previous, next) ->
            val end = previous.endAt ?: return@mapNotNull null
            if (next.startAt > end) Gap(end, next.startAt) else null
        }
    }
}
