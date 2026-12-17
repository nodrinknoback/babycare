package com.zero.babycare.navigation

/**
 * 页面自己处理系统返回。
 *
 * 系统在返回手势开始前就要决定由谁处理：[interceptsSystemBack] 为 false 时交给页面栈弹出，
 * 预测返回动画才能跟手；只有需要先确认（如有未保存的修改）时才返回 true。
 */
interface BackPressHandler {
    /** 此刻是否要自己处理返回。默认拦截，兼容只实现了 [onSystemBackPressed] 的旧页面。 */
    fun interceptsSystemBack(): Boolean = true

    /** 返回 true 表示已处理。 */
    fun onSystemBackPressed(): Boolean
}
