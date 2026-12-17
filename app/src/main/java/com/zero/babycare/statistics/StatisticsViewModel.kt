package com.zero.babycare.statistics

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.zero.babycare.home.BabyRecordChangeBus
import com.zero.babycare.home.record.event.OtherRecordsController
import com.zero.babycare.statistics.mapper.StatisticsDateRange
import com.zero.babycare.statistics.model.CalendarBrowseState
import com.zero.babycare.statistics.model.StatisticsClockContext
import com.zero.babycare.statistics.model.StatisticsPeriod
import com.zero.babycare.statistics.model.StatisticsUiState
import com.zero.babycare.statistics.model.TimelineEditTarget
import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.room.BabyRepository
import com.zero.common.ext.getAppString
import com.zero.common.mmkv.MMKVKeys
import com.zero.common.mmkv.MMKVStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth

/**
 * 统计页 ViewModel：日 / 周 / 月 / 年四个视图共用一个锚点日期。
 *
 * 需要 Application：内容里的文案按当前应用语言组装（LanguageManager.localizedContext）。
 * 新的请求取消旧请求，旧协程的结果不会覆盖新页面；加载期间保留上一次的内容。
 */
class StatisticsViewModel @JvmOverloads constructor(
    application: Application,
    private val savedStateHandle: SavedStateHandle,
    injectedRepository: BabyRepository? = null
) : AndroidViewModel(application) {

    private val repository = injectedRepository ?: BabyRepository(application)
    private val contentLoader = StatisticsContentLoader(application, repository)

    /** 时间线点瞬时事件在小表单里修改，长按删除也走这里；结果由页面显示「已修改 / 已删除 … · 撤销」。 */
    internal val otherRecords = OtherRecordsController(viewModelScope, { repository })

    private val _uiState = MutableStateFlow(restoreState())
    val uiState: StateFlow<StatisticsUiState> = _uiState.asStateFlow()

    private var contentJob: Job? = null
    private var calendarJob: Job? = null
    private var requestedClock = _uiState.value.clockContext

    init {
        // 保存允许离页：返回统计后的首次查询可能早于提交完成，要继续接收提交后的变更信号。
        viewModelScope.launch {
            BabyRecordChangeBus.changes.collect { changedBabyId ->
                val babyId = _uiState.value.babyId
                if (babyId > 0 && (changedBabyId == babyId || changedBabyId == BabyRecordChangeBus.ALL_BABIES_CHANGED)) {
                    load()
                }
            }
        }
    }

    // ==================== 用户动作 ====================

    fun setBabyId(babyId: Int) {
        if (_uiState.value.babyId == babyId) return
        // 换宝宝时旧内容不能冒充新宝宝的数据。
        _uiState.update { it.copy(babyId = babyId, content = null, datesWithRecords = emptySet()) }
        load()
    }

    fun selectPeriod(period: StatisticsPeriod) {
        if (_uiState.value.period == period) return
        savedStateHandle[KEY_PERIOD] = period.name
        _uiState.update { it.copy(period = period) }
        load()
    }

    /** 选中某一天：日视图的月历、周期视图的日期面板都走这里；周 / 月 / 年视图取包含它的周期。 */
    fun selectDate(date: LocalDate) {
        val state = _uiState.value
        val browse = CalendarBrowseState.forDate(date, state.calendarBrowse.monthMode)
        if (state.selectedDate == date && state.calendarBrowse == browse) return
        savedStateHandle[KEY_DATE] = date.toString()
        saveCalendarBrowse(browse)
        _uiState.update { it.copy(selectedDate = date, calendarBrowse = browse) }
        load()
    }

    fun goToToday() = selectDate(LocalDate.now(_uiState.value.clockContext.zone))

    /** 周视图点作息图的某一行：切到那一天的日视图。 */
    fun openDay(date: LocalDate) {
        val browse = CalendarBrowseState.forDate(date, _uiState.value.calendarBrowse.monthMode)
        savedStateHandle[KEY_PERIOD] = StatisticsPeriod.DAY.name
        savedStateHandle[KEY_DATE] = date.toString()
        saveCalendarBrowse(browse)
        _uiState.update { it.copy(period = StatisticsPeriod.DAY, selectedDate = date, calendarBrowse = browse) }
        load()
    }

    fun setScheduleStartHour(hour: Int) {
        if (_uiState.value.scheduleStartHour == hour) return
        MMKVStore.put(MMKVKeys.STATISTICS_SCHEDULE_START_HOUR, hour)
        _uiState.update { it.copy(scheduleStartHour = hour) }
        if (_uiState.value.period == StatisticsPeriod.WEEK) load()
    }

    fun refreshData() = load()

    /** 返回前台时核对时区 / 日期；系统校时广播强制刷新，但保留选中日和日历的浏览位置。 */
    fun onClockChanged(force: Boolean = false) {
        if (force || requestedClock != StatisticsClockContext.now()) load()
    }

    /** 浏览状态只改变月历，内容继续归属选中日；进程恢复也保留两者的区别。 */
    fun onCalendarBrowsed(browse: CalendarBrowseState) {
        if (_uiState.value.calendarBrowse == browse) return
        saveCalendarBrowse(browse)
        _uiState.update { it.copy(calendarBrowse = browse, datesWithRecords = emptySet()) }
        loadCalendarMarks()
    }

    /** 时间线长按「删除」：不弹确认，删除后 5 秒内可以撤销。 */
    fun deleteRecord(target: TimelineEditTarget) {
        val babyId = _uiState.value.babyId.takeIf { it > 0 } ?: return
        when (target) {
            is TimelineEditTarget.Feeding -> otherRecords.deleteRecord(TimerRecordKind.FEEDING, target.recordId, babyId)
            is TimelineEditTarget.Sleep -> otherRecords.deleteRecord(TimerRecordKind.SLEEP, target.recordId, babyId)
            is TimelineEditTarget.Event -> otherRecords.deleteRecord(TimerRecordKind.EVENT, target.recordId, babyId)
        }
    }

    // ==================== 加载 ====================

    private fun load() {
        val state = _uiState.value
        val babyId = state.babyId
        val period = state.period
        val date = state.selectedDate
        val startHour = state.scheduleStartHour
        val clock = StatisticsClockContext.now()
        requestedClock = clock
        contentJob?.cancel()
        if (babyId <= 0) {
            calendarJob?.cancel()
            _uiState.update { it.copy(content = null, isLoading = false, errorMessage = null, clockContext = clock) }
            return
        }
        _uiState.update { it.copy(isLoading = true, clockContext = clock) }
        contentJob = viewModelScope.launch {
            try {
                val content = if (period == StatisticsPeriod.DAY) contentLoader.loadDay(babyId, date, clock)
                    else contentLoader.loadPeriod(babyId, period, date, clock, startHour)
                currentCoroutineContext().ensureActive()
                if (isCurrent(babyId, period, date, startHour) && acceptsClock(clock)) {
                    _uiState.update { it.copy(content = content, isLoading = false, errorMessage = null) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                if (isCurrent(babyId, period, date, startHour) && acceptsClock(clock)) {
                    _uiState.update { it.copy(isLoading = false, errorMessage = loadFailedText()) }
                }
            }
        }
        if (period == StatisticsPeriod.DAY) loadCalendarMarks() else calendarJob?.cancel()
    }

    private fun isCurrent(babyId: Int, period: StatisticsPeriod, date: LocalDate, startHour: Int): Boolean {
        val state = _uiState.value
        return state.babyId == babyId && state.period == period && state.selectedDate == date &&
            state.scheduleStartHour == startHour
    }

    /** 查询期间切换了时区：丢弃旧结果，由最新的时间上下文重新加载。 */
    private fun acceptsClock(clock: StatisticsClockContext): Boolean {
        if (clock == StatisticsClockContext.now()) return true
        onClockChanged()
        return false
    }

    /** 月历上的记录点只覆盖可见的日期范围（月视图补齐首尾周）；只允许最新的浏览请求写回。 */
    private fun loadCalendarMarks() {
        val state = _uiState.value
        val babyId = state.babyId
        val browse = state.calendarBrowse
        val zone = requestedClock.zone
        calendarJob?.cancel()
        if (babyId <= 0) return
        calendarJob = viewModelScope.launch {
            try {
                val month = YearMonth.from(browse.anchorDate)
                val firstDate = if (browse.monthMode) StatisticsDateRange.week(month.atDay(1), zone).startDate
                    else browse.anchorDate
                val lastDate = if (browse.monthMode) StatisticsDateRange.week(month.atEndOfMonth(), zone).endDate
                    else browse.anchorDate.plusDays(6)
                val dates = withContext(Dispatchers.IO) {
                    buildSet {
                        var queryMonth = YearMonth.from(firstDate)
                        while (queryMonth <= YearMonth.from(lastDate)) {
                            addAll(repository.getDatesWithRecords(babyId, queryMonth, zone).filter { it in firstDate..lastDate })
                            queryMonth = queryMonth.plusMonths(1)
                        }
                    }
                }
                currentCoroutineContext().ensureActive()
                if (_uiState.value.babyId == babyId && _uiState.value.calendarBrowse == browse) {
                    _uiState.update { it.copy(datesWithRecords = dates) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 记录点只是辅助信息，读不到时不影响页面内容。
            }
        }
    }

    // ==================== 状态保存 ====================

    private fun restoreState(): StatisticsUiState {
        val date = readSavedDate(KEY_DATE) ?: LocalDate.now()
        val period = savedStateHandle.get<String>(KEY_PERIOD)
            ?.let { name -> StatisticsPeriod.entries.firstOrNull { it.name == name } } ?: StatisticsPeriod.DAY
        val startHour = MMKVStore.getInt(MMKVKeys.STATISTICS_SCHEDULE_START_HOUR, 0)
            .takeIf { it in SCHEDULE_START_HOURS } ?: 0
        return StatisticsUiState(
            period = period,
            selectedDate = date,
            calendarBrowse = CalendarBrowseState.forDate(
                readSavedDate(KEY_CALENDAR_ANCHOR) ?: date,
                savedStateHandle[KEY_CALENDAR_MONTH] ?: false
            ),
            scheduleStartHour = startHour
        )
    }

    private fun saveCalendarBrowse(browse: CalendarBrowseState) {
        savedStateHandle[KEY_CALENDAR_ANCHOR] = browse.anchorDate.toString()
        savedStateHandle[KEY_CALENDAR_MONTH] = browse.monthMode
    }

    private fun readSavedDate(key: String): LocalDate? = savedStateHandle.get<String>(key)?.let {
        runCatching { LocalDate.parse(it) }.getOrNull()
    }

    private fun loadFailedText(): String =
        getApplication<Application>().getAppString(com.zero.common.R.string.data_load_failed)

    companion object {
        /** 作息图横轴起点的三个选项：0 点（自然日）、6 点（白天在前）、20 点（一整段夜觉画在同一行）。 */
        val SCHEDULE_START_HOURS = listOf(0, 6, 20)

        private const val KEY_PERIOD = "statistics_period"
        private const val KEY_DATE = "statistics_selected_date"
        private const val KEY_CALENDAR_ANCHOR = "statistics_calendar_anchor"
        private const val KEY_CALENDAR_MONTH = "statistics_calendar_month"
    }
}
