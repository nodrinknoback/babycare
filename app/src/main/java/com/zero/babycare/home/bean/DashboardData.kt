package com.zero.babycare.home.bean

import com.zero.babycare.home.prediction.PredictionResult
import java.util.Date

/**
 * Dashboard 首页数据模型
 */
data class DashboardData(
    // ==================== 实时状态 ====================
    /** 当前宝宝状态 */
    val currentStatus: BabyStatus = BabyStatus.AWAKE,
    /** 会话时长由 ViewModel 统一计算，暂停时不再继续增长。 */
    val ongoingSleepDurationMillis: Long? = null,
    val ongoingFeedingDurationMillis: Long? = null,
    val ongoingSleepState: OngoingState? = null,
    val ongoingFeedingState: OngoingState? = null,
    /** 含未保存会话的今日展示值，与已完成记录总量分开，避免分钟刷新重复叠加。 */
    val displayFeedingMinutes: Long = 0,
    val displaySleepMinutes: Long = 0,

    // ==================== 喂养数据 ====================
    /** 上次喂奶结束时间（时间戳，用于实时计算距上次时间） */
    val lastFeedingEndTime: Long? = null,
    /** 今日喂奶次数 */
    val feedingCount: Int = 0,
    /** 今日喂奶总时长（分钟） */
    val totalFeedingMinutes: Long = 0,

    // ==================== 睡眠数据 ====================
    /** 上次睡眠结束时间（时间戳，用于实时计算距上次时间） */
    val lastSleepEndTime: Long? = null,
    /** 今日睡眠次数 */
    val sleepCount: Int = 0,
    /** 今日睡眠总时长（分钟） */
    val totalSleepMinutes: Long = 0,

    // ==================== 尿布数据 ====================
    /** 上次换尿布时间；没有记录为 null */
    val lastDiaperTime: Long? = null,
    /** 今日换尿布次数（含干净换片） */
    val diaperCount: Int = 0,
    /** 今日湿的次数：小便 + 混合 */
    val diaperWetCount: Int = 0,
    /** 今日脏的次数：大便 + 混合；混合同时计入湿和脏，两数之和可以大于次数 */
    val diaperDirtyCount: Int = 0,
    /** 四种尿布（EventType.DIAPER_*）各自上次的时间，一键尿布面板在按钮下写「上次 2小时前」 */
    val lastDiaperTimes: Map<Int, Long> = emptyMap(),

    // ==================== 喂养补充 ====================
    /** 今日配方奶与混合喂养的奶量（ml，按开始日计入） */
    val todayMilkMl: Int = 0,
    /** 今日是否有瓶喂（配方奶或混合且填了奶量），有则副行显示奶量而不是时长 */
    val hasBottleToday: Boolean = false,
    /** 最近一次已完成喂养的方式（FeedingType.type），首页「+」按它分发 */
    val lastFeedingType: Int? = null,
    /** 上次母乳 / 混合喂养最后用的一侧，左右侧面板在这一侧标「上次」 */
    val lastFeedingSide: Side? = null,
    /** 配方奶面板的常用量与步进起点（近 30 天奶量、上次奶量） */
    val formulaHistory: com.zero.babydata.domain.FormulaAmountHistory? = null,

    // ==================== 今天的记录 ====================
    /** 今天发生或持续到今天的记录条数，与统计日视图的时间线一致 */
    val todayRecordCount: Int = 0,

    // ==================== 计时细节 ====================
    val ongoingFeedingStartAt: Long? = null,
    val ongoingSleepStartAt: Long? = null,
    /** 喂奶当前所在侧（左 / 右），未区分时为 null */
    val ongoingFeedingSide: Side? = null,
    /** 6 种活动 / 护理的未结束计时，只出现在状态卡下方的计时横条里 */
    val eventTimers: List<EventTimer> = emptyList(),

    // ==================== 预测数据 ====================
    /** 预测下次喂奶结果（包含时间、置信度、区间） */
    val feedingPrediction: PredictionResult? = null,
    /** 预测下次睡觉结果（包含时间、置信度、区间） */
    val sleepPrediction: PredictionResult? = null
) {
    // 兼容旧API
    val predictNextFeedingTime: Date? get() = feedingPrediction?.predictedTime
    val predictNextSleepTime: Date? get() = sleepPrediction?.predictedTime
    /**
     * 宝宝当前状态
     */
    enum class BabyStatus {
        /** 醒着 */
        AWAKE,
        /** 睡觉中 */
        SLEEPING,
        /** 喂奶中 */
        FEEDING
    }

    /** 页面只消费状态，不通过同步数据库查询猜测暂停或结束。 */
    enum class OngoingState { RUNNING, PAUSED, STOPPED, NEEDS_REVIEW }

    enum class Side { LEFT, RIGHT }

    /** 活动计时的展示投影；时长由 DashboardDurationMapper 按同一时钟快照计算。 */
    data class EventTimer(
        val eventType: Int,
        val state: OngoingState,
        val startAt: Long,
        val durationMillis: Long
    )
}

