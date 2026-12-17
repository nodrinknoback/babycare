package com.zero.components.touch

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.widget.HorizontalScrollView

/**
 * 接好方向锁的横滑容器，用来包一行放不下的 chip（喂养方式、辅食大类、快捷时间）。
 *
 * 嵌在纵向页面或底部面板里时：斜着横滑也归 chip 行，明确竖滑交给外层滚动；
 * 判成纵向后本容器不再开始横向拖动，避免和外层同时滚动。默认不显示滚动条、关闭边缘回弹。
 */
class DirectionLockHorizontalScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : HorizontalScrollView(context, attrs, defStyleAttr) {

    private val directionLock = HorizontalNestedScrollTouchDelegate.DirectionLock(this)

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        clipToPadding = false
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        directionLock.onTouchEvent(event)
        return super.dispatchTouchEvent(event)
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (directionLock.isVerticalLocked) return false
        return super.onInterceptTouchEvent(event)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        // 已判成纵向时吞掉移动事件、不开始横向拖动，等外层滚动容器拦截后收到 CANCEL。
        if (directionLock.isVerticalLocked && event.actionMasked == MotionEvent.ACTION_MOVE) return true
        return super.onTouchEvent(event)
    }
}
