package com.zero.common.ext

import android.os.SystemClock
import android.view.View
import com.zero.common.R

/** 一键尿布、开始 / 结束计时、保存这类写库按钮的防连点间隔。 */
const val GUARDED_CLICK_INTERVAL_MS = 500L

/**
 * 防连点点击：同一个按钮 [intervalMs] 内只响应第一次，半夜迷糊双击不会写出两条记录。
 * 时间戳记在 View 的 tag 上，重新设置监听不会清掉，列表复用的按钮按各自的 View 计时。
 * 写库期间的「提交中」锁由调用方的 ViewModel 负责，这里只挡住手指的连点。
 */
fun View.setOnGuardedClickListener(intervalMs: Long = GUARDED_CLICK_INTERVAL_MS, action: (View) -> Unit) {
    setOnClickListener { view ->
        val now = SystemClock.elapsedRealtime()
        val last = view.getTag(R.id.tag_guarded_click_time) as? Long
        if (last != null && now - last < intervalMs) return@setOnClickListener
        view.setTag(R.id.tag_guarded_click_time, now)
        action(view)
    }
}
