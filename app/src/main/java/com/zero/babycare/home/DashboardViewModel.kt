package com.zero.babycare.home

import androidx.annotation.StringRes
import androidx.lifecycle.viewModelScope
import com.zero.babycare.home.record.QuickRecordCommands
import com.zero.babycare.home.record.event.OtherRecordsController
import com.zero.babycare.home.record.QuickTimerCommands
import com.zero.babycare.home.record.formula.FormulaFormView
import com.zero.babycare.home.bean.DashboardData
import com.zero.babycare.home.prediction.PredictionManager
import com.zero.babycare.home.prediction.PredictionRecordSelector
import com.zero.babycare.outside.TimerNotifications
import com.zero.babydata.domain.BabyDataHelper.repository
import com.zero.babydata.domain.RecordDurationCalculator
import com.zero.babydata.domain.StoredRecord
import com.zero.babydata.domain.BreastSide
import com.zero.babydata.domain.TimerPart
import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.domain.TimerRecordSnapshot
import com.zero.babydata.entity.BabyInfo
import com.zero.babydata.entity.EventRecord
import com.zero.babydata.entity.EventType
import com.zero.babydata.entity.FeedingRecord
import com.zero.babydata.entity.FeedingType
import com.zero.babydata.entity.SleepRecord
import com.zero.common.util.DateUtils
import com.zero.common.util.TimerClock
import com.zero.components.base.vm.BaseViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Date
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

class DashboardViewModel : BaseViewModel() {

    private val _dashboardUiState = MutableStateFlow<DashboardUiState>(DashboardUiState.Loading)
    val dashboardUiState: StateFlow<DashboardUiState> = _dashboardUiState

    /** 当前宝宝有计时通知被用户划掉时为 true：状态卡下显示「在通知栏显示」。 */
    val timerNotificationHidden: StateFlow<Boolean> = combine(_dashboardUiState, TimerNotifications.hiddenBabyIds) { state, hidden ->
        state is DashboardUiState.Content && state.babyId in hidden
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000L), false)

    /** 「在通知栏显示」：按 Room 重新显示当前宝宝被划掉的计时通知。 */
    fun showTimerNotifications() {
        (_dashboardUiState.value as? DashboardUiState.Content)?.let { TimerNotifications.restore(it.babyId) }
    }

    /** 首页按钮的一次性结果：保存后的胶囊提示、需要去记录页处理、失败提示；无需在重建后重放。 */
    sealed interface Event {
        /** 计时已保存，胶囊提示带「继续计时」 */
        data class Saved(val kind: TimerRecordKind, val feedingType: Int, val durationMs: Long,
            val babyId: Int, val recordId: Int) : Event
        /** 一键尿布、配方奶面板等瞬时新增已保存，胶囊提示带「撤销」 */
        data class Added(val record: StoredRecord) : Event
        data class OpenTimer(val kind: TimerRecordKind) : Event
        data class Failed(@StringRes val messageRes: Int) : Event
    }

    private val _events = Channel<Event>(Channel.BUFFERED)
    val events: Flow<Event> = _events.receiveAsFlow()

    private val quickTimer = QuickTimerCommands()
    private val quickRecords = QuickRecordCommands()
    private val commandMutex = Mutex()
    private var timerCommandJob: Job? = null

    /** 「其他记录」面板、小表单和尿布补充详情：结果由页面收集后弹面板或显示胶囊提示。 */
    internal val otherRecords = OtherRecordsController(viewModelScope, quickRecords = quickRecords)

    private var currentBaby: BabyInfo? = null
    private var loadJob: Job? = null
    private var loadedSnapshot: LoadedDashboard? = null

    companion object {
        /** 预测使用的最近记录数 */
        private const val PREDICTION_RECORD_COUNT = 15
        private const val CLOCK_TICK_MS = 60_000L
        private val DIAPER_TYPES = listOf(EventType.DIAPER_WET, EventType.DIAPER_DIRTY,
            EventType.DIAPER_MIXED, EventType.DIAPER_DRY)
    }

    init {
        observeRecordChanges()
        startClockTicker()
    }

    /**
     * 设置 Dashboard 当前宝宝。
     *
     * 当前宝宝是首页查询的根输入；宝宝切换或宝宝信息编辑后必须重新生成完整状态，
     * 避免 Fragment 通过同步查询自行判断刷新时机。
     */
    fun setCurrentBaby(baby: BabyInfo?) {
        val previousBaby = currentBaby
        currentBaby = baby

        if (baby == null) {
            loadJob?.cancel()
            loadedSnapshot = null
            _dashboardUiState.value = DashboardUiState.NoBaby
            return
        }

        if (previousBaby != baby || _dashboardUiState.value !is DashboardUiState.Content) {
            refreshDashboard()
        }
    }

    /**
     * 页面重新可见时请求一次刷新。
     *
     * 该入口由 ViewModel 统一去重和取消旧查询，Fragment 不再维护 Handler 防抖。
     */
    fun onVisible() {
        refreshDashboard()
    }
    
    /**
     * 状态卡「开始睡觉」：直接开始睡眠计时。[openPage] 给 App 外入口（快捷方式「开始睡觉」）用：
     * 首页被别的页面盖着时，开始后打开睡眠页，家长能看到计时已经开始。
     */
    fun startSleep(openPage: Boolean = false) =
        runCommand(openOnStart = TimerRecordKind.SLEEP.takeIf { openPage }) { quickTimer.startSleep(it) }

    /** 「喂奶」行的「+」选好左右侧后开始计时，喂养方式沿用上次的母乳或混合。 */
    fun startFeeding(feedingType: Int, side: DashboardData.Side) = runCommand {
        quickTimer.startFeeding(it, feedingType, if (side == DashboardData.Side.LEFT) TimerPart.LEFT else TimerPart.RIGHT)
    }

    /** 状态卡「醒了」「结束」：结束并保存；需要核对或确认时改为打开记录页。 */
    fun finishTimer(kind: TimerRecordKind) = runCommand { quickTimer.finish(it, kind) }

    /** 「其他记录」行：读出常用顺序和里程碑日期后打开分组面板。 */
    fun openOtherRecords() {
        currentBaby?.babyId?.let(otherRecords::openSheet)
    }

    /** 分组面板里选了一项：计时类进计时页，其余打开小表单。 */
    fun pickOtherRecord(type: Int) {
        currentBaby?.babyId?.let { otherRecords.pick(it, type) }
    }

    /** 小表单「保存」：新增记到当前宝宝名下，修改按原记录写回。 */
    fun saveEventRecord(record: EventRecord) {
        currentBaby?.babyId?.let { otherRecords.save(it, record) }
    }

    /** 一键尿布：点一下就保存，[time] 为空表示「现在」。 */
    fun addDiaper(type: Int, time: Long?) = runAdd { babyId ->
        quickRecords.addEvent(EventRecord(babyId = babyId, type = type, time = time ?: System.currentTimeMillis(),
            createdAt = System.currentTimeMillis()))
    }

    /** 配方奶面板「保存」：只记时间不计时（feedingEnd 为 0，按发生时刻统计）。 */
    fun addFormula(input: FormulaFormView.Input) = runAdd { babyId ->
        quickRecords.addFeeding(FeedingRecord(babyId = babyId, feedingType = FeedingType.FORMULA.type,
            feedingStart = input.time, feedingAmount = input.amountMl, note = input.note,
            createdAt = System.currentTimeMillis()))
    }

    /** 瞬时新增（尿布、配方奶面板已确认提交）：按锁串行执行，不因前序任务未结束而静默丢弃用户输入。 */
    private fun runAdd(action: suspend (babyId: Int) -> StoredRecord) {
        val babyId = currentBaby?.babyId ?: return
        viewModelScope.launch {
            commandMutex.withLock {
                val event = try {
                    Event.Added(action(babyId))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    Event.Failed(com.zero.common.R.string.save_failed)
                }
                _events.send(event)
            }
        }
    }

    /** 计时开始 / 结束按钮：提交中忽略连点，半夜双击不会产生重复记录；结果经 BabyRecordChangeBus 刷新首页。 */
    private fun runCommand(openOnStart: TimerRecordKind? = null, action: suspend (babyId: Int) -> QuickTimerCommands.Outcome) {
        val babyId = currentBaby?.babyId ?: return
        if (timerCommandJob?.isActive == true) return
        timerCommandJob = viewModelScope.launch {
            commandMutex.withLock {
                val event = try {
                    when (val outcome = action(babyId)) {
                        is QuickTimerCommands.Outcome.Saved -> Event.Saved(outcome.kind, outcome.feedingType,
                            outcome.durationMs, outcome.babyId, outcome.recordId)
                        is QuickTimerCommands.Outcome.NeedsPage -> Event.OpenTimer(outcome.kind)
                        QuickTimerCommands.Outcome.Started -> openOnStart?.let(Event::OpenTimer)
                        QuickTimerCommands.Outcome.Changed, QuickTimerCommands.Outcome.Gone -> null
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    Event.Failed(com.zero.common.R.string.save_failed)
                }
                event?.let { _events.send(it) }
            }
        }
    }

    /**
     * 加载 Dashboard 数据。
     */
    private fun refreshDashboard() {
        val baby = currentBaby ?: run {
            _dashboardUiState.value = DashboardUiState.NoBaby
            return
        }

        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (_dashboardUiState.value !is DashboardUiState.Content) {
                _dashboardUiState.value = DashboardUiState.Loading
            }

            try {
                val snapshot = buildDashboardData(baby)
                loadedSnapshot = snapshot
                _dashboardUiState.value = DashboardUiState.Content(
                    babyId = baby.babyId,
                    babyName = baby.name,
                    data = DashboardDurationMapper.update(
                        snapshot.data, snapshot.feedingSession, snapshot.sleepSession, snapshot.sampledAt,
                        clock = TimerClock.snapshot(), events = snapshot.eventTimers
                    ),
                    nowMillis = snapshot.sampledAt,
                    timeZoneId = snapshot.timeZoneId
                )
            } catch (throwable: Throwable) {
                if (throwable is CancellationException) throw throwable
                // 页面只暴露可恢复的通用错误态，避免把数据库或设备异常细节带到 UI 与日志。
                _dashboardUiState.value = DashboardUiState.Error
            }
        }
    }

    private suspend fun buildDashboardData(baby: BabyInfo): LoadedDashboard {
        return withContext(Dispatchers.IO) {
            val babyId = baby.babyId
            val babyAgeMonths = com.zero.babycare.home.prediction.PredictionAgePolicy.ageMonths(baby.birthDate)
            val now = Date()
            val timeZoneId = ZoneId.systemDefault().id
            val (startOfDay, endOfDay) = DateUtils.getDayRange(now)

            // 查询今日数据
            val feedings = repository.getFeedingRecordsForDay(babyId, startOfDay, endOfDay)
            val sleeps = repository.getSleepRecordsForDay(babyId, startOfDay, endOfDay)
            // 查询与当天有重叠的记录（用于跨天时长统计）
            val feedingOverlaps = repository.getFeedingRecordsIntersectingDay(babyId, startOfDay, endOfDay)
            val sleepOverlaps = repository.getSleepRecordsIntersectingDay(babyId, startOfDay, endOfDay)

            // 预测在数据库先筛选完成记录，再按完成时间限量，避免辅食占用奶类样本额度。
            val recentFeedings = repository.getRecentCompletedMilkFeedings(babyId, PREDICTION_RECORD_COUNT)
            val recentSleeps = repository.getRecentCompletedSleeps(babyId, PREDICTION_RECORD_COUNT)

            // 计算当前状态（使用 OngoingRecordManager）
            val sleepSession = OngoingRecordManager.getSleepSession(babyId)
            val feedingSession = OngoingRecordManager.getFeedingSession(babyId)
            // 6 种活动 / 护理的计时不进状态卡，只在下方计时横条里出现。
            val eventTimers = repository.timers.observeUnfinished(babyId).first()
                .filter { it.ref.kind == TimerRecordKind.EVENT }

            // “距上次喂养”继续包含辅食；它与只预测下一次吃奶的样本范围不同。
            val lastFeeding = repository.getLastFeedingRecord(babyId)
            val lastFeedingEndTime = lastFeeding?.let(PredictionRecordSelector::feedingEnd)
                ?.takeIf { it > 0L }
            val lastSleepEndTime = repository.getLastSleepRecord(babyId)?.let(PredictionRecordSelector::sleepEnd)
                ?.takeIf { it > 0L }

            // 已完成记录与会话增量分别保留，分钟跳动只更新会话派生值。
            val feedingCount = feedings.size
            val totalFeedingMs = calculateOverlappedFeedingDuration(
                records = feedingOverlaps,
                startOfDay = startOfDay,
                endOfDay = endOfDay
            )
            val totalFeedingMinutes = TimeUnit.MILLISECONDS.toMinutes(totalFeedingMs)

            val sleepCount = sleeps.size
            val totalSleepMs = calculateOverlappedSleepDuration(
                records = sleepOverlaps,
                startOfDay = startOfDay,
                endOfDay = endOfDay
            )
            val totalSleepMinutes = TimeUnit.MILLISECONDS.toMinutes(totalSleepMs)

            // 使用 PredictionManager 预测
            val feedingPrediction = PredictionManager.predictNextFeeding(
                babyAgeMonths = babyAgeMonths,
                feedingRecords = recentFeedings,
                sleepRecords = recentSleeps
            )
            val sleepPrediction = PredictionManager.predictNextSleep(
                babyAgeMonths = babyAgeMonths,
                sleepRecords = recentSleeps,
                feedingRecords = recentFeedings
            )

            // 尿布：湿 = 小便 + 混合，脏 = 大便 + 混合；干净换片只计次数。
            val diapers = repository.getEventRecordsForDay(babyId, startOfDay, endOfDay)
                .filter { EventType.isDiaper(it.type) }
            val wetTypes = setOf(EventType.DIAPER_WET, EventType.DIAPER_MIXED)
            val dirtyTypes = setOf(EventType.DIAPER_DIRTY, EventType.DIAPER_MIXED)
            // 瓶喂奶量只算配方奶和混合，与统计日摘要的口径一致。
            val bottleFeedings = feedings.filter {
                (it.feedingType == FeedingType.FORMULA.type || it.feedingType == FeedingType.MIXED.type) &&
                    (it.feedingAmount ?: 0) > 0
            }
            val zone = ZoneId.of(timeZoneId)
            val today = Instant.ofEpochMilli(now.time).atZone(zone).toLocalDate()

            val data = DashboardData(
                lastFeedingEndTime = lastFeedingEndTime,
                feedingCount = feedingCount,
                totalFeedingMinutes = totalFeedingMinutes,
                lastSleepEndTime = lastSleepEndTime,
                sleepCount = sleepCount,
                totalSleepMinutes = totalSleepMinutes,
                lastDiaperTime = repository.getLatestEventTimeInCategory(babyId, EventType.CATEGORY_DIAPER),
                diaperCount = diapers.size,
                diaperWetCount = diapers.count { it.type in wetTypes },
                diaperDirtyCount = diapers.count { it.type in dirtyTypes },
                lastDiaperTimes = DIAPER_TYPES.mapNotNull { type ->
                    repository.getLatestEventRecordsByType(babyId, type, 1).firstOrNull()?.let { type to it.time }
                }.toMap(),
                todayMilkMl = bottleFeedings.sumOf { it.feedingAmount ?: 0 },
                hasBottleToday = bottleFeedings.isNotEmpty(),
                lastFeedingType = lastFeeding?.feedingType,
                lastFeedingSide = lastFeeding?.let(::lastBreastSideOf),
                formulaHistory = repository.getFormulaAmountHistory(babyId, now.time),
                todayRecordCount = repository.getTimelineRecords(babyId, today, zone).size,
                feedingPrediction = feedingPrediction,
                sleepPrediction = sleepPrediction
            )
            LoadedDashboard(data, feedingSession, sleepSession, eventTimers, now.time, timeZoneId)
        }
    }

    private fun lastBreastSideOf(record: FeedingRecord): DashboardData.Side? = when (BreastSide.lastOf(record)) {
        TimerPart.LEFT -> DashboardData.Side.LEFT
        TimerPart.RIGHT -> DashboardData.Side.RIGHT
        else -> null
    }

    private data class LoadedDashboard(
        val data: DashboardData,
        val feedingSession: OngoingRecordManager.OngoingSession?,
        val sleepSession: OngoingRecordManager.OngoingSession?,
        val eventTimers: List<TimerRecordSnapshot>,
        val sampledAt: Long,
        val timeZoneId: String
    )

    private fun observeRecordChanges() {
        viewModelScope.launch {
            BabyRecordChangeBus.changes.collect { changedBabyId ->
                if (changedBabyId == BabyRecordChangeBus.ALL_BABIES_CHANGED || changedBabyId == currentBaby?.babyId) {
                    refreshDashboard()
                }
            }
        }
    }

    private fun startClockTicker() {
        viewModelScope.launch {
            while (isActive) {
                delay(CLOCK_TICK_MS)
                refreshClock()
            }
        }
    }

    /**
     * 分钟级时钟更新相对时间与会话时长，自然日改变时重载今日数据。
     */
    private fun refreshClock() {
        val state = _dashboardUiState.value as? DashboardUiState.Content ?: return
        val now = System.currentTimeMillis()
        // 即使没有可用预测也必须在午夜重载，避免整晚停留首页后仍展示昨天的次数。
        // 过期预测由时间渲染隐藏即可；每分钟查询也无法凭空产生新样本。
        if (DashboardClockPolicy.needsDayReload(state.nowMillis, now, state.timeZoneId)) {
            refreshDashboard()
        } else {
            val snapshot = loadedSnapshot ?: return
            _dashboardUiState.value = state.copy(
                nowMillis = now,
                data = DashboardDurationMapper.update(
                    state.data, snapshot.feedingSession, snapshot.sleepSession, now,
                    clock = TimerClock.snapshot(), events = snapshot.eventTimers
                )
            )
        }
    }

    /**
     * 计算喂养记录与当天的重叠时长（毫秒）
     * 仅对跨天记录做截断，避免“今日时长”被放大或漏算
     */
    private fun calculateOverlappedFeedingDuration(
        records: List<FeedingRecord>,
        startOfDay: Long,
        endOfDay: Long
    ): Long {
        return records.sumOf { record ->
            RecordDurationCalculator.feedingDuration(record, startOfDay, endOfDay) ?: 0L
        }
    }

    /**
     * 计算睡眠记录与当天的重叠时长（毫秒）
     * 仅对跨天记录做截断，避免“今日时长”被放大或漏算
     */
    private fun calculateOverlappedSleepDuration(
        records: List<SleepRecord>,
        startOfDay: Long,
        endOfDay: Long
    ): Long {
        return records.sumOf { record ->
            RecordDurationCalculator.sleepDuration(record, startOfDay, endOfDay) ?: 0L
        }
    }

}
