package com.zero.babycare.statistics

import android.app.Application
import android.content.Context
import com.zero.babycare.babies.BabyAgePolicy
import com.zero.babycare.home.record.RecordLabels
import com.zero.babycare.home.record.RecordTimeText
import com.zero.babycare.statistics.mapper.DayStats
import com.zero.babycare.statistics.mapper.RecordSpans
import com.zero.babycare.statistics.mapper.StatisticsDateRange
import com.zero.babycare.statistics.mapper.StatisticsDateText
import com.zero.babycare.statistics.mapper.StatisticsPeriodCalculator
import com.zero.babycare.statistics.mapper.StatisticsTimelineMapper
import com.zero.babycare.statistics.mapper.TimeSpan
import com.zero.babycare.statistics.model.BarMetric
import com.zero.babycare.statistics.model.BarPointUiModel
import com.zero.babycare.statistics.model.BarSeriesUiModel
import com.zero.babycare.statistics.model.DayContent
import com.zero.babycare.statistics.model.HealthLinesUiModel
import com.zero.babycare.statistics.model.InsightUiModel
import com.zero.babycare.statistics.model.KpiUiModel
import com.zero.babycare.statistics.model.PeriodContent
import com.zero.babycare.statistics.model.ScheduleRowUiModel
import com.zero.babycare.statistics.model.StatisticsClockContext
import com.zero.babycare.statistics.model.StatisticsPeriod
import com.zero.babycare.statistics.model.StructureItem
import com.zero.babycare.statistics.model.StructureOverview
import com.zero.babycare.statistics.model.StructureSection
import com.zero.babydata.entity.EventRecord
import com.zero.babydata.entity.EventType
import com.zero.babydata.entity.FeedingRecord
import com.zero.babydata.entity.FeedingType
import com.zero.babydata.entity.SleepRecord
import com.zero.babydata.room.BabyRepository
import com.zero.common.util.DurationText
import com.zero.common.util.LanguageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import com.zero.common.R as CommonR

/**
 * 统计页一次加载的读取与计算：日视图读当天的记录，周 / 月 / 年视图读整个范围再按天汇总。
 * 数据库读取在一个事务里完成；文案按当前应用语言组装，Fragment 只负责绑定。
 */
internal class StatisticsContentLoader(
    private val application: Application,
    private val repository: BabyRepository
) {

    suspend fun loadDay(babyId: Int, date: LocalDate, clock: StatisticsClockContext): DayContent =
        withContext(Dispatchers.IO) {
            val zone = clock.zone
            val now = System.currentTimeMillis()
            val snapshot = repository.getStatisticsDay(babyId, date, zone)
            val context = localized()
            val mapper = timelineMapper(context, zone)
            val coroutine = currentCoroutineContext()
            val feedings = ArrayList<FeedingRecord>()
            val sleeps = ArrayList<SleepRecord>()
            val events = ArrayList<EventRecord>()
            val timeline = snapshot.timeline.map { record ->
                coroutine.ensureActive()
                when (record) {
                    is BabyRepository.TimelineRecord.Feeding -> mapper.mapFeeding(record.record.also(feedings::add))
                    is BabyRepository.TimelineRecord.Sleep -> mapper.mapSleep(record.record.also(sleeps::add))
                    is BabyRepository.TimelineRecord.Event -> mapper.mapEvent(record.record.also(events::add))
                }
            }
            val calculator = StatisticsPeriodCalculator(zone, clock.today, now)
            val stats = calculator.dayStats(listOf(date), feedings, sleeps, events).first()
            val ageText = snapshot.baby?.birthDate?.takeIf { it > 0L }?.let {
                BabyAgePolicy.age(it, date, zone).format(context)
            }
            DayContent(
                anchor = date,
                ageText = ageText,
                schedule = scheduleRow(context, calculator, date, startHour = 0, sleeps, feedings, now,
                    label = context.getString(CommonR.string.statistics_schedule_title), today = clock.today),
                summaryText = daySummary(context, stats),
                timeline = timeline
            )
        }

    suspend fun loadPeriod(
        babyId: Int,
        period: StatisticsPeriod,
        date: LocalDate,
        clock: StatisticsClockContext,
        scheduleStartHour: Int
    ): PeriodContent = withContext(Dispatchers.IO) {
        val zone = clock.zone
        val now = System.currentTimeMillis()
        val range = rangeOf(period, date, zone)
        val previous = when (period) {
            StatisticsPeriod.WEEK -> StatisticsDateRange.week(range.startDate.minusDays(1), zone)
            StatisticsPeriod.MONTH -> StatisticsDateRange.month(range.startDate.minusDays(1), zone)
            else -> null
        }
        val calculator = StatisticsPeriodCalculator(zone, clock.today, now)
        // 作息图 6 点起时最后一行跨进下一周第一天的清晨，多读一天；20 点起时第一行从上周日晚上开始，
        // 月/年视图最后一天夜间窗口延伸至次日 06:00，保证最后一晚 00:00–06:00 新入睡记录计入夜醒统计。
        val queryEnd = when (period) {
            StatisticsPeriod.WEEK -> calculator.startOf(range.endDate.plusDays(2)) - 1L
            else -> calculator.atHour(range.endDate.plusDays(1), NIGHT_WINDOW_END_HOUR)
        }
        val snapshot = repository.getStatisticsRange(
            babyId = babyId,
            extendedStart = previous?.startMillis ?: range.startMillis,
            start = range.startMillis,
            end = queryEnd,
            vaccineEnd = range.endMillis
        )
        currentCoroutineContext().ensureActive()
        val context = localized()
        val inRange = { time: Long -> time in range.startMillis..range.endMillis }
        val feedings = snapshot.feedings.filter { inRange(it.feedingStart) }
        val events = snapshot.events.filter { inRange(it.time) }
        val dates = datesOf(range.startDate, range.endDate)
        val days = calculator.dayStats(dates, feedings, snapshot.sleeps, events)
        currentCoroutineContext().ensureActive()
        val detailed = period != StatisticsPeriod.YEAR
        PeriodContent(
            period = period,
            anchor = date,
            range = range,
            kpis = kpis(context, calculator, days, snapshot.sleeps),
            scheduleRows = if (period == StatisticsPeriod.WEEK) dates.map { day ->
                scheduleRow(context, calculator, day, scheduleStartHour, snapshot.sleeps, snapshot.feedings, now,
                    label = weekdayLabel(context, day, clock.today), today = clock.today)
            } else emptyList(),
            bars = BarMetric.entries.associateWith { metric ->
                val periodKey = "${period.name}:${range.startDate}"
                if (period == StatisticsPeriod.YEAR) yearBars(context, calculator, metric, days, date.year, clock.today, periodKey)
                else dayBars(context, metric, days, period, clock.today, periodKey)
            },
            structure = if (detailed) structure(feedings, events) else StructureOverview(emptyList()),
            health = if (detailed) health(context, events, snapshot.lastVaccineTime, now) else null,
            insight = if (detailed && previous != null) insight(context, calculator, snapshot.sleeps, range, previous, period, now)
                else null,
            isEmpty = feedings.isEmpty() && events.isEmpty() && days.none { it.sleepMs > 0L }
        )
    }

    // ==================== 日视图 ====================

    /** 「睡眠 9小时30分 · 喂奶 7次 · 尿布 6次」，为 0 的项不写；整天没有记录时为空。 */
    private fun daySummary(context: Context, stats: DayStats): String {
        val parts = buildList {
            if (stats.sleepMs >= MINUTE_MS) add(part(context, CommonR.string.sleeping, DurationText.compact(context, stats.sleepMs)))
            if (stats.feedingCount > 0) add(part(context, CommonR.string.category_feeding_name, count(context, stats.feedingCount)))
            if (stats.diaperCount > 0) add(part(context, CommonR.string.diaper, count(context, stats.diaperCount)))
        }
        return parts.joinToString(context.getString(CommonR.string.list_separator_dot))
    }

    private fun part(context: Context, nameRes: Int, value: String): String =
        context.getString(CommonR.string.record_label_detail_format, context.getString(nameRes), value)

    // ==================== 作息图 ====================

    /**
     * 一行 24 小时窗口，每行都包含它这一天的白天：0 点、6 点起是 [date] 当天到第二天同一时刻；
     * 20 点起是前一天 20 点到 [date] 20 点（前一晚的夜觉 + 当天白天画在同一行）。
     * 睡眠画有效段（夜醒的空档留白），喂奶在开始时刻画竖刻度；窗口外的部分裁掉。
     */
    private fun scheduleRow(
        context: Context,
        calculator: StatisticsPeriodCalculator,
        date: LocalDate,
        startHour: Int,
        sleeps: List<SleepRecord>,
        feedings: List<FeedingRecord>,
        now: Long,
        label: String,
        today: LocalDate
    ): ScheduleRowUiModel {
        val windowDate = if (startHour >= EVENING_START_HOUR) date.minusDays(1) else date
        val window = TimeSpan(calculator.atHour(windowDate, startHour), calculator.atHour(windowDate.plusDays(1), startHour))
        val sleepSpans = RecordSpans.clip(RecordSpans.merge(sleeps.flatMap(RecordSpans::sleep), gapMs = 0L), window)
        val feedingTimes = feedings.map { it.feedingStart }.filter { it >= window.start && it < window.end }.sorted()
        val sleepTotal = sleepSpans.sumOf { it.duration }
        // 读屏：「周三，睡眠 13小时，喂奶 7次」
        val sleepPart = part(context, CommonR.string.sleeping, DurationText.compact(context, sleepTotal))
        val feedingPart = part(context, CommonR.string.category_feeding_name, count(context, feedingTimes.size))
        return ScheduleRowUiModel(
            date = date,
            label = label,
            window = window,
            sleeps = sleepSpans,
            feedings = feedingTimes,
            now = now.takeIf { it >= window.start && it < window.end },
            accessibilityText = context.getString(CommonR.string.accessibility_pair_format, label,
                context.getString(CommonR.string.accessibility_pair_format, sleepPart, feedingPart)),
            openable = date <= today
        )
    }

    private fun weekdayLabel(context: Context, date: LocalDate, today: LocalDate): String =
        if (date == today) context.getString(CommonR.string.today) else format(context, date, "EEE")

    // ==================== KPI ====================

    /** 日均睡眠（小时，一位小数）、日均喂奶（次，一位小数，整数不带「.0」）、平均夜醒。 */
    private fun kpis(
        context: Context,
        calculator: StatisticsPeriodCalculator,
        days: List<DayStats>,
        sleeps: List<SleepRecord>
    ): List<KpiUiModel> {
        val sleep = calculator.average(days, { it.sleepMs > 0L }) { it.sleepMs / HOUR_MS.toDouble() }
        val feeding = calculator.average(days, { it.feedingCount > 0 }) { it.feedingCount.toDouble() }
        val nightDates = days.map { it.date }
        val wakings = calculator.nightWakings(nightDates, sleeps)
        val nightWakings = wakings.takeIf { it.isNotEmpty() }?.average()
        return listOf(
            kpi(context, sleep, CommonR.string.statistics_kpi_hours_format, CommonR.string.statistics_kpi_avg_sleep),
            kpi(context, feeding, CommonR.string.statistics_kpi_count_format, CommonR.string.statistics_kpi_avg_feeding),
            kpi(context, nightWakings, CommonR.string.statistics_kpi_count_format, CommonR.string.statistics_kpi_avg_night_wakings)
        )
    }

    private fun kpi(context: Context, value: Double?, formatRes: Int, labelRes: Int): KpiUiModel {
        val number = value?.let { oneDecimal(context, it) } ?: context.getString(CommonR.string.statistics_trend_placeholder)
        val text = if (value == null) number else context.getString(formatRes, number)
        return KpiUiModel(number, text, context.getString(labelRes))
    }

    // ==================== 柱状图 ====================

    /** 周、月视图每天一根柱子；还没到的日子不画。 */
    private fun dayBars(
        context: Context,
        metric: BarMetric,
        days: List<DayStats>,
        period: StatisticsPeriod,
        today: LocalDate,
        periodKey: String
    ): BarSeriesUiModel {
        val points = days.map { day ->
            if (day.date > today) return@map BarPointUiModel(null, "")
            val value = valueOf(metric, day)
            BarPointUiModel(value, context.getString(CommonR.string.accessibility_pair_format,
                format(context, day.date, "MMMd"), dayValueText(context, metric, day)))
        }
        val labels = days.map { day ->
            when (period) {
                StatisticsPeriod.WEEK -> if (day.date == today) context.getString(CommonR.string.today)
                    else format(context, day.date, "EEEEE")
                // 月视图只在 1、8、15、22、29 号写刻度，30 根柱子下面写满会挤在一起
                else -> if ((day.date.dayOfMonth - 1) % 7 == 0) day.date.dayOfMonth.toString() else ""
            }
        }
        return series(context, metric, points, labels, periodKey = periodKey)
    }

    /** 年视图 12 根按月的柱子，每根是这个月的日均（和 KPI 同一口径）；还没到的月份不画。 */
    private fun yearBars(
        context: Context,
        calculator: StatisticsPeriodCalculator,
        metric: BarMetric,
        days: List<DayStats>,
        year: Int,
        today: LocalDate,
        periodKey: String
    ): BarSeriesUiModel {
        val points = (1..12).map { monthNumber ->
            val month = YearMonth.of(year, monthNumber)
            val monthDays = days.filter { YearMonth.from(it.date) == month }
            val average = if (month.atDay(1) > today) null else calculator.average(monthDays, { hasData(metric, it) }) {
                valueOf(metric, it).toDouble()
            }
            val monthText = format(context, month.atDay(1), "MMM")
            BarPointUiModel(average?.toFloat(), average?.let {
                context.getString(CommonR.string.accessibility_pair_format, monthText,
                    context.getString(CommonR.string.statistics_bar_daily_average_format, averageText(context, metric, it)))
            }.orEmpty())
        }
        // 横轴隔月标注本地化月份名（「1月 3月 5月…」/「Jan Mar May…」），纵轴标明「日均」避免误解为月总量。
        val labels = (1..12).map { monthNumber ->
            if (monthNumber % 2 == 1) format(context, YearMonth.of(year, monthNumber).atDay(1), "MMM") else ""
        }
        return series(context, metric, points, labels, dailyAverage = true, periodKey = periodKey)
    }

    private fun series(
        context: Context,
        metric: BarMetric,
        points: List<BarPointUiModel>,
        labels: List<String>,
        dailyAverage: Boolean = false,
        periodKey: String = ""
    ): BarSeriesUiModel {
        val max = points.mapNotNull { it.value }.maxOrNull() ?: 0f
        val niceMax = niceCeiling(metric, max)
        val rawMaxLabel = when (metric) {
            BarMetric.SLEEP -> context.getString(CommonR.string.statistics_kpi_hours_format, niceMax.roundToInt().toString())
            else -> count(context, niceMax.roundToInt())
        }
        val maxLabel = if (dailyAverage) {
            context.getString(CommonR.string.statistics_bar_daily_average_format, rawMaxLabel)
        } else {
            rawMaxLabel
        }
        return BarSeriesUiModel(metric, points, labels, niceMax, maxLabel, periodKey)
    }

    /** 纵轴上限取「好读」的整数：睡眠按 2 小时取整，次数按 2、5、10 的倍数取整。 */
    private fun niceCeiling(metric: BarMetric, max: Float): Float {
        if (metric == BarMetric.SLEEP) return (ceil(max / 2f) * 2f).coerceAtLeast(2f)
        val step = when {
            max <= 10f -> 2f
            max <= 25f -> 5f
            else -> 10f
        }
        return (ceil(max / step) * step).coerceAtLeast(step)
    }

    private fun valueOf(metric: BarMetric, day: DayStats): Float = when (metric) {
        BarMetric.FEEDING -> day.feedingCount.toFloat()
        BarMetric.SLEEP -> day.sleepMs / HOUR_MS.toFloat()
        BarMetric.DIAPER -> day.diaperCount.toFloat()
    }

    private fun hasData(metric: BarMetric, day: DayStats): Boolean = when (metric) {
        BarMetric.FEEDING -> day.feedingCount > 0
        BarMetric.SLEEP -> day.sleepMs > 0L
        BarMetric.DIAPER -> day.diaperCount > 0
    }

    /** 气泡里的当天数值：「7次 · 420 ml」「9小时30分」「6次」。 */
    private fun dayValueText(context: Context, metric: BarMetric, day: DayStats): String = when (metric) {
        BarMetric.FEEDING -> listOfNotNull(
            count(context, day.feedingCount),
            day.feedingMl.takeIf { it > 0 }?.let { RecordLabels.feedingAmount(context, it) }
        ).joinToString(context.getString(CommonR.string.list_separator_dot))
        BarMetric.SLEEP -> DurationText.compact(context, day.sleepMs)
        BarMetric.DIAPER -> count(context, day.diaperCount)
    }

    private fun averageText(context: Context, metric: BarMetric, value: Double): String = when (metric) {
        BarMetric.SLEEP -> context.getString(CommonR.string.statistics_kpi_hours_format, oneDecimal(context, value))
        else -> context.getString(CommonR.string.statistics_kpi_count_format, oneDecimal(context, value))
    }

    // ==================== 结构占比、健康、观察 ====================

    /**
     * 喂养方式、尿布构成；颜色取业务类别色，图例同时写名称和占比，不只靠颜色区分。
     * 健康分类不在这里重复：健康卡第一行已经按分项列出次数。
     */
    private fun structure(feedings: List<FeedingRecord>, events: List<EventRecord>): StructureOverview {
        val feedingCounts = feedings.groupingBy { FeedingType.fromType(it.feedingType) }.eachCount()
        val eventCounts = events.groupingBy { it.type }.eachCount()
        fun events(vararg items: Pair<Int, Pair<Int, Int>>) = items.map { (type, res) ->
            StructureItem(res.first, eventCounts[type] ?: 0, res.second)
        }.filter { it.count > 0 }
        val sections = listOf(
            StructureSection(CommonR.string.statistics_structure_feeding_title, listOf(
                StructureItem(CommonR.string.feeding_type_breast, feedingCounts[FeedingType.BREAST] ?: 0, CommonR.color.category_feeding),
                StructureItem(CommonR.string.feeding_type_formula, feedingCounts[FeedingType.FORMULA] ?: 0, CommonR.color.category_care),
                StructureItem(CommonR.string.feeding_type_mixed, feedingCounts[FeedingType.MIXED] ?: 0, CommonR.color.category_sleep),
                StructureItem(CommonR.string.feeding_type_solid, feedingCounts[FeedingType.SOLID_FOOD] ?: 0, CommonR.color.category_growth),
                StructureItem(CommonR.string.feeding_type_other, feedingCounts[FeedingType.OTHER] ?: 0, CommonR.color.category_other)
            ).filter { it.count > 0 }),
            StructureSection(CommonR.string.statistics_structure_diaper_title, events(
                EventType.DIAPER_WET to (CommonR.string.event_diaper_wet to CommonR.color.category_care),
                EventType.DIAPER_DIRTY to (CommonR.string.event_diaper_dirty to CommonR.color.category_diaper),
                EventType.DIAPER_MIXED to (CommonR.string.event_diaper_mixed to CommonR.color.category_milestone),
                EventType.DIAPER_DRY to (CommonR.string.event_diaper_dry to CommonR.color.category_other)
            ))
        ).filter { it.items.isNotEmpty() }
        return StructureOverview(sections)
    }

    /** 第一行「健康 5次 · 体温 3 · 用药 1 · 疫苗 1」只写不为 0 的分项；第二行「最近接种 12月2日」，没接种过不显示。 */
    private fun health(context: Context, events: List<EventRecord>, lastVaccineTime: Long?, now: Long): HealthLinesUiModel? {
        val counts = events.groupingBy { it.type }.eachCount()
        val parts = listOf(
            EventType.HEALTH_TEMPERATURE to CommonR.string.event_health_temperature,
            EventType.HEALTH_MEDICINE to CommonR.string.event_health_medicine,
            EventType.HEALTH_VACCINE to CommonR.string.event_health_vaccine,
            EventType.HEALTH_DOCTOR to CommonR.string.event_health_doctor,
            EventType.HEALTH_SYMPTOM to CommonR.string.event_health_symptom
        ).mapNotNull { (type, nameRes) ->
            counts[type]?.takeIf { it > 0 }?.let { context.getString(CommonR.string.statistics_health_part_format, context.getString(nameRes), it) }
        }
        val total = EventType.run { listOf(HEALTH_TEMPERATURE, HEALTH_MEDICINE, HEALTH_VACCINE, HEALTH_DOCTOR, HEALTH_SYMPTOM) }
            .sumOf { counts[it] ?: 0 }
        val summary = if (total > 0) {
            (listOf(context.getString(CommonR.string.statistics_health_head_format, total)) + parts)
                .joinToString(context.getString(CommonR.string.list_separator_dot))
        } else null
        val lastVaccine = lastVaccineTime?.let {
            context.getString(CommonR.string.statistics_health_last_vaccine_short_format, RecordTimeText.day(context, it, now))
        }
        return if (summary == null && lastVaccine == null) null else HealthLinesUiModel(summary, lastVaccine)
    }

    /**
     * 纯数据观察：这一周期里最长的一段连续睡眠（夜醒把一次睡眠分成几段），以及和上一周期最长一段比。
     * 只陈述数据，不给建议；差不到 5 分钟算差不多。
     */
    private fun insight(
        context: Context,
        calculator: StatisticsPeriodCalculator,
        sleeps: List<SleepRecord>,
        range: StatisticsDateRange.Range,
        previous: StatisticsDateRange.Range,
        period: StatisticsPeriod,
        now: Long
    ): InsightUiModel? {
        val longest = calculator.longestSleep(sleeps, range.startMillis, range.endMillis) ?: return null
        val before = calculator.longestSleep(sleeps, previous.startMillis, previous.endMillis)
        val week = period == StatisticsPeriod.WEEK
        val comparison = before?.let {
            val diff = longest.duration - it.duration
            val diffText = DurationText.compact(context, abs(diff))
            when {
                abs(diff) < SAME_THRESHOLD_MS -> context.getString(
                    if (week) CommonR.string.statistics_insight_same_as_last_week else CommonR.string.statistics_insight_same_as_last_month)
                diff > 0 -> context.getString(if (week) CommonR.string.statistics_insight_more_than_last_week_format
                    else CommonR.string.statistics_insight_more_than_last_month_format, diffText)
                else -> context.getString(if (week) CommonR.string.statistics_insight_less_than_last_week_format
                    else CommonR.string.statistics_insight_less_than_last_month_format, diffText)
            }
        }
        val start = context.getString(CommonR.string.statistics_insight_fell_asleep_format,
            RecordTimeText.dayTime(context, longest.start, now))
        return InsightUiModel(
            title = context.getString(CommonR.string.statistics_insight_longest_sleep_format,
                DurationText.compact(context, longest.duration)),
            body = listOfNotNull(start, comparison).joinToString(context.getString(CommonR.string.list_separator_dot))
        )
    }

    // ==================== 工具 ====================

    private fun rangeOf(period: StatisticsPeriod, date: LocalDate, zone: ZoneId) = when (period) {
        StatisticsPeriod.DAY -> StatisticsDateRange.day(date, zone)
        StatisticsPeriod.WEEK -> StatisticsDateRange.week(date, zone)
        StatisticsPeriod.MONTH -> StatisticsDateRange.month(date, zone)
        StatisticsPeriod.YEAR -> StatisticsDateRange.year(date, zone)
    }

    private fun datesOf(first: LocalDate, last: LocalDate): List<LocalDate> =
        generateSequence(first) { it.plusDays(1) }.takeWhile { it <= last }.toList()

    private fun count(context: Context, value: Int): String =
        context.getString(CommonR.string.statistics_kpi_count_format, value.toString())

    /** 一位小数，整数不带「.0」：「13.3」「7」。 */
    private fun oneDecimal(context: Context, value: Double): String =
        DecimalFormat("0.#", DecimalFormatSymbols.getInstance(locale(context))).format(value)

    private fun format(context: Context, date: LocalDate, skeleton: String): String =
        StatisticsDateText.format(locale(context), date, skeleton)

    private fun locale(context: Context): Locale = context.resources.configuration.locales[0]

    private fun localized(): Context = LanguageManager.localizedContext(application)

    private fun timelineMapper(context: Context, zone: ZoneId) = StatisticsTimelineMapper(
        strings = object : StatisticsTimelineMapper.Strings {
            override fun get(resId: Int): String = context.getString(resId)
            override fun format(resId: Int, vararg args: Any): String = context.getString(resId, *args)
        },
        zone = zone,
        timePattern = clockPattern(context),
        locale = locale(context)
    )

    /** 和 RecordTimeText.clock 同一套规则：系统选了 24 小时制用「HH:mm」，否则按语言取 12 小时制写法。 */
    private fun clockPattern(context: Context): String =
        if (android.text.format.DateFormat.is24HourFormat(context)) "HH:mm"
        else android.text.format.DateFormat.getBestDateTimePattern(locale(context), "hmm")

    private companion object {
        /** 起点在这个钟点及以后（20 点）时，一行从前一天晚上开始。 */
        const val EVENING_START_HOUR = 12
        /** 夜醒统计的夜间截止时刻（次日 06:00），与 StatisticsPeriodCalculator 一致。 */
        const val NIGHT_WINDOW_END_HOUR = 6
        const val MINUTE_MS = 60_000L
        const val HOUR_MS = 3_600_000L
        const val SAME_THRESHOLD_MS = 5 * MINUTE_MS
    }
}
