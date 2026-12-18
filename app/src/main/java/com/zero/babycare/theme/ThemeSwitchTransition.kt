package com.zero.babycare.theme

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.ViewGroup
import android.widget.ImageView
import androidx.core.view.doOnLayout
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.activity.ComponentActivity
import com.zero.components.motion.BabyCareMotion

/**
 * 换主题色要重建 Activity：重建前把当前窗口画成位图，新 Activity 第一帧盖上它，再 200ms 淡出，代替整屏闪一下。
 *
 * - 位图只放在进程内一次性的静态引用里，不进 Bundle（几 MB 的位图会让保存状态的事务失败）。
 * - recreate() 时旧 Activity 的 onDestroy 先于新 Activity 的 onCreate，所以由新 Activity 取走并清空引用，
 *   淡出结束、取消或它自己 onDestroy 时回收；旧 Activity 截完图就不再碰它。
 * - 重建前后窗口宽高变了（旋转、分屏）或系统关闭了动画时直接切换，不盖截图。
 * - 调用方负责先收起抽屉再重建，截图里不会有半开的抽屉。
 */
object ThemeSwitchTransition {

    private class Snapshot(val bitmap: Bitmap, val width: Int, val height: Int, val capturedAt: Long)

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pending: Snapshot? = null
    private val expirePending = Runnable {
        pending?.bitmap?.recycle()
        pending = null
    }

    /** 截图后重建。截图失败（如内存不足）只是没有淡出，不影响换主题。 */
    fun recreateWithFade(activity: Activity) {
        captureForRecreate(activity)
        activity.recreate()
    }

    /**
     * 只截图，重建由系统发起（如切换深色模式后的配置变化）。调用方要确定接下来确实会重建；
     * 截图超过 [PENDING_TIMEOUT_MS] 没被取走就自动回收，避免内存常驻或在之后旋转时误盖旧画面。
     */
    fun captureForRecreate(activity: Activity) {
        mainHandler.removeCallbacks(expirePending)
        pending?.bitmap?.recycle()
        pending = if (BabyCareMotion.areAnimationsEnabled(activity)) capture(activity) else null
        if (pending != null) mainHandler.postDelayed(expirePending, PENDING_TIMEOUT_MS)
    }

    /** 新 Activity 在 setContentView 之后调用：有待用的截图就盖上并淡出。 */
    fun playIfPending(activity: ComponentActivity) {
        mainHandler.removeCallbacks(expirePending)
        val snapshot = pending ?: return
        pending = null
        if (SystemClock.uptimeMillis() - snapshot.capturedAt > PENDING_TIMEOUT_MS) {
            snapshot.bitmap.recycle()
            return
        }
        cover(activity, snapshot)
    }

    /**
     * 同一个 Activity 里整屏换内容（首次启动换根页面）：先截图，[swap] 换完页面后盖上截图再淡出，
     * 不会出现旧页面滑走、新页面突然出现的跳变。系统关闭动画时直接换。
     */
    fun crossfade(activity: ComponentActivity, swap: () -> Unit) {
        val snapshot = if (BabyCareMotion.areAnimationsEnabled(activity)) capture(activity) else null
        swap()
        snapshot?.let { cover(activity, it) }
    }

    private fun cover(activity: ComponentActivity, snapshot: Snapshot) {
        val decor = activity.window.decorView as ViewGroup
        val cover = ImageView(activity).apply {
            setImageBitmap(snapshot.bitmap)
            scaleType = ImageView.ScaleType.FIT_XY
            importantForAccessibility = ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        decor.addView(cover, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        var released = false
        lateinit var observer: DefaultLifecycleObserver
        val release = {
            if (!released) {
                released = true
                activity.lifecycle.removeObserver(observer)
                cover.animate().setListener(null).cancel()
                decor.removeView(cover)
                cover.setImageDrawable(null)
                snapshot.bitmap.recycle()
            }
        }
        observer = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) = release()
        }
        activity.lifecycle.addObserver(observer)
        decor.doOnLayout {
            if (released) return@doOnLayout
            if (decor.width != snapshot.width || decor.height != snapshot.height) {
                release()
            } else {
                cover.animate()
                    .alpha(0f)
                    .setDuration(FADE_DURATION_MS)
                    .setListener(object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) = release()
                        override fun onAnimationCancel(animation: Animator) = release()
                    })
                    .start()
            }
        }
    }

    private fun capture(activity: Activity): Snapshot? {
        val decor = activity.window.decorView
        if (decor.width <= 0 || decor.height <= 0) return null
        return try {
            val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
            decor.draw(Canvas(bitmap))
            Snapshot(bitmap, decor.width, decor.height, SystemClock.uptimeMillis())
        } catch (_: Throwable) {
            null
        }
    }

    private const val FADE_DURATION_MS = 200L
    private const val PENDING_TIMEOUT_MS = 2_000L
}
