package com.zero.babycare.growth

import android.app.Application
import android.content.Context
import com.zero.babycare.R
import com.zero.babycare.babies.BabyAgePolicy
import com.zero.babycare.growth.model.AxisTick
import com.zero.babycare.growth.model.GrowthChartUiModel
import com.zero.babycare.growth.model.GrowthContent
import com.zero.babycare.growth.model.GrowthGuide
import com.zero.babycare.growth.model.GrowthMetric
import com.zero.babycare.growth.model.GrowthMetricContent
import com.zero.babycare.growth.model.GrowthPointUiModel
import com.zero.babycare.growth.model.GrowthRowUiModel
import com.zero.babycare.growth.model.PercentileBands
import com.zero.babycare.home.record.RecordTimeText
import com.zero.babycare.statistics.mapper.StatisticsDateText
import com.zero.babycare.statistics.mapper.StatisticsGrowthCutoff
import com.zero.babycare.statistics.mapper.WhoSexParser
import com.zero.babycare.statistics.standard.DAYS_PER_MONTH
import com.zero.babycare.statistics.standard.WHO_MAX_MONTHS
import com.zero.babycare.statistics.standard.WhoGrowthStandardProvider
import com.zero.babycare.statistics.standard.WhoSex
import com.zero.babydata.entity.EventRecord
import com.zero.babydata.entity.GrowthData
import com.zero.babydata.room.BabyRepository
import com.zero.common.util.LanguageManager
import com.zero.common.util.UnitConfig
import com.zero.common.util.UnitConverter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import com.zero.common.R as CommonR

/**
 * 成长页一次加载的读取与计算：同一事务读出宝宝资料和全部测量，再按指标算图表和列表。
 *
 * 数值先统一换成 WHO 用的 kg / cm 算百分位，再换成设置里的单位显示；百分位带用 LMS 反解画出。
 * 横轴窗口按今天的月龄和最晚一次测量自动取 0–6 / 12 / 24 / 60 个月，新生儿不会被压在 5 年坐标的左端。
 */
internal class GrowthContentLoader(
    private val application: Application,
    private val repository: BabyRepository,
    private val standard: WhoGrowthStandardProvider = WhoGrowthStandardProvider(application)
) {

    suspend fun load(babyId: Int, today: LocalDate, zone: ZoneId): GrowthContent = withContext(Dispatchers.IO) {
        val snapshot = repository.getGrowthSnapshot(babyId)
        val context = LanguageManager.localizedContext(application)
        val birthMillis = snapshot.baby?.birthDate?.takeIf { it > 0L }
        val birthDate = birthMillis?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val sex = WhoSexParser.parse(snapshot.baby?.gender)
        val profile = Profile(birthMillis, birthDate, sex, today, zone)
        GrowthContent(
            babyId = babyId,
            ageText = birthMillis?.let { BabyAgePolicy.age(it, today, zone).format(context) },
            guide = when {
                birthDate == null && sex == WhoSex.UNKNOWN -> GrowthGuide.GENDER_AND_BIRTHDAY
                birthDate == null -> GrowthGuide.BIRTHDAY
                sex == WhoSex.UNKNOWN -> GrowthGuide.GENDER
                else -> null
            },
            metrics = GrowthMetric.entries.associateWith { metric ->
                metricContent(context, metric, snapshot.records.filter { it.type == metric.eventType }, profile)
            },
            loadedDate = today
        )
    }

    /** 宝宝资料里和成长曲线有关的部分；生日按本地日历日期算月龄。 */
    private class Profile(
        val birthMillis: Long?,
        val birthDate: LocalDate?,
        val sex: WhoSex,
        val today: LocalDate,
        val zone: ZoneId
    ) {
        val hasStandard: Boolean get() = birthDate != null && sex != WhoSex.UNKNOWN
    }

    /** 一次有效测量：[display] 是设置单位下的值，[standardValue] 是 kg / cm。 */
    private class Measurement(
        val record: EventRecord,
        val date: LocalDate,
        val ageDays: Long?,
        val display: Double,
        val percentile: Int?
    ) {
        val ageMonths: Double? get() = ageDays?.let { it / DAYS_PER_MONTH }
    }

    private fun metricContent(context: Context, metric: GrowthMetric, records: List<EventRecord>, profile: Profile): GrowthMetricContent {
        val unit = displayUnit(metric)
        val unitLabel = context.getString(unitLabelRes(metric))
        val measurements = records.sortedWith(StatisticsGrowthCutoff.measurementOrder).mapNotNull { record ->
            val data = GrowthData.fromJson(record.extraData)?.takeIf { it.value.isFinite() && it.value > 0.0 }
                ?: return@mapNotNull null
            val date = Instant.ofEpochMilli(record.time).atZone(profile.zone).toLocalDate()
            val ageDays = profile.birthDate?.let { ChronoUnit.DAYS.between(it, date) }?.takeIf { it >= 0 }
            val standardValue = toStandard(metric, data)
            val percentile = if (ageDays != null && profile.sex != WhoSex.UNKNOWN) {
                standard.computePercentile(metric.indicator, profile.sex, ageDays.toInt(), ageDays / DAYS_PER_MONTH, standardValue)
            } else {
                null
            }
            Measurement(record, date, ageDays, toDisplay(metric, standardValue, unit), percentile)
        }
        val currentAgeMonths = profile.birthDate?.let { ChronoUnit.DAYS.between(it, profile.today) / DAYS_PER_MONTH }
        val maxAgeMonths = listOfNotNull(currentAgeMonths, measurements.mapNotNull { it.ageMonths }.maxOrNull()).maxOrNull()
        return GrowthMetricContent(
            chart = chart(context, metric, measurements, profile, maxAgeMonths, unit, unitLabel),
            rows = rows(context, measurements, profile, unitLabel),
            beyondWhoRange = (maxAgeMonths ?: 0.0) > WHO_MAX_MONTHS
        )
    }

    // ==================== 列表 ====================

    /** 新的在上；变化和上一次（时间更早的一次）比，按显示单位保留 1 位小数。 */
    private fun rows(context: Context, measurements: List<Measurement>, profile: Profile, unitLabel: String): List<GrowthRowUiModel> {
        val locale = context.resources.configuration.locales[0]
        val signed = DecimalFormat("+0.#;-0.#", DecimalFormatSymbols.getInstance(locale))
        return measurements.mapIndexed { index, measurement ->
            val previous = measurements.getOrNull(index - 1)
            val change = previous?.let {
                val diff = ((measurement.display - it.display) * 10).roundToInt() / 10.0
                if (diff == 0.0) context.getString(R.string.growth_change_none)
                else context.getString(CommonR.string.value_with_unit_format, signed.format(diff), unitLabel)
            }
            val percentile = measurement.percentile?.let { context.getString(R.string.growth_percentile_format, it) }
            val detail = listOfNotNull(change, percentile).takeIf { it.isNotEmpty() }
                ?.reduce { left, right -> context.getString(CommonR.string.dot_pair_format, left, right) }
            val dateText = RecordTimeText.day(context, measurement.record.time)
            val ageText = if (measurement.ageDays != null && profile.birthMillis != null) {
                BabyAgePolicy.age(profile.birthMillis, measurement.date, profile.zone).format(context)
            } else {
                null
            }
            val valueText = valueText(context, measurement.display, unitLabel)
            GrowthRowUiModel(
                recordId = measurement.record.eventId,
                dateText = dateText,
                ageText = ageText,
                valueText = valueText,
                detailText = detail,
                accessibilityText = listOfNotNull(dateText, ageText, valueText, detail)
                    .reduce { left, right -> context.getString(CommonR.string.accessibility_pair_format, left, right) }
            )
        }.asReversed()
    }

    // ==================== 图表 ====================

    private fun chart(
        context: Context,
        metric: GrowthMetric,
        measurements: List<Measurement>,
        profile: Profile,
        maxAgeMonths: Double?,
        unit: String,
        unitLabel: String
    ): GrowthChartUiModel? {
        val byAge = profile.birthDate != null
        val plotted = if (byAge) measurements.filter { it.ageDays != null } else measurements
        if (plotted.isEmpty() && !profile.hasStandard) return null

        // 横轴：有生日按月龄，从出生画到窗口末尾；没生日按日期，从第一次画到最后一次
        val xMin: Float
        val xMax: Float
        val xTicks: List<AxisTick>
        val locale = context.resources.configuration.locales[0]
        if (byAge) {
            val window = windowMonths(maxAgeMonths ?: 0.0)
            val step = when (window) {
                6 -> 1
                12 -> 2
                24 -> 6
                else -> 12
            }
            xMin = 0f
            xMax = window.toFloat()
            xTicks = (0..window step step).map { AxisTick(it.toFloat(), it.toString()) }
        } else {
            val first = plotted.first().date.toEpochDay()
            val last = plotted.last().date.toEpochDay()
            val pad = if (first == last) SINGLE_DATE_PAD_DAYS else 0L
            xMin = (first - pad).toFloat()
            xMax = (last + pad).toFloat()
            val tickDays = if (last - first >= MIDDLE_TICK_MIN_DAYS) listOf(first, (first + last) / 2, last)
                else listOf(first, last).distinct()
            xTicks = tickDays.map { AxisTick(it.toFloat(), StatisticsDateText.format(locale, LocalDate.ofEpochDay(it), "MMMd", profile.zone)) }
        }

        val bands = if (profile.hasStandard) bands(metric, profile.sex, min(xMax.toDouble(), WHO_MAX_MONTHS), unit) else null
        val points = plotted.map { measurement ->
            val x = if (byAge) (measurement.ageMonths ?: 0.0).toFloat() else measurement.date.toEpochDay().toFloat()
            val parts = listOfNotNull(
                RecordTimeText.day(context, measurement.record.time),
                valueText(context, measurement.display, unitLabel),
                measurement.percentile?.let { context.getString(R.string.growth_percentile_format, it) }
            )
            GrowthPointUiModel(
                recordId = measurement.record.eventId,
                x = x,
                y = measurement.display.toFloat(),
                description = parts.reduce { left, right -> context.getString(CommonR.string.dot_pair_format, left, right) }
            )
        }

        // 纵轴：包住百分位带和所有测量点，取 1 / 2 / 5 × 10ⁿ 的整齐步长
        val values = points.map { it.y } + (bands?.let { it.p3 + it.p97 } ?: emptyList())
        if (values.isEmpty()) return null
        var low = values.min().toDouble()
        var high = values.max().toDouble()
        val minSpan = max(MIN_Y_SPAN, high * MIN_Y_SPAN_RATIO)
        if (high - low < minSpan) {
            val center = (high + low) / 2
            low = center - minSpan / 2
            high = center + minSpan / 2
        }
        val step = niceStep((high - low) / Y_INTERVALS)
        val yMin = max(0.0, floor(low / step) * step)
        val yMax = ceil(high / step) * step
        val tickCount = ((yMax - yMin) / step).roundToInt()
        val yTicks = (0..tickCount).map { i ->
            val value = yMin + step * i
            val number = UnitConverter.formatDecimal(value)
            AxisTick(
                value.toFloat(),
                if (i == tickCount) context.getString(CommonR.string.value_with_unit_format, number, unitLabel) else number
            )
        }
        return GrowthChartUiModel(
            xMin = xMin,
            xMax = xMax,
            xTicks = xTicks,
            xTitle = if (byAge) context.getString(R.string.growth_axis_months) else null,
            yMin = yMin.toFloat(),
            yMax = yMax.toFloat(),
            yTicks = yTicks,
            bands = bands,
            points = points,
            accessibilityText = context.getString(R.string.growth_chart_accessibility_format,
                context.getString(nameRes(metric)), points.size)
        )
    }

    /**
     * 从出生到 [endMonths] 画 5 条百分位线；WHO 表只到 5 岁，之后不画带。
     *
     * 体重、头围的表按月给出，逐段线性插值会在 1、2 月处折出棱角；这里先取整月的值作节点，
     * 再用单调三次插值（Fritsch–Carlson）连成平滑曲线，不会冲出节点之间的范围。
     */
    private fun bands(metric: GrowthMetric, sex: WhoSex, endMonths: Double, unit: String): PercentileBands? {
        val lastKnot = floor(endMonths).toInt()
        if (lastKnot < 1) return null
        val knots = DoubleArray(lastKnot + 1) { it.toDouble() }
        val curves = Z_SCORES.map { z ->
            val values = DoubleArray(knots.size)
            for (i in knots.indices) {
                values[i] = standard.valueAt(metric.indicator, sex, knots[i], z) ?: return null
            }
            MonotoneCubic(knots, values)
        }
        val xs = ArrayList<Float>(BAND_SAMPLES + 1)
        val lines = List(Z_SCORES.size) { ArrayList<Float>(BAND_SAMPLES + 1) }
        for (i in 0..BAND_SAMPLES) {
            val age = lastKnot.toDouble() * i / BAND_SAMPLES
            xs += age.toFloat()
            curves.forEachIndexed { index, curve -> lines[index] += toDisplay(metric, curve.at(age), unit).toFloat() }
        }
        return PercentileBands(xs, lines[0], lines[1], lines[2], lines[3], lines[4])
    }

    /** 单调三次 Hermite 插值：节点之间平滑过渡，单调的数据插出来仍然单调。 */
    private class MonotoneCubic(private val xs: DoubleArray, private val ys: DoubleArray) {
        private val tangents = DoubleArray(xs.size)

        init {
            val n = xs.size
            val slopes = DoubleArray(n - 1) { (ys[it + 1] - ys[it]) / (xs[it + 1] - xs[it]) }
            tangents[0] = slopes[0]
            tangents[n - 1] = slopes[n - 2]
            for (i in 1 until n - 1) {
                tangents[i] = if (slopes[i - 1] * slopes[i] <= 0.0) 0.0 else (slopes[i - 1] + slopes[i]) / 2
            }
            for (i in 0 until n - 1) {
                if (slopes[i] == 0.0) {
                    tangents[i] = 0.0
                    tangents[i + 1] = 0.0
                    continue
                }
                val a = tangents[i] / slopes[i]
                val b = tangents[i + 1] / slopes[i]
                val norm = a * a + b * b
                if (norm > 9.0) {
                    val scale = 3.0 / sqrt(norm)
                    tangents[i] = scale * a * slopes[i]
                    tangents[i + 1] = scale * b * slopes[i]
                }
            }
        }

        /** 节点是从 0 开始的整月，所在区间直接取整得到。 */
        fun at(x: Double): Double {
            val k = (floor(x - xs[0]).toInt()).coerceIn(0, xs.size - 2)
            val h = xs[k + 1] - xs[k]
            val t = ((x - xs[k]) / h).coerceIn(0.0, 1.0)
            val t2 = t * t
            val t3 = t2 * t
            return (2 * t3 - 3 * t2 + 1) * ys[k] + (t3 - 2 * t2 + t) * h * tangents[k] +
                (-2 * t3 + 3 * t2) * ys[k + 1] + (t3 - t2) * h * tangents[k + 1]
        }
    }

    // ==================== 单位与格式 ====================

    private fun displayUnit(metric: GrowthMetric): String =
        if (metric == GrowthMetric.WEIGHT) UnitConfig.getWeightUnit() else UnitConfig.getHeightUnit()

    private fun unitLabelRes(metric: GrowthMetric): Int =
        if (metric == GrowthMetric.WEIGHT) UnitConfig.getWeightUnitLabelResId() else UnitConfig.getHeightUnitLabelResId()

    private fun nameRes(metric: GrowthMetric): Int = when (metric) {
        GrowthMetric.WEIGHT -> CommonR.string.event_growth_weight
        GrowthMetric.HEIGHT -> CommonR.string.event_growth_height
        GrowthMetric.HEAD -> CommonR.string.event_growth_head
    }

    /** 记录里可能是 g / lb / oz 或 mm / in，WHO 标准用 kg / cm。 */
    private fun toStandard(metric: GrowthMetric, data: GrowthData): Double =
        if (metric == GrowthMetric.WEIGHT) UnitConverter.weightToDisplay(data.value, data.unit, UnitConfig.WEIGHT_UNIT_KG)
        else UnitConverter.heightToDisplay(data.value, data.unit, UnitConfig.HEIGHT_UNIT_CM)

    private fun toDisplay(metric: GrowthMetric, standardValue: Double, unit: String): Double =
        if (metric == GrowthMetric.WEIGHT) UnitConverter.weightToDisplay(standardValue, UnitConfig.WEIGHT_UNIT_KG, unit)
        else UnitConverter.heightToDisplay(standardValue, UnitConfig.HEIGHT_UNIT_CM, unit)

    private fun valueText(context: Context, value: Double, unitLabel: String): String =
        context.getString(CommonR.string.value_with_unit_format, UnitConverter.formatDecimal(value), unitLabel)

    /** 包住 [maxAgeMonths] 的最小窗口；超过 5 岁按整年延长。 */
    private fun windowMonths(maxAgeMonths: Double): Int =
        WINDOWS.firstOrNull { maxAgeMonths <= it } ?: (ceil(maxAgeMonths / MONTHS_PER_YEAR).toInt() * MONTHS_PER_YEAR)

    private fun niceStep(raw: Double): Double {
        val magnitude = 10.0.pow(floor(log10(raw)))
        val normalized = raw / magnitude
        val nice = when {
            normalized <= 1.0 -> 1.0
            normalized <= 2.0 -> 2.0
            normalized <= 5.0 -> 5.0
            else -> 10.0
        }
        return nice * magnitude
    }

    private companion object {
        const val MONTHS_PER_YEAR = 12
        val WINDOWS = listOf(6, 12, 24, 60)
        /** P3、P15、P50、P85、P97 对应的 z 分数。 */
        val Z_SCORES = listOf(-1.880794, -1.036433, 0.0, 1.036433, 1.880794)
        const val BAND_SAMPLES = 120
        const val Y_INTERVALS = 5
        /** 只有一个测量点又没有百分位带时，纵轴至少留出数值的 20%（且不少于 1 个单位），点不贴边，刻度也不会过密。 */
        const val MIN_Y_SPAN = 1.0
        const val MIN_Y_SPAN_RATIO = 0.2
        const val SINGLE_DATE_PAD_DAYS = 7L
        const val MIDDLE_TICK_MIN_DAYS = 14L
    }
}
