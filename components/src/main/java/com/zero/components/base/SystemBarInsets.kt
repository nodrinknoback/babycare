package com.zero.components.base

import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnAttach
import androidx.core.view.updatePadding

/*
 * Edge-to-edge 后系统栏与键盘的 inset 由各 View 自己处理：顶栏吃状态栏，贴到屏幕底部的滚动容器吃导航栏，
 * 底部操作区吃导航栏或键盘，页面容器吃横屏时两侧的导航栏与挖孔。
 * 每个函数在调用时记下 XML 里的初始 padding / margin，之后每次分发都在初始值上叠加，不会越加越多；
 * 都不消费 inset，兄弟和子 View 仍拿到完整值。一个 View 只能有一个 inset 监听，同一个 View 只调用其中一个。
 */

private val STATUS_BAR_TYPES = WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
private val SIDE_BAR_TYPES = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()

/** 顶栏：顶部加状态栏（含挖孔）高度，背景延伸到状态栏下面。 */
fun View.applyStatusBarPadding() {
    val initialTop = paddingTop
    ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
        view.updatePadding(top = initialTop + insets.getInsets(STATUS_BAR_TYPES).top)
        insets
    }
    doOnAttach { ViewCompat.requestApplyInsets(it) }
}

/**
 * 贴到屏幕底部的滚动容器、列表、空态与页面状态层：底部加导航栏高度。
 * 滚动容器要在 XML 里设 clipToPadding="false"，内容才能滚到导航栏后面。
 * 键盘带来的额外滚动空间由 [KeyboardSafeScrollDelegate] 临时补，这里只管导航栏。
 */
fun View.applyNavigationBarPadding() {
    val initialBottom = paddingBottom
    ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
        view.updatePadding(
            bottom = initialBottom + insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
        )
        insets
    }
    doOnAttach { ViewCompat.requestApplyInsets(it) }
}

/**
 * 页面容器：左右加系统栏与挖孔宽度，横屏三键导航和挖孔不挡内容。
 * [includeStart] 为 false 时起始一侧不加：那一侧贴着常驻侧栏，系统栏由侧栏自己让开。
 */
fun View.applyHorizontalSystemBarPadding(includeStart: Boolean = true) {
    val initialLeft = paddingLeft
    val initialRight = paddingRight
    ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
        val sides = insets.getInsets(SIDE_BAR_TYPES)
        val rtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
        val left = if (!includeStart && !rtl) 0 else sides.left
        val right = if (!includeStart && rtl) 0 else sides.right
        view.updatePadding(left = initialLeft + left, right = initialRight + right)
        insets
    }
    doOnAttach { ViewCompat.requestApplyInsets(it) }
}

/**
 * 贴底的操作区（如记录页的保存键）：底部外边距加导航栏或键盘高度（取大者），始终露在两者上方。
 * 键盘弹出、收起时布局会直接跳到终点，这里用 [FollowImeAnimationCallback] 让它跟着键盘移动。
 */
fun View.applyNavigationBarOrImeMargin() {
    val initialBottomMargin = (layoutParams as ViewGroup.MarginLayoutParams).bottomMargin
    ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
        val navigationBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
        val imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
        val params = view.layoutParams as ViewGroup.MarginLayoutParams
        val targetMargin = initialBottomMargin + maxOf(navigationBottom, imeBottom)
        if (params.bottomMargin != targetMargin) {
            params.bottomMargin = targetMargin
            view.layoutParams = params
        }
        insets
    }
    ViewCompat.setWindowInsetsAnimationCallback(this, FollowImeAnimationCallback(this))
    doOnAttach { ViewCompat.requestApplyInsets(it) }
}

/**
 * 键盘动画开始前记下 View 当前看到的位置（含上一段没走完的平移），终点布局完成后先平移回去，再随动画进度归零。
 * 只处理键盘动画；状态栏等其他 inset 动画不影响。
 */
private class FollowImeAnimationCallback(
    private val view: View
) : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_STOP) {
    private var startVisualTop = 0f
    private var startOffset = 0f

    override fun onPrepare(animation: WindowInsetsAnimationCompat) {
        if (animation.isIme()) startVisualTop = view.top + view.translationY
    }

    override fun onStart(
        animation: WindowInsetsAnimationCompat,
        bounds: WindowInsetsAnimationCompat.BoundsCompat
    ): WindowInsetsAnimationCompat.BoundsCompat {
        if (animation.isIme()) {
            startOffset = startVisualTop - view.top
            view.translationY = startOffset
        }
        return bounds
    }

    override fun onProgress(
        insets: WindowInsetsCompat,
        runningAnimations: List<WindowInsetsAnimationCompat>
    ): WindowInsetsCompat {
        val imeAnimation = runningAnimations.firstOrNull { it.isIme() } ?: return insets
        view.translationY = startOffset * (1f - imeAnimation.interpolatedFraction)
        return insets
    }

    override fun onEnd(animation: WindowInsetsAnimationCompat) {
        if (!animation.isIme()) return
        startOffset = 0f
        view.translationY = 0f
    }
}

internal fun WindowInsetsAnimationCompat.isIme(): Boolean =
    typeMask and WindowInsetsCompat.Type.ime() != 0
