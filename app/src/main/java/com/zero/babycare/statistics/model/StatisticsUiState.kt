package com.zero.babycare.statistics.model

import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import com.zero.babycare.statistics.mapper.StatisticsDateRange

/**
 * 统计页整页状态。selectedDate 是唯一主上下文，日记录区和洞察区都从它派生。
 */
data class StatisticsUiState(
    val babyId: Int = 0,
    val selectedDate: LocalDate = LocalDate.now(),
    val calendarBrowse: CalendarBrowseState = CalendarBrowseState.forDate(LocalDate.now()),
    val datesWithRecords: Set<LocalDate> = emptySet(),
    val dayRecord: DayRecordSectionUiModel = DayRecordSectionUiModel.empty(LocalDate.now()),
    val insights: InsightSectionUiModel = InsightSectionUiModel.empty(LocalDate.now()),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val clockContext: StatisticsClockContext = StatisticsClockContext.now()
)

/** 查询和渲染共享本地日期/时区；不改变用户选中日，也不以显示文本反推记录时间。 */
data class StatisticsClockContext(val zone: ZoneId, val today: LocalDate) {
    companion object {
        fun now(): StatisticsClockContext {
            val zone = ZoneId.systemDefault()
            return StatisticsClockContext(zone, LocalDate.now(zone))
        }
    }
}

/**
 * 用户动作入口，Fragment 只转发事件，不承载业务判断。
 */
sealed interface StatisticsUiEvent {
    data class SelectDate(val date: LocalDate) : StatisticsUiEvent
    data class ChangeMonth(val yearMonth: YearMonth) : StatisticsUiEvent
    data object GoToday : StatisticsUiEvent
    data object Refresh : StatisticsUiEvent
    data class OpenTimelineItem(val target: TimelineEditTarget) : StatisticsUiEvent
}

/**
 * 选中日记录区：日期上下文、摘要指标、时间轴和空态必须连续展示。
 */
data class DayRecordSectionUiModel(
    val date: LocalDate,
    val babyAgeText: String?,
    val showBirthHint: Boolean,
    val recordCountText: String,
    val summaryMetrics: List<SummaryMetricUiModel>,
    val timelineItems: List<TimelineUiItem>,
    val isEmpty: Boolean
) {
    companion object {
        fun empty(date: LocalDate): DayRecordSectionUiModel {
            return DayRecordSectionUiModel(
                date = date,
                babyAgeText = null,
                showBirthHint = true,
                recordCountText = "",
                summaryMetrics = emptyList(),
                timelineItems = emptyList(),
                isEmpty = true
            )
        }
    }
}

data class SummaryMetricUiModel(
    val type: SummaryMetricType,
    @param:StringRes val titleResId: Int,
    val primaryText: String,
    val secondaryText: String,
    @param:DrawableRes val iconResId: Int,
    @param:ColorRes val colorResId: Int,
    @param:ColorRes val surfaceColorResId: Int
)

/** 浏览日期与已选统计日期独立，翻页不应悄悄改写当天摘要的归属。 */
data class CalendarBrowseState(val monthMode: Boolean, val anchorDate: LocalDate) {
    companion object {
        fun forDate(date: LocalDate, monthMode: Boolean = false) = CalendarBrowseState(
            monthMode = monthMode,
            anchorDate = if (monthMode) date.withDayOfMonth(1) else StatisticsDateRange.week(date).startDate
        )
    }
}

enum class SummaryMetricType {
    FEEDING,
    SLEEP,
    DIAPER,
    OTHER
}

data class TimelineUiItem(
    val stableId: Long,
    val timeText: String,
    val titleText: String,
    val detailText: String,
    val noteText: String?,
    @param:DrawableRes val iconResId: Int,
    @param:ColorRes val colorResId: Int,
    @param:ColorRes val surfaceColorResId: Int,
    val editTarget: TimelineEditTarget
)

sealed interface TimelineEditTarget {
    data class Feeding(val recordId: Int) : TimelineEditTarget
    data class Sleep(val recordId: Int) : TimelineEditTarget
    /** [type] 决定去处：6 种计时活动进计时页编辑，其余在小表单面板里编辑。 */
    data class Event(val recordId: Int, val type: Int) : TimelineEditTarget
}

/**
 * 洞察区保留现有统计模型，但明确它们都由 selectedDate 派生。
 */
data class InsightSectionUiModel(
    val selectedDate: LocalDate,
    val trend: TrendOverview,
    val structure: StructureOverview,
    val growth: GrowthTrend,
    val percentile: GrowthPercentileOverview?,
    val health: HealthStats
) {
    companion object {
        fun empty(date: LocalDate): InsightSectionUiModel {
            return InsightSectionUiModel(
                selectedDate = date,
                trend = TrendOverview(emptyList()),
                structure = StructureOverview(emptyList()),
                growth = GrowthTrend.empty(),
                percentile = null,
                health = HealthStats(
                    startDate = date,
                    endDate = date,
                    temperatureCount = 0,
                    medicineCount = 0,
                    doctorCount = 0,
                    symptomCount = 0,
                    vaccineCount = 0,
                    lastVaccineTime = null
                )
            )
        }
    }
}
