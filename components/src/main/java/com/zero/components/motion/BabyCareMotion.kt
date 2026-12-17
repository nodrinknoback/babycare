package com.zero.components.motion

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce

/**
 * 统一的弹簧预设与按下反馈（方案「设计规范 · 动效」）。
 *
 * 参数参照 iOS 预设换算：刚度 = (2π ÷ 时长)²，阻尼比 = 1 − 回弹。
 * 系统「移除动画」打开时一律直接跳到终值，见 [areAnimationsEnabled]。
 */
object BabyCareMotion {

    /** 弹簧预设：刚度与阻尼比。 */
    enum class Spring(val stiffness: Float, val dampingRatio: Float) {
        /** 页面切换、面板升起：0.5 秒，无回弹。 */
        SMOOTH(158f, 1.0f),
        /** 分段滑块、开关：0.5 秒，小回弹。 */
        SNAPPY(158f, 0.85f),
        /** 按下缩小与松开回弹：0.3 秒，小回弹。 */
        QUICK(439f, 0.85f),
        /** 保存成功的对勾、里程碑：0.5 秒，较大回弹。 */
        BOUNCY(158f, 0.7f)
    }

    /** 按下时缩到的比例。 */
    const val PRESSED_SCALE = 0.97f

    /**
     * 系统动画是否开启。API 26 起直接问 ValueAnimator；更早的版本读动画时长缩放是否为 0。
     */
    fun areAnimationsEnabled(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) return ValueAnimator.areAnimatorsEnabled()
        val scale = Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        )
        return scale != 0f
    }

    /**
     * 用预设弹簧把 [property] 动画到 [target]；动画关闭时直接设值。
     * 返回的动画可用来在视图销毁时 cancel，动画关闭时返回 null。
     */
    fun <T : View> animate(
        view: T,
        property: FloatPropertyCompat<in T>,
        target: Float,
        spring: Spring,
        startVelocity: Float = 0f
    ): SpringAnimation? {
        if (!areAnimationsEnabled(view.context)) {
            property.setValue(view, target)
            return null
        }
        return SpringAnimation(view, property, target).apply {
            this.spring.stiffness = spring.stiffness
            this.spring.dampingRatio = spring.dampingRatio
            setStartVelocity(startVelocity)
            start()
        }
    }

    /** 自定义数值动画（例如自绘控件里的滑块位置），回调里自行 invalidate。 */
    fun springValue(
        context: Context,
        from: Float,
        to: Float,
        spring: Spring,
        onUpdate: (Float) -> Unit
    ): SpringAnimation? {
        if (!areAnimationsEnabled(context) || from == to) {
            onUpdate(to)
            return null
        }
        val holder = FloatHolder(from)
        return SpringAnimation(holder, FloatHolder.VALUE, to).apply {
            this.spring.stiffness = spring.stiffness
            this.spring.dampingRatio = spring.dampingRatio
            addUpdateListener { _, value, _ -> onUpdate(value) }
            start()
        }
    }

    /**
     * 给可点的卡片、按钮加按下反馈：按下缩到 0.97，松开用 quick 弹簧回弹。
     * 只旁听触摸，不消费事件，点击和长按照常工作。
     */
    @SuppressLint("ClickableViewAccessibility")
    fun attachPressFeedback(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> if (v.isEnabled) scaleTo(v, PRESSED_SCALE)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> scaleTo(v, 1f)
            }
            false
        }
    }

    private fun scaleTo(view: View, scale: Float) {
        animate(view, DynamicAnimation.SCALE_X, scale, Spring.QUICK)
        animate(view, DynamicAnimation.SCALE_Y, scale, Spring.QUICK)
    }

    /** SpringAnimation 需要一个对象承载数值，自绘控件用它驱动任意 float。 */
    private class FloatHolder(var value: Float) {
        companion object {
            val VALUE = object : FloatPropertyCompat<FloatHolder>("value") {
                override fun getValue(holder: FloatHolder): Float = holder.value
                override fun setValue(holder: FloatHolder, value: Float) {
                    holder.value = value
                }
            }
        }
    }
}
