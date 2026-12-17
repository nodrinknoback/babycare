package com.zero.common.theme

import com.zero.common.mmkv.MMKVKeys
import com.zero.common.mmkv.MMKVStore

/**
 * 深夜护眼调光：默认开启，20:00–07:00。只作用于计时页（降亮度、暖色滤镜、放大按钮，浅色模式下计时页换深色）。
 *
 * 时刻按「一天中的分钟数」保存；时段跨午夜按跨天算，起止相同视为全天。
 */
object NightDimmingSetting {

    const val DEFAULT_START_MINUTES = 20 * 60
    const val DEFAULT_END_MINUTES = 7 * 60
    private const val MINUTES_PER_DAY = 24 * 60

    /** 设置面板里的 3 个预设：20:00–07:00、21:00–06:00、全天。 */
    val PRESETS: List<Pair<Int, Int>> = listOf(
        DEFAULT_START_MINUTES to DEFAULT_END_MINUTES,
        21 * 60 to 6 * 60,
        0 to 0
    )

    fun isEnabled(): Boolean = MMKVStore.getBoolean(MMKVKeys.SETTINGS_NIGHT_DIMMING_ENABLED, true)

    fun setEnabled(enabled: Boolean) {
        MMKVStore.put(MMKVKeys.SETTINGS_NIGHT_DIMMING_ENABLED, enabled)
    }

    fun startMinutes(): Int = normalize(MMKVStore.getInt(MMKVKeys.SETTINGS_NIGHT_DIMMING_START, DEFAULT_START_MINUTES))

    fun endMinutes(): Int = normalize(MMKVStore.getInt(MMKVKeys.SETTINGS_NIGHT_DIMMING_END, DEFAULT_END_MINUTES))

    fun setPeriod(startMinutes: Int, endMinutes: Int) {
        MMKVStore.put(MMKVKeys.SETTINGS_NIGHT_DIMMING_START, normalize(startMinutes))
        MMKVStore.put(MMKVKeys.SETTINGS_NIGHT_DIMMING_END, normalize(endMinutes))
    }

    fun isAllDay(startMinutes: Int = startMinutes(), endMinutes: Int = endMinutes()): Boolean = startMinutes == endMinutes

    /** [minuteOfDay] 是否落在调光时段内（开关关闭时始终为假）。 */
    fun isActiveAt(minuteOfDay: Int): Boolean {
        if (!isEnabled()) return false
        val start = startMinutes()
        val end = endMinutes()
        val minute = normalize(minuteOfDay)
        return when {
            start == end -> true
            start < end -> minute in start until end
            else -> minute >= start || minute < end
        }
    }

    private fun normalize(minutes: Int): Int = ((minutes % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY
}
