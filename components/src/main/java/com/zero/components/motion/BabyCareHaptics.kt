package com.zero.components.motion

import android.view.View
import androidx.core.view.HapticFeedbackConstantsCompat
import androidx.core.view.ViewCompat

/**
 * 触感反馈：每种触感只用于表里的时机（方案「设计规范 · 触感」）。
 *
 * 走 ViewCompat + HapticFeedbackConstantsCompat，低版本由 core 换成可用的常量；不需要 VIBRATE 权限，遵守系统触感开关。
 */
object BabyCareHaptics {

    enum class Moment(val constant: Int) {
        /** 开始计时、保存成功。 */
        CONFIRM(HapticFeedbackConstantsCompat.CONFIRM),
        /** 撤销、删除、校验失败。 */
        REJECT(HapticFeedbackConstantsCompat.REJECT),
        /** 换侧、分段切换。 */
        SEGMENT_TICK(HapticFeedbackConstantsCompat.SEGMENT_TICK),
        /** 开关打开。 */
        TOGGLE_ON(HapticFeedbackConstantsCompat.TOGGLE_ON),
        /** 开关关闭。 */
        TOGGLE_OFF(HapticFeedbackConstantsCompat.TOGGLE_OFF),
        /** 滚轮每经过一格。 */
        CLOCK_TICK(HapticFeedbackConstantsCompat.CLOCK_TICK),
        /** 长按出菜单。 */
        LONG_PRESS(HapticFeedbackConstantsCompat.LONG_PRESS)
    }

    fun perform(view: View, moment: Moment) {
        ViewCompat.performHapticFeedback(view, moment.constant)
    }
}
