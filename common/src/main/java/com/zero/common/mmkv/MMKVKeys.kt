package com.zero.common.mmkv

/**
 * 所有存储Key集中管理
 * 防止字符串硬编码 & 保证一致性
 */
object MMKVKeys {

    // --- 应用配置 ---
    // 主题色设置：不存在表示跟随宝宝性别，否则是 ThemeManager.ThemeColor 的 storeValue
    const val THEME_COLOR_SETTING = "theme_color_setting"
    // 上次解析出的主题色：Activity 创建时 Room 还没就绪，先按它上色
    const val THEME_COLOR_APPLIED = "theme_color_applied"
    const val LANGUAGE = "language"
    const val GUIDE_SHOWN = "guide_shown"
    const val SETTINGS_REMINDER_ENABLED = "settings_reminder_enabled"
    const val SETTINGS_FEEDING_UNIT = "settings_feeding_unit"
    const val SETTINGS_WEIGHT_UNIT = "settings_weight_unit"
    const val SETTINGS_HEIGHT_UNIT = "settings_height_unit"
    const val SETTINGS_BACKUP_DEDUP_MINUTES = "settings_backup_dedup_minutes"
    // 上次成功导出备份的时间（毫秒），设置页和备份页显示「上次导出」
    const val SETTINGS_BACKUP_LAST_EXPORT_AT = "settings_backup_last_export_at"
    // App 内深色设置：DarkModeSetting.Mode 的 storeValue，不存在表示跟随系统
    const val SETTINGS_DARK_MODE = "settings_dark_mode"
    // 深夜护眼调光：开关（默认开）与起止时刻（一天中的分钟数，默认 20:00–07:00）
    const val SETTINGS_NIGHT_DIMMING_ENABLED = "settings_night_dimming_enabled"
    const val SETTINGS_NIGHT_DIMMING_START = "settings_night_dimming_start"
    const val SETTINGS_NIGHT_DIMMING_END = "settings_night_dimming_end"
    // 锁屏实时计时（默认开）与「通知和小组件显示名字」（默认关）
    const val SETTINGS_LIVE_TIMER_ENABLED = "settings_live_timer_enabled"
    const val SETTINGS_SHOW_NAME_OUTSIDE = "settings_show_name_outside"
    // 用户划掉的计时通知（「宝宝ID/会话ID」逐行保存，会话结束后清掉），以及「两个宝宝同时计时」提示是否已提醒过
    const val TIMER_NOTIFICATION_DISMISSED = "timer_notification_dismissed"
    const val TIMER_MULTI_BABY_HINT_SHOWN = "timer_multi_baby_hint_shown"
    // 第一次保存喂奶计时后是否已提示过添加快速设置磁贴（只问一次）
    const val TILE_ADD_PROMPTED = "tile_add_prompted"
    // 统计页周视图作息图的横轴起点（0 / 6 / 20 点），只改显示
    const val STATISTICS_SCHEDULE_START_HOUR = "statistics_schedule_start_hour"
    const val SETTINGS_FEEDING_REMINDER_LAST_PREFIX = "settings_feeding_reminder_last_"
    const val SETTINGS_SLEEP_REMINDER_LAST_PREFIX = "settings_sleep_reminder_last_"
    const val SETTINGS_FEEDING_REMINDER_SOURCE_PREFIX = "settings_feeding_reminder_source_"
    const val SETTINGS_SLEEP_REMINDER_SOURCE_PREFIX = "settings_sleep_reminder_source_"

    // 只缓存当前宝宝的数据库 ID，姓名、生日和健康数据始终从 Room 读取。
    const val CURRENT_BABY_ID = "current_baby_id"
    // 仅供升级迁移读取，迁移完成即删除旧的完整宝宝缓存。
    const val LEGACY_BABY_INFO = "BABY_INFO"

    // --- 调试/环境 ---
    const val DEBUG_MODE = "debug_mode"
    const val API_ENV = "api_env"
}
