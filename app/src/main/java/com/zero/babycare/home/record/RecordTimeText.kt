package com.zero.babycare.home.record

import android.content.Context
import android.text.format.DateFormat
import com.zero.common.R
import java.util.Calendar
import java.util.Date

/** 记录时间的界面文字：时间行「今天 16:54 ›」、一键面板的时间按钮、「开始于 02:59」共用。 */
internal object RecordTimeText {

    /** 「16:54」，按系统 12 / 24 小时制。 */
    fun clock(context: Context, time: Long): String = DateFormat.getTimeFormat(context).format(Date(time))

    /** 「今天 16:54」「昨天 23:10」「12月14日 09:00」；不是今年的再带上年份。 */
    fun dayTime(context: Context, time: Long, now: Long = System.currentTimeMillis()): String =
        context.getString(R.string.day_time_format, day(context, time, now), clock(context, time))

    /** 今天的只写「16:54」，别的日子写「昨天 23:10」：计时页的「开始于」和起止时间用它。 */
    fun short(context: Context, time: Long, now: Long = System.currentTimeMillis()): String =
        if (startOfDay(time) == startOfDay(now)) clock(context, time) else dayTime(context, time, now)

    /** 「今天」「昨天」「12月14日」「2025年12月14日」。 */
    fun day(context: Context, time: Long, now: Long = System.currentTimeMillis()): String {
        val today = startOfDay(now)
        val day = startOfDay(time)
        return when (day) {
            today -> context.getString(R.string.today)
            addDays(today, -1) -> context.getString(R.string.yesterday)
            else -> {
                val locale = context.resources.configuration.locales[0]
                val sameYear = Calendar.getInstance().apply { timeInMillis = time }.get(Calendar.YEAR) ==
                    Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.YEAR)
                DateFormat.format(DateFormat.getBestDateTimePattern(locale, if (sameYear) "MMMd" else "yMMMd"), time).toString()
            }
        }
    }

    private fun startOfDay(time: Long): Long = Calendar.getInstance().apply {
        timeInMillis = time
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun addDays(dayStart: Long, days: Int): Long = Calendar.getInstance().apply {
        timeInMillis = dayStart
        add(Calendar.DAY_OF_MONTH, days)
    }.timeInMillis
}
