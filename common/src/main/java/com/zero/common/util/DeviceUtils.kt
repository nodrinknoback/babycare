package com.zero.common.util

import android.content.Context
import android.content.res.Configuration

/**
 * 当前窗口适配工具。窗口宽度而非物理设备类型决定布局，确保分屏、折叠展开和横竖屏
 * 都能按实际可用空间重排。
*/
object DeviceUtils {
    enum class WindowWidthSizeClass {
        COMPACT,
        MEDIUM,
        EXPANDED
    }

    fun getWindowWidthInDp(context: Context): Int {
        val configurationWidth = context.resources.configuration.screenWidthDp
        if (configurationWidth != Configuration.SCREEN_WIDTH_DP_UNDEFINED && configurationWidth > 0) {
            return configurationWidth
        }
        val metrics = context.resources.displayMetrics
        return (metrics.widthPixels / metrics.density).toInt().coerceAtLeast(1)
    }

    fun getWindowWidthSizeClass(context: Context): WindowWidthSizeClass =
        when (getWindowWidthInDp(context)) {
            in 0 until 600 -> WindowWidthSizeClass.COMPACT
            in 600 until 840 -> WindowWidthSizeClass.MEDIUM
            else -> WindowWidthSizeClass.EXPANDED
        }
}
