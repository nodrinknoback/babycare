package com.zero.babycare.statistics.mapper

import com.zero.babycare.home.record.event.EventCategory
import com.zero.babycare.home.record.event.EventSubtype
import com.zero.babycare.home.record.event.MedicineUnitText
import com.zero.babycare.statistics.model.TimelineEditTarget
import com.zero.babycare.statistics.model.TimelineUiItem
import com.zero.babydata.entity.CustomEventData
import com.zero.babydata.entity.DiaperData
import com.zero.babydata.entity.EventExtraData
import com.zero.babydata.entity.EventRecord
import com.zero.babydata.entity.EventType
import com.zero.babydata.entity.FeedingRecord
import com.zero.babydata.entity.FeedingType
import com.zero.babydata.entity.GrowthData
import com.zero.babydata.entity.MedicineData
import com.zero.babydata.entity.MilestoneData
import com.zero.babydata.entity.SleepRecord
import com.zero.babydata.entity.SymptomData
import com.zero.babydata.entity.TemperatureData
import com.zero.babydata.entity.VaccineData
import com.zero.babydata.domain.RecordDurationCalculator
import com.zero.common.util.UnitConfig
import com.zero.common.util.UnitConverter
import com.zero.components.widget.CategoryIconView
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.time.ZoneId
import java.time.Instant
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import com.zero.common.R as CommonR

/**
 * 时间轴 UI 映射器。业务文案、语义颜色和编辑目标在这里一次性准备好，
 * Adapter 只负责绑定 TimelineUiItem，避免列表层继续解析原始业务记录。
 */
class StatisticsTimelineMapper(
    private val strings: Strings,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val units: Units = UnitConfigUnits,
    /** 钟点格式跟随系统 12 / 24 小时制，和首页、记录页的时间一致；由调用方按当前语言给出。 */
    timePattern: String = "HH:mm",
    locale: Locale = Locale.getDefault()
) {

    interface Strings {
        fun get(resId: Int): String
        fun format(resId: Int, vararg args: Any): String
    }

    interface Units {
        fun feedingUnit(): String
        fun feedingUnitLabelResId(): Int
        fun weightUnit(): String
        fun weightUnitLabelResId(): Int
        fun heightUnit(): String
        fun heightUnitLabelResId(): Int
    }

    /**
     * 默认从应用设置读取单位；测试可注入固定单位，避免 JVM 单测初始化 Android 存储。
     */
    private object UnitConfigUnits : Units {
        override fun feedingUnit(): String = UnitConfig.getFeedingUnit()
        override fun feedingUnitLabelResId(): Int = UnitConfig.getFeedingUnitLabelResId()
        override fun weightUnit(): String = UnitConfig.getWeightUnit()
        override fun weightUnitLabelResId(): Int = UnitConfig.getWeightUnitLabelResId()
        override fun heightUnit(): String = UnitConfig.getHeightUnit()
        override fun heightUnitLabelResId(): Int = UnitConfig.getHeightUnitLabelResId()
    }

    private val timeFormat = SimpleDateFormat(timePattern, locale).apply {
        timeZone = TimeZone.getTimeZone(zone)
    }
    private val dateTimeFormat = SimpleDateFormat("MM-dd $timePattern", locale).apply {
        timeZone = TimeZone.getTimeZone(zone)
    }
    private val yearDateTimeFormat = SimpleDateFormat("yyyy-MM-dd $timePattern", locale).apply {
        timeZone = TimeZone.getTimeZone(zone)
    }
    private val decimalFormat = DecimalFormat("0.##", DecimalFormatSymbols.getInstance(locale))

    /** 跨日记录会在覆盖日重复可见，原起点必须带日期，不能让昨天的 22 点看成今天。 */
    private fun formatIntervalStart(start: Long, end: Long): String {
        if (start > 0L && end > start) {
            val firstDate = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
            val lastDate = Instant.ofEpochMilli(end - 1L).atZone(zone).toLocalDate()
            if (firstDate.year != lastDate.year) return yearDateTimeFormat.format(Date(start))
            if (firstDate != lastDate) return dateTimeFormat.format(Date(start))
        }
        return timeFormat.format(Date(start))
    }

    /** 标题用短名称（「母乳」「小便」「体温」），类别靠浅底圆形图标的颜色和图形表达，和首页、胶囊提示一致。 */
    fun mapFeeding(record: FeedingRecord): TimelineUiItem {
        val type = record.getFeedingTypeEnum()
        return TimelineUiItem(
            stableId = stableId("feeding", record.feedingId),
            timeText = formatIntervalStart(record.feedingStart, record.feedingEnd),
            titleText = strings.get(type.displayNameResId),
            detailText = buildFeedingDetail(record, type),
            noteText = record.note.takeIf { it.isNotBlank() },
            tone = CategoryIconView.Tone.FEEDING,
            glyphResId = feedingGlyph(type),
            editTarget = TimelineEditTarget.Feeding(record.feedingId)
        )
    }

    fun mapSleep(record: SleepRecord): TimelineUiItem {
        return TimelineUiItem(
            stableId = stableId("sleep", record.sleepId),
            timeText = formatIntervalStart(record.sleepStart, record.sleepEnd),
            titleText = strings.get(CommonR.string.sleeping),
            detailText = compactDuration(if (record.timerData == null) record.sleepDuration
                else RecordDurationCalculator.sleepDuration(record) ?: 0L, emptyWhenZero = true),
            noteText = record.note.takeIf { it.isNotBlank() },
            tone = CategoryIconView.Tone.SLEEP,
            glyphResId = CommonR.drawable.ic_sym_moon,
            editTarget = TimelineEditTarget.Sleep(record.sleepId)
        )
    }

    fun mapEvent(record: EventRecord): TimelineUiItem {
        val subtype = EventSubtype.fromType(record.type)
        return TimelineUiItem(
            stableId = stableId("event", record.eventId),
            timeText = formatIntervalStart(record.time, record.endTime),
            titleText = strings.get(subtype?.nameResId ?: CommonR.string.event_category_other),
            detailText = buildEventDetail(record),
            noteText = record.note.takeIf { it.isNotBlank() },
            tone = subtype?.category?.tone ?: EventCategory.OTHER.tone,
            glyphResId = subtype?.glyphResId ?: CommonR.drawable.ic_sym_pencil,
            editTarget = TimelineEditTarget.Event(record.eventId, record.type)
        )
    }

    private fun stableId(prefix: String, recordId: Int): Long {
        return "$prefix-$recordId".hashCode().toLong()
    }

    /** DESIGN.md「图标」表：母乳、混合自绘，配方奶 bottle-baby，辅食 soup，其他 milk。 */
    private fun feedingGlyph(type: FeedingType): Int = when (type) {
        FeedingType.BREAST -> CommonR.drawable.ic_sym_breastfeeding
        FeedingType.FORMULA -> CommonR.drawable.ic_sym_bottle_baby
        FeedingType.MIXED -> CommonR.drawable.ic_sym_feeding_mixed
        FeedingType.SOLID_FOOD -> CommonR.drawable.ic_sym_soup
        FeedingType.OTHER -> CommonR.drawable.ic_sym_milk
    }

    /** 和 DurationText.compact 同一格式（「1小时25分」「42分」）；单测注入的 [strings] 也能用。 */
    private fun compactDuration(millis: Long, emptyWhenZero: Boolean = false): String {
        val minutes = TimeUnit.MILLISECONDS.toMinutes(millis.coerceAtLeast(0L))
        val hours = minutes / 60
        val rest = minutes % 60
        return when {
            hours > 0 && rest > 0 -> strings.format(CommonR.string.summary_duration_hours_minutes_compact, hours, rest)
            hours > 0 -> strings.format(CommonR.string.summary_duration_hours_compact, hours)
            rest > 0 -> strings.format(CommonR.string.summary_duration_minutes_compact, rest)
            emptyWhenZero -> ""
            else -> strings.get(CommonR.string.summary_duration_zero_compact)
        }
    }

    private fun buildFeedingDetail(record: FeedingRecord, type: FeedingType): String {
        val parts = mutableListOf<String>()
        val separator = strings.get(CommonR.string.list_separator_dot)
        val duration = if (record.timerData == null) record.feedingDuration
            else RecordDurationCalculator.feedingDuration(record) ?: 0L

        when (type) {
            FeedingType.BREAST -> {
                // 「20分 · 左侧 12分 · 右侧 8分」：先写合计，再写两侧
                compactDuration(duration, emptyWhenZero = true).takeIf { it.isNotEmpty() }?.let(parts::add)
                listOf(
                    CommonR.string.left_breast to record.feedingDurationBreastLeft,
                    CommonR.string.right_breast to record.feedingDurationBreastRight
                ).forEach { (label, millis) ->
                    compactDuration(millis, emptyWhenZero = true).takeIf { it.isNotEmpty() }?.let {
                        parts.add(strings.format(CommonR.string.record_label_detail_format, strings.get(label), it))
                    }
                }
            }
            FeedingType.FORMULA, FeedingType.MIXED -> {
                record.feedingAmount?.let { amount ->
                    if (amount > 0) {
                        val unitValue = units.feedingUnit()
                        val unitLabel = strings.get(units.feedingUnitLabelResId())
                        val displayValue = UnitConverter.feedingToDisplay(amount, unitValue)
                        val displayText = UnitConverter.formatFeedingAmount(displayValue, unitValue)
                        parts.add(strings.format(CommonR.string.value_with_unit_format, displayText, unitLabel))
                    }
                }
                compactDuration(duration, emptyWhenZero = true).takeIf { it.isNotEmpty() }?.let(parts::add)
            }
            FeedingType.SOLID_FOOD -> {
                record.foodName?.let { if (it.isNotBlank()) parts.add(it) }
                record.feedingAmount?.let { amount ->
                    if (amount > 0) {
                        val unit = strings.get(CommonR.string.unit_g_abbr)
                        parts.add(strings.format(CommonR.string.value_with_unit_format, amount.toString(), unit))
                    }
                }
            }
            FeedingType.OTHER -> {
                record.foodName?.let { if (it.isNotBlank()) parts.add(it) }
                compactDuration(duration, emptyWhenZero = true).takeIf { it.isNotEmpty() }?.let(parts::add)
            }
        }

        return parts.joinToString(separator)
    }

    private fun buildEventDetail(event: EventRecord): String {
        val parts = mutableListOf<String>()
        val separator = strings.get(CommonR.string.list_separator_dot)
        val extraData = EventExtraData.parse(event.type, event.extraData)

        when (extraData) {
            is TemperatureData -> {
                val valueText = formatDecimal(extraData.value)
                val unit = strings.get(CommonR.string.temperature_unit)
                parts.add(valueText + unit)
                mapTemperatureLocation(extraData.location)?.let { parts.add(it) }
            }
            is GrowthData -> {
                val targetUnit = when (event.type) {
                    EventType.GROWTH_WEIGHT -> units.weightUnit()
                    EventType.GROWTH_HEIGHT, EventType.GROWTH_HEAD -> units.heightUnit()
                    else -> units.heightUnit()
                }
                val targetUnitLabel = when (event.type) {
                    EventType.GROWTH_WEIGHT -> strings.get(units.weightUnitLabelResId())
                    EventType.GROWTH_HEIGHT, EventType.GROWTH_HEAD -> {
                        strings.get(units.heightUnitLabelResId())
                    }
                    else -> ""
                }
                val displayValue = when (event.type) {
                    EventType.GROWTH_WEIGHT -> {
                        UnitConverter.weightToDisplay(extraData.value, extraData.unit, targetUnit)
                    }
                    EventType.GROWTH_HEIGHT, EventType.GROWTH_HEAD -> {
                        UnitConverter.heightToDisplay(extraData.value, extraData.unit, targetUnit)
                    }
                    else -> extraData.value
                }
                if (targetUnitLabel.isNotBlank()) {
                    parts.add(strings.format(CommonR.string.value_with_unit_format,
                        UnitConverter.formatDecimal(displayValue), targetUnitLabel))
                } else {
                    parts.add(UnitConverter.formatDecimal(displayValue))
                }
            }
            is DiaperData -> {
                mapStoolColor(extraData.color)?.let { parts.add(it) }
                mapStoolConsistency(extraData.consistency)?.let { parts.add(it) }
                val urineAmountValue = mapUrineAmount(extraData.urineAmount)
                    ?: if (extraData.abnormal) {
                        strings.get(CommonR.string.urine_amount_much)
                    } else {
                        null
                    }
                urineAmountValue?.let { value ->
                    val urineAmountLabel = strings.get(CommonR.string.urine_amount)
                    parts.add(strings.format(CommonR.string.event_label_value_format, urineAmountLabel, value))
                }
            }
            is MedicineData -> {
                if (extraData.name.isNotBlank()) {
                    parts.add(extraData.name)
                }
                buildDosageText(extraData)?.let { parts.add(it) }
            }
            is SymptomData -> {
                extraData.description?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
            }
            is VaccineData -> {
                if (extraData.name.isNotBlank()) {
                    parts.add(extraData.name)
                }
                extraData.dose?.takeIf { it > 0 }?.let { dose ->
                    parts.add(strings.format(CommonR.string.vaccine_dose_format, dose))
                }
                extraData.site?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
                extraData.clinic?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
                extraData.batchNumber?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
            }
            is MilestoneData -> {
                extraData.name?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
                extraData.description?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
            }
            is CustomEventData -> {
                extraData.name?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
                extraData.description?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
            }
            else -> Unit
        }

        if (EventType.hasDuration(event.type)) {
            // 活动暂停与睡眠夜醒使用同一片段规则，不能用首尾跨度代替有效时长。
            compactDuration(RecordDurationCalculator.eventDuration(event) ?: 0L, emptyWhenZero = true)
                .takeIf { it.isNotEmpty() }?.let(parts::add)
        }

        return parts.joinToString(separator)
    }

    private fun formatDecimal(value: Double): String {
        return decimalFormat.format(value)
    }

    private fun mapStoolColor(color: String?): String? {
        return when (color) {
            DiaperData.COLOR_YELLOW -> strings.get(CommonR.string.stool_color_yellow)
            DiaperData.COLOR_GREEN -> strings.get(CommonR.string.stool_color_green)
            DiaperData.COLOR_BROWN -> strings.get(CommonR.string.stool_color_brown)
            DiaperData.COLOR_BLACK -> strings.get(CommonR.string.stool_color_black)
            DiaperData.COLOR_RED -> strings.get(CommonR.string.stool_color_red)
            else -> null
        }
    }

    private fun mapStoolConsistency(consistency: String?): String? {
        return when (consistency) {
            DiaperData.CONSISTENCY_WATERY,
            DiaperData.CONSISTENCY_LOOSE -> strings.get(CommonR.string.stool_consistency_watery)
            DiaperData.CONSISTENCY_NORMAL -> strings.get(CommonR.string.stool_consistency_soft)
            DiaperData.CONSISTENCY_HARD -> strings.get(CommonR.string.stool_consistency_hard)
            else -> null
        }
    }

    private fun mapUrineAmount(amount: String?): String? {
        return when (amount) {
            DiaperData.URINE_AMOUNT_LITTLE -> strings.get(CommonR.string.urine_amount_little)
            DiaperData.URINE_AMOUNT_NORMAL -> strings.get(CommonR.string.urine_amount_normal)
            DiaperData.URINE_AMOUNT_MUCH -> strings.get(CommonR.string.urine_amount_much)
            else -> null
        }
    }

    private fun mapTemperatureLocation(location: String?): String? {
        return when (location) {
            TemperatureData.LOCATION_EAR -> strings.get(CommonR.string.temperature_location_ear)
            TemperatureData.LOCATION_FOREHEAD -> strings.get(CommonR.string.temperature_location_forehead)
            TemperatureData.LOCATION_ARMPIT -> strings.get(CommonR.string.temperature_location_armpit)
            TemperatureData.LOCATION_ORAL -> strings.get(CommonR.string.temperature_location_oral)
            TemperatureData.LOCATION_RECTAL -> strings.get(CommonR.string.temperature_location_rectal)
            else -> null
        }
    }

    private fun buildDosageText(extraData: MedicineData): String? {
        val dosage = extraData.dosage?.trim().orEmpty()
        if (dosage.isBlank()) {
            return null
        }
        val unit = MedicineUnitText.label(extraData.unit, strings::get)?.trim().orEmpty()
        return if (unit.isBlank()) {
            dosage
        } else {
            strings.format(CommonR.string.statistics_value_with_unit_format, dosage, unit)
        }
    }
}
