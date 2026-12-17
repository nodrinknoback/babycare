package com.zero.common.util

import android.content.Context
import com.zero.common.R

/**
 * 界面上的时长文字，首页、记录页、胶囊提示和通知共用一套格式，不再出现「0.74 分钟」。
 * 中文写成「12分08秒」「1小时25分」，英文由资源给出「12 min 8 s」「1h 25m」。
 */
object DurationText {

    /**
     * 精确到秒：「12分08秒」「1小时5分3秒」「45秒」。计时保存的胶囊提示、超时提示用它。
     * 末尾是整分、整点时省掉 0：「2小时」「1小时25分」「31分」，不写「2小时0分0秒」「31分00秒」（补记按分钟选时间，整分很常见）。
     */
    fun precise(context: Context, millis: Long): String {
        val totalSeconds = millis.coerceAtLeast(0L) / 1000L
        val hours = (totalSeconds / 3600).toInt()
        val minutes = ((totalSeconds % 3600) / 60).toInt()
        val seconds = (totalSeconds % 60).toInt()
        return when {
            hours > 0 && minutes == 0 && seconds == 0 -> context.getString(R.string.summary_duration_hours_compact, hours)
            hours > 0 && seconds == 0 -> context.getString(R.string.summary_duration_hours_minutes_compact, hours, minutes)
            hours > 0 -> context.getString(R.string.duration_hour_min_sec_format, hours, minutes, seconds)
            minutes > 0 && seconds == 0 -> context.getString(R.string.summary_duration_minutes_compact, minutes)
            minutes > 0 -> context.getString(R.string.duration_min_sec_format, minutes, seconds)
            else -> context.getString(R.string.duration_sec_format, seconds)
        }
    }

    /** 紧凑到分钟：「1小时25分」「42分」「0分」。列表副行、摘要用它。 */
    fun compactMinutes(context: Context, minutes: Long): String {
        val hours = minutes / 60
        val rest = minutes % 60
        return when {
            hours > 0 && rest > 0 -> context.getString(R.string.summary_duration_hours_minutes_compact, hours, rest)
            hours > 0 -> context.getString(R.string.summary_duration_hours_compact, hours)
            rest > 0 -> context.getString(R.string.summary_duration_minutes_compact, rest)
            else -> context.getString(R.string.summary_duration_zero_compact)
        }
    }

    /** 毫秒按分钟向下取整后的紧凑时长。 */
    fun compact(context: Context, millis: Long): String = compactMinutes(context, millis.coerceAtLeast(0L) / 60_000L)
}
