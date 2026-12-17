package com.zero.babycare.statistics.mapper

import android.icu.text.SimpleDateFormat
import android.icu.util.TimeZone
import android.text.format.DateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/**
 * 统计页的日期文字：按语言取最合适的格式（「12月15日周二」「Tue」「December 2026」）。
 *
 * 用 ICU 格式化而不是 java.time：java.time 在 Android 上没有独立形式（LLLL、ccc）的文字数据，
 * 英文月份、中文星期会被印成数字。
 */
internal object StatisticsDateText {

    fun format(locale: Locale, date: LocalDate, skeleton: String, zone: ZoneId = ZoneId.systemDefault()): String {
        val formatter = SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
        formatter.timeZone = TimeZone.getTimeZone(zone.id)
        // 取当天中午，夏令时切换的日子也不会落到前一天
        return formatter.format(Date(date.atTime(NOON, 0).atZone(zone).toInstant().toEpochMilli()))
    }

    private const val NOON = 12
}
