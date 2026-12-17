package com.zero.components.motion

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.view.View
import android.view.ViewGroup
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.transition.TransitionValues
import androidx.transition.Visibility

/**
 * 页面栈转场（参照 iOS 的推入）：新页面从末端整页滑入，被盖住的页面同时向起始方向错开一小段。
 *
 * - [fraction] 是相对页面宽度的位移：入栈页面用 1（整页），被盖住的页面用 [UNDERLAY_FRACTION]；RTL 时方向自动镜像。
 * - 基于 AndroidX Transition 的 Visibility，并声明支持 seek：系统预测返回时 FragmentManager 按手势进度拖动它，
 *   松手取消会倒放回原位。只能用 Transition 或 Animator 资源，R.anim 不支持预测返回。
 * - 动画结束（包括被取消后倒放结束）把 translationX 复位，隐藏的页面下次显示不会带着旧位移。
 */
class PageSlideTransition(private val fraction: Float) : Visibility() {

    init {
        duration = DURATION_MS
        interpolator = FastOutSlowInInterpolator()
    }

    override fun isSeekingSupported(): Boolean = true

    override fun onAppear(
        sceneRoot: ViewGroup,
        view: View,
        startValues: TransitionValues?,
        endValues: TransitionValues?
    ): Animator = slide(view, from = offsetOf(view), to = 0f)

    override fun onDisappear(
        sceneRoot: ViewGroup,
        view: View,
        startValues: TransitionValues?,
        endValues: TransitionValues?
    ): Animator = slide(view, from = 0f, to = offsetOf(view))

    private fun offsetOf(view: View): Float {
        val direction = if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1f else 1f
        return view.width * fraction * direction
    }

    private fun slide(view: View, from: Float, to: Float): Animator {
        view.translationX = from
        return ObjectAnimator.ofFloat(view, View.TRANSLATION_X, from, to).apply {
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    view.translationX = 0f
                }
            })
        }
    }

    companion object {
        /** 被盖住的页面错开的比例：只露出一点位移，不整页移走。 */
        const val UNDERLAY_FRACTION = -0.25f

        private const val DURATION_MS = 320L
    }
}
