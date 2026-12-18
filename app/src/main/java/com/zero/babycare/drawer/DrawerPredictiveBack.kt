package com.zero.babycare.drawer

import android.app.Activity
import android.view.View
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import com.zero.components.motion.BabyCareMotion

/**
 * 抽屉打开时让系统返回手势跟手（API 34+）。
 *
 * drawerlayout 1.2.0 在抽屉打开后自己注册一个 OVERLAY 优先级的返回回调，但只在松手时关闭、没有进度。
 * 这里在它之后注册同为 OVERLAY 的 [OnBackAnimationCallback]（同一优先级后注册的先收到）：
 * 手势进行中把抽屉往回推一段，松手后从这个位置接着关闭，取消则弹回。抽屉关闭后注销，平移归零。
 * 必须在抽屉完全打开后再 [register]（由调用方 post 到 onDrawerOpened 之后），否则会排在 drawerlayout 之前。
 */
@RequiresApi(34)
internal class DrawerPredictiveBack(
    private val activity: Activity,
    private val drawerLayout: DrawerLayout,
    private val drawer: View
) {
    private val interpolator = FastOutSlowInInterpolator()
    private var registered = false

    private val callback = object : OnBackAnimationCallback {
        override fun onBackProgressed(backEvent: BackEvent) {
            drawer.animate().cancel()
            drawer.translationX = closingDirection() * drawer.width * MAX_SHIFT_FRACTION * interpolator.getInterpolation(backEvent.progress)
        }

        override fun onBackCancelled() {
            drawer.animate().translationX(0f).setDuration(CANCEL_DURATION_MS).start()
        }

        override fun onBackInvoked() {
            // 平移保留到关闭结束（onDrawerClosed 里归零），关闭动画从手指松开的位置接着走，不回跳。
            drawerLayout.closeDrawer(GravityCompat.START)
        }
    }

    fun register() {
        if (registered || !BabyCareMotion.areAnimationsEnabled(activity)) return
        activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
        registered = true
    }

    /** 抽屉重新停稳在打开态时复位残留平移，避免预测返回中途拉回抽屉后偏移卡死。 */
    fun resetTranslation() {
        drawer.animate().cancel()
        drawer.translationX = 0f
    }

    /** 抽屉关闭后调用：注销回调并把平移归零。 */
    fun unregister() {
        if (registered) {
            activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback)
            registered = false
        }
        resetTranslation()
    }

    /** 抽屉收起的方向：从左侧滑出时往左（RTL 下从右侧滑出，往右）。 */
    private fun closingDirection(): Float =
        if (drawer.layoutDirection == View.LAYOUT_DIRECTION_RTL) 1f else -1f

    private companion object {
        /** 手势拉满时抽屉被推回的比例 */
        const val MAX_SHIFT_FRACTION = 0.2f
        const val CANCEL_DURATION_MS = 200L
    }
}
