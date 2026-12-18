package com.zero.babycare.statistics.model

import androidx.annotation.DrawableRes
import com.zero.babycare.statistics.mapper.StatisticsDateRange
import com.zero.babycare.statistics.mapper.TimeSpan
import com.zero.components.widget.CategoryIconView
import java.time.LocalDate
import java.time.ZoneId

/** 统计页的四个视图，分段控件「日 / 周 / 月 / 年」。 */
enum class StatisticsPeriod { DAY, WEEK, MONTH, YEAR }

/**
 * 统计页整页状态。[selectedDate] 是唯一的锚点：日视图看这一天，周 / 月 / 年视图看包含它的那一周、月、年。
 *
 * 切日期、切视图时 [content] 保留上一次的结果，[isLoading] 只驱动标题旁的小转圈，不整页转圈；
 * 只有还没有任何内容（首次进入）时才显示页面级加载或错误。
 */
data class StatisticsUiState(
    val babyId: Int = 0,
    val period: StatisticsPeriod = StatisticsPeriod.DAY,
    val selectedDate: LocalDate = LocalDate.now(),
    val calendarBrowse: CalendarBrowseState = CalendarBrowseState.forDate(LocalDate.now()),
    val datesWithRecords: Set<LocalDate> = emptySet(),
    /** 周视图作息图的横轴起点（0 / 6 / 20 点），只改显示。 */
    val scheduleStartHour: Int = 0,
    val content: StatisticsContent? = null,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val clockContext: StatisticsClockContext = StatisticsClockContext.now()
)

/** 查询和渲染共享本地日期 / 时区；不改变用户选中日，也不以显示文本反推记录时间。 */
data class StatisticsClockContext(val zone: ZoneId, val today: LocalDate) {
    companion object {
        fun now(): StatisticsClockContext {
            val zone = ZoneId.systemDefault()
            return StatisticsClockContext(zone, LocalDate.now(zone))
        }
    }
}

/** 浏览日期与已选日期独立，日历翻页不改写当天内容的归属。 */
data class CalendarBrowseState(val monthMode: Boolean, val anchorDate: LocalDate) {
    companion object {
        fun forDate(date: LocalDate, monthMode: Boolean = false) = CalendarBrowseState(
            monthMode = monthMode,
            anchorDate = if (monthMode) date.withDayOfMonth(1) else StatisticsDateRange.week(date).startDate
        )
    }
}

/** 一次加载的结果；[period] 和 [anchor] 用来判断它是不是当前请求的内容。 */
sealed interface StatisticsContent {
    val period: StatisticsPeriod
    val anchor: LocalDate
}

/**
 * 日视图：月历下面是当天的 24 小时作息条和时间线。
 * @property ageText 这一天的月龄（「4个月8天」）；没填生日时为 null，页面显示补填入口
 * @property summaryText 作息条下的一行合计（「睡眠 9小时30分 · 喂奶 7次 · 尿布 6次」）
 */
data class DayContent(
    override val anchor: LocalDate,
    val ageText: String?,
    val schedule: ScheduleRowUiModel,
    val summaryText: String,
    val timeline: List<TimelineUiItem>
) : StatisticsContent {
    override val period: StatisticsPeriod get() = StatisticsPeriod.DAY
}

/**
 * 周 / 月 / 年视图。年视图只有 KPI 和按月柱状图；作息图只在周视图里画（月视图画 30 行会密密麻麻）。
 * @property bars 柱状图三种指标的数据，卡片里的分段切换
 * @property structure 结构占比（喂养方式、尿布构成、健康分类），年视图为空
 * @property health 两行健康卡，两行都没有内容时为 null
 * @property insight 纯数据观察（最长连续睡眠和与上一周期比），没有睡眠记录时为 null
 * @property isEmpty 这段时间一条喂养、睡眠、尿布和其他记录都没有：只显示 KPI 和一句说明，不画空图表
 */
data class PeriodContent(
    override val period: StatisticsPeriod,
    override val anchor: LocalDate,
    val range: StatisticsDateRange.Range,
    val kpis: List<KpiUiModel>,
    val scheduleRows: List<ScheduleRowUiModel>,
    val bars: Map<BarMetric, BarSeriesUiModel>,
    val structure: StructureOverview,
    val health: HealthLinesUiModel?,
    val insight: InsightUiModel?,
    val isEmpty: Boolean
) : StatisticsContent

/** KPI 三列窄格：[valueText] 里的 [number] 用大号数字，其余（单位）用小号灰字。 */
data class KpiUiModel(val number: String, val valueText: String, val label: String) {
    val accessibilityText: String get() = "$label $valueText"
}

/**
 * 作息图的一行（一个 24 小时窗口）。
 * @property sleeps 睡眠的有效段（已裁到窗口内），画成横条
 * @property feedings 喂奶开始时刻，画成竖刻度
 * @property now 现在落在这一行时画一根竖线
 * @property openable 点这一行能打开这一天的日视图（不是未来）
 */
data class ScheduleRowUiModel(
    val date: LocalDate,
    val label: String,
    val window: TimeSpan,
    val sleeps: List<TimeSpan>,
    val feedings: List<Long>,
    val now: Long?,
    val accessibilityText: String,
    val openable: Boolean
)

enum class BarMetric { FEEDING, SLEEP, DIAPER }

/**
 * 柱状图的一组柱子。[value] 为 null 表示还没到的日子或月份，不画柱子。
 * [axisLabels] 与柱子一一对应，空字符串的位置不写刻度。
 */
data class BarSeriesUiModel(
    val metric: BarMetric,
    val points: List<BarPointUiModel>,
    val axisLabels: List<String>,
    val maxValue: Float,
    val maxLabel: String,
    /** 周期标识（如周期类型 + 起始日），切换周/月/年时收起旧气泡，同周期刷新时保留选中态。 */
    val periodKey: String = ""
)

data class BarPointUiModel(val value: Float?, val bubbleText: String)

/** 两行健康卡：「健康 5次 · 体温 3 · 用药 1 · 疫苗 1」和「最近接种 12月2日」，各自可以没有。 */
data class HealthLinesUiModel(val summary: String?, val lastVaccine: String?)

data class InsightUiModel(val title: String, val body: String?)

/** 时间线一行：时间、类别图标、标题、数值和备注，点按编辑、长按出「编辑 / 删除」。 */
data class TimelineUiItem(
    val stableId: Long,
    val timeText: String,
    val titleText: String,
    val detailText: String,
    val noteText: String?,
    val tone: CategoryIconView.Tone,
    @param:DrawableRes val glyphResId: Int,
    val editTarget: TimelineEditTarget
)

sealed interface TimelineEditTarget {
    data class Feeding(val recordId: Int) : TimelineEditTarget
    data class Sleep(val recordId: Int) : TimelineEditTarget
    /** [type] 决定去处：6 种计时活动进计时页编辑，其余在小表单面板里编辑。 */
    data class Event(val recordId: Int, val type: Int) : TimelineEditTarget
}
