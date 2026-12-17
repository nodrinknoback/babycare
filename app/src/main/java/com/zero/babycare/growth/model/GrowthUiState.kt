package com.zero.babycare.growth.model

import com.zero.babycare.statistics.standard.WhoIndicator
import com.zero.babydata.entity.EventType
import java.time.LocalDate

/** 成长页的三个指标；顺序就是分段控件的顺序。 */
enum class GrowthMetric(val eventType: Int, val indicator: WhoIndicator) {
    WEIGHT(EventType.GROWTH_WEIGHT, WhoIndicator.WEIGHT),
    HEIGHT(EventType.GROWTH_HEIGHT, WhoIndicator.LENGTH_HEIGHT),
    HEAD(EventType.GROWTH_HEAD, WhoIndicator.HEAD)
}

/** 画百分位带还缺什么资料；都有时为 null，不显示引导。 */
enum class GrowthGuide { GENDER_AND_BIRTHDAY, BIRTHDAY, GENDER }

data class GrowthUiState(
    val babyId: Int = 0,
    val metric: GrowthMetric = GrowthMetric.WEIGHT,
    val content: GrowthContent? = null,
    val isLoading: Boolean = false,
    val errorMessage: String? = null
)

/**
 * 一次加载的整页内容：三个指标一起算好，切换分段不用重新查询。
 * @property ageText 今天的月龄（「4个月8天」），没填生日为 null
 * @property loadedDate 按哪一天算的月龄和横轴窗口；跨过午夜回到页面时重新加载
 */
data class GrowthContent(
    val babyId: Int,
    val ageText: String?,
    val guide: GrowthGuide?,
    val metrics: Map<GrowthMetric, GrowthMetricContent>,
    val loadedDate: LocalDate
)

/**
 * 一个指标的图表和测量列表。
 * @property chart 既没有百分位带也没有测量点时为 null（没填生日、性别且没有记录），页面只显示空列表
 * @property beyondWhoRange 宝宝已满 5 岁或有 5 岁以后的测量，图下说明超出 WHO 0–5 岁参考范围
 */
data class GrowthMetricContent(
    val chart: GrowthChartUiModel?,
    val rows: List<GrowthRowUiModel>,
    val beyondWhoRange: Boolean
)

/**
 * 成长曲线：横轴是月龄（有生日）或日期（没生日，按纪元日），纵轴是当前单位下的数值。
 * 刻度文字已经按语言和单位排好，视图只负责按坐标画。
 */
data class GrowthChartUiModel(
    val xMin: Float,
    val xMax: Float,
    val xTicks: List<AxisTick>,
    /** 横轴名称（「月龄」）；按日期画时为 null。 */
    val xTitle: String?,
    val yMin: Float,
    val yMax: Float,
    /** 从下到上；最上面一格的文字带单位（「10 kg」）。 */
    val yTicks: List<AxisTick>,
    val bands: PercentileBands?,
    /** 按时间先后排列。 */
    val points: List<GrowthPointUiModel>,
    val accessibilityText: String
)

data class AxisTick(val value: Float, val label: String)

/** WHO 百分位带：同一组横坐标上的 P3、P15、P50、P85、P97（已换算成当前单位）。 */
data class PercentileBands(
    val xs: List<Float>,
    val p3: List<Float>,
    val p15: List<Float>,
    val p50: List<Float>,
    val p85: List<Float>,
    val p97: List<Float>
)

/** 一次测量在图上的点；[description] 同时用于气泡和读屏（「12月10日 · 6.8 kg · 约 P45」）。 */
data class GrowthPointUiModel(
    val recordId: Int,
    val x: Float,
    val y: Float,
    val description: String
)

/**
 * 测量列表的一行：左边日期和当时的月龄，右边数值和「+0.3 kg · 约 P45」。
 * @property ageText 测量那天的月龄，没填生日为 null
 * @property detailText 和上次比的变化与百分位，第一次测量且没有百分位时为 null
 */
data class GrowthRowUiModel(
    val recordId: Int,
    val dateText: String,
    val ageText: String?,
    val valueText: String,
    val detailText: String?,
    val accessibilityText: String
)
