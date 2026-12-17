package com.zero.common.util

import android.util.Log

/** 只记录故障类别，不记录宝宝身份、表单内容、异常消息或备份路径。 */
object FailureLog {
    private const val TAG = "BabyCareFailure"
    const val LIFECYCLE = "lifecycle"
    const val RECORD_LOAD = "record_load"
    const val BABY_LOAD = "baby_load"
    const val RECORD_REFRESH = "record_refresh"
    /** 首页、通知等不经记录页的一键计时命令 */
    const val QUICK_TIMER = "quick_timer"
    /** 胶囊提示里的「撤销」「继续计时」 */
    const val RECORD_UNDO = "record_undo"
    /** 首页一键尿布、配方奶面板等不经记录页的新增 */
    const val QUICK_RECORD = "quick_record"
    /** 计时通知的投影、按钮写库与开机补发 */
    const val TIMER_NOTIFICATION = "timer_notification"
    /** 桌面小组件、快速设置磁贴和快捷方式 */
    const val OUTSIDE_SURFACE = "outside_surface"
    /** 提醒通知的按钮（稍后再提醒、开始睡觉） */
    const val REMINDER_ACTION = "reminder_action"

    @Volatile var enabled: Boolean = true

    // 在求值前统一拦截，关闭诊断时调用方不会组装任何日志内容。
    fun warning(stage: String, message: () -> String) {
        if (enabled) Log.w(TAG, "$stage: ${message()}")
    }
}
