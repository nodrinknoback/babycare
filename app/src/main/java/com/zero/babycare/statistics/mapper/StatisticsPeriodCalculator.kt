package com.zero.babycare.statistics.mapper

import com.zero.babydata.domain.DurationBasis
import com.zero.babydata.domain.RecordDurationCalculator
import com.zero.babydata.domain.TimerMetadataCodec
import com.zero.babydata.entity.EventRecord
import com.zero.babydata.entity.EventType
import com.zero.babydata.entity.FeedingRecord
import com.zero.babydata.entity.FeedingType
import com.zero.babydata.entity.SleepRecord
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 时间轴上的一段，开始含、结束不含（毫秒）。 */
data class TimeSpan(val start: Long, val end: Long) {
    val duration: Long get() = end - start
}

/**
 * 记录在时间轴上真正「在进行」的区间：分段计时取有效段（夜醒、暂停的空档不算），补记和旧记录取起止。
 * 统计查询只返回已完成的记录，没有开放段。
 */
internal object RecordSpans {

    /** 两段之间不到 1 分钟的空档当作连续（两条记录首尾相接、换侧），不算醒来。 */
    const val MERGE_GAP_MS = 60_000L

    fun sleep(record: SleepRecord): List<TimeSpan> = spans(record.timerData, record.sleepStart, record.sleepEnd)

    private fun spans(json: String?, start: Long, end: Long): List<TimeSpan> {
        val metadata = TimerMetadataCodec.decode(json)
        return when (metadata?.basis) {
            DurationBasis.UNMEASURED -> emptyList()
            DurationBasis.SEGMENTED -> metadata.segments.mapNotNull { segment ->
                val segmentEnd = segment.endAt ?: return@mapNotNull null
                TimeSpan(segment.startAt, segmentEnd).takeIf { segment.durationMs > 0L && segmentEnd > segment.startAt }
            }
            else -> if (start > 0L && end > start) listOf(TimeSpan(start, end)) else emptyList()
        }
    }

    /** 按开始时间排序后合并重叠和相接的段。 */
    fun merge(spans: List<TimeSpan>, gapMs: Long = MERGE_GAP_MS): List<TimeSpan> {
        val sorted = spans.sortedBy { it.start }
        val merged = ArrayList<TimeSpan>(sorted.size)
        for (span in sorted) {
            val last = merged.lastOrNull()
            if (last != null && span.start - last.end < gapMs) {
                merged[merged.lastIndex] = TimeSpan(last.start, maxOf(last.end, span.end))
            } else {
                merged.add(span)
            }
        }
        return merged
    }

    /** 裁到 [window] 里；完全不相交的段去掉。 */
    fun clip(spans: List<TimeSpan>, window: TimeSpan): List<TimeSpan> = spans.mapNotNull { span ->
        val start = maxOf(span.start, window.start)
        val end = minOf(span.end, window.end)
        TimeSpan(start, end).takeIf { end > start }
    }
}

/** 一天的汇总；时长按当天重叠部分分摊，次数和奶量按开始时间归属。 */
data class DayStats(
    val date: LocalDate,
    val sleepMs: Long,
    val feedingCount: Int,
    val feedingMl: Int,
    val diaperCount: Int
)

/**
 * 统计周 / 月 / 年视图的纯计算：每天的汇总、日均、夜醒、最长连续睡眠。
 * 不碰 Android 资源，文案由调用方组装。
 *
 * 口径：
 * - 日均只算有这类记录的日子（家长那天没记睡眠，不当作睡了 0 小时）；今天还没过完，有更早的日子时不算今天。
 * - 夜间按预测同一口径：20:00 到次日 06:00。夜醒 = 这段时间里睡眠被打断的次数（合并后的段数 − 1），
 *   只算已经结束、且记了睡眠的夜晚。
 */
internal class StatisticsPeriodCalculator(private val zone: ZoneId, private val today: LocalDate, private val now: Long) {

    fun dayStats(
        dates: List<LocalDate>,
        feedings: List<FeedingRecord>,
        sleeps: List<SleepRecord>,
        events: List<EventRecord>
    ): List<DayStats> {
        if (dates.isEmpty()) return emptyList()
        val first = dates.first()
        val last = dates.last()
        val sleepMs = HashMap<LocalDate, Long>()
        sleeps.forEach { record ->
            if (record.sleepStart <= 0L) return@forEach
            // 只对记录跨过的那一两天求交，不让一年的统计变成「记录数 × 天数」。
            var date = maxOf(dateOf(record.sleepStart), first)
            val lastDate = minOf(dateOf(maxOf(record.sleepEnd - 1L, record.sleepStart)), last)
            while (date <= lastDate) {
                // 个别旧数据的计时片段不合法时只少算这一条，不让整页统计失败。
                val duration = runCatching {
                    RecordDurationCalculator.sleepDuration(record, startOf(date), startOf(date.plusDays(1)) - 1L)
                }.getOrNull() ?: 0L
                if (duration > 0L) sleepMs[date] = (sleepMs[date] ?: 0L) + duration
                date = date.plusDays(1)
            }
        }
        val feedingCount = HashMap<LocalDate, Int>()
        val feedingMl = HashMap<LocalDate, Int>()
        feedings.forEach { record ->
            val date = dateOf(record.feedingStart)
            feedingCount[date] = (feedingCount[date] ?: 0) + 1
            val type = record.feedingType
            if (type == FeedingType.FORMULA.type || type == FeedingType.MIXED.type) {
                feedingMl[date] = (feedingMl[date] ?: 0) + (record.feedingAmount ?: 0)
            }
        }
        val diaperCount = HashMap<LocalDate, Int>()
        events.forEach { event ->
            if (EventType.isDiaper(event.type)) {
                val date = dateOf(event.time)
                diaperCount[date] = (diaperCount[date] ?: 0) + 1
            }
        }
        return dates.map { date ->
            DayStats(date, sleepMs[date] ?: 0L, feedingCount[date] ?: 0, feedingMl[date] ?: 0, diaperCount[date] ?: 0)
        }
    }

    /**
     * 日均：只算今天及以前、[hasData] 的日子；有更早的日子时去掉还没过完的今天。
     * 没有可算的日子返回 null（界面显示「--」）。
     */
    fun average(days: List<DayStats>, hasData: (DayStats) -> Boolean, value: (DayStats) -> Double): Double? {
        val candidates = days.filter { it.date <= today && hasData(it) }
        val counted = candidates.filter { it.date != today }.ifEmpty { candidates }
        if (counted.isEmpty()) return null
        return counted.sumOf(value) / counted.size
    }

    /** 每个已结束、记了睡眠的夜晚的夜醒次数；[nightDates] 是夜晚开始的那天。 */
    fun nightWakings(nightDates: List<LocalDate>, sleeps: List<SleepRecord>): List<Int> {
        val spans = sleeps.flatMap(RecordSpans::sleep)
        return nightDates.mapNotNull { date ->
            val window = TimeSpan(atHour(date, NIGHT_START_HOUR), atHour(date.plusDays(1), NIGHT_END_HOUR))
            if (window.end > now) return@mapNotNull null
            val merged = RecordSpans.merge(RecordSpans.clip(spans, window))
            if (merged.isEmpty()) null else merged.size - 1
        }
    }

    /** 范围内开始的最长一段连续睡眠（夜醒把一次睡眠分成几段）。 */
    fun longestSleep(sleeps: List<SleepRecord>, rangeStart: Long, rangeEnd: Long): TimeSpan? =
        RecordSpans.merge(sleeps.flatMap(RecordSpans::sleep))
            .filter { it.start in rangeStart..rangeEnd }
            .maxByOrNull { it.duration }

    fun dateOf(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    fun startOf(date: LocalDate): Long = date.atStartOfDay(zone).toInstant().toEpochMilli()

    /** 本地时间的整点；夏令时跳过的整点落到之后最近的有效时刻。 */
    fun atHour(date: LocalDate, hour: Int): Long = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    companion object {
        /** 与预测（LocalRulePredictor）同一口径的夜间：20:00 到次日 06:00。 */
        const val NIGHT_START_HOUR = 20
        const val NIGHT_END_HOUR = 6
    }
}
