package com.zero.components.base

import android.content.Context
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import com.google.android.material.shape.Shapeable
import com.zero.common.ext.getThemeColor
import com.zero.components.R
import kotlin.math.abs
import kotlin.math.min

/**
 * 自己在虚拟节点上画焦点环的自绘控件（分段控件、日历、作息图、柱状图、成长图）实现它，
 * [KeyboardFocusRing] 就不再在整个控件外面多画一圈。
 */
interface DrawsOwnFocusRing

/**
 * 外接键盘焦点环：用 Tab / 方向键把焦点移到哪个 View，就在它外沿留 2dp 缝画一圈 2dp 的 ?attr/colorBrand 描边。
 *
 * - 画在窗口根 View 的 overlay 上，不改各控件的背景和前景；Activity、BottomSheet、提示框、长按菜单各自的窗口分别安装。
 * - 只在非触摸模式（键盘操作）下显示，手指一碰系统切回触摸模式，焦点环随之收起。
 * - 位置每帧绘制前重算（[ViewTreeObserver.OnPreDrawListener]），跟着滚动、转场位移走；只画控件露在外面的部分。
 * - 圆角跟着控件走：Material 形状（按钮、chip、卡片）读自己的圆角，接近正方形的按圆形，其余用分组卡片的圆角。
 */
class KeyboardFocusRing private constructor(private val root: ViewGroup, themed: Context) :
    ViewTreeObserver.OnGlobalFocusChangeListener,
    ViewTreeObserver.OnTouchModeChangeListener,
    ViewTreeObserver.OnPreDrawListener,
    View.OnAttachStateChangeListener {

    private val resources = root.resources
    private val strokeWidth = resources.getDimension(com.zero.common.R.dimen.focus_ring_width)
    private val outset = resources.getDimension(com.zero.common.R.dimen.focus_ring_gap) + strokeWidth / 2
    private val defaultRadius = resources.getDimension(com.zero.common.R.dimen.radius_group)
    private val squareTolerance = resources.displayMetrics.density * SQUARE_TOLERANCE_DP
    private val ring = GradientDrawable().apply {
        setColor(android.graphics.Color.TRANSPARENT)
        setStroke(strokeWidth.toInt().coerceAtLeast(1), themed.getThemeColor(com.zero.common.R.attr.colorBrand))
    }
    private val visible = Rect()
    private val shapeBounds = RectF()
    private var target: View? = null
    private var showing = false
    private var ringRadius = -1f

    override fun onGlobalFocusChanged(oldFocus: View?, newFocus: View?) {
        target = newFocus
        update()
    }

    override fun onTouchModeChanged(isInTouchMode: Boolean) = update()

    override fun onPreDraw(): Boolean {
        // 正常触摸模式下无需每帧计算焦点环几何，避免额外开销。
        if (!root.isInTouchMode && target != null || showing) update()
        return true
    }

    override fun onViewAttachedToWindow(view: View) = Unit

    override fun onViewDetachedFromWindow(view: View) {
        hide()
        target = null
        val vto = root.viewTreeObserver
        if (vto.isAlive) {
            vto.removeOnGlobalFocusChangeListener(this)
            vto.removeOnTouchModeChangeListener(this)
            vto.removeOnPreDrawListener(this)
        }
        root.removeOnAttachStateChangeListener(this)
        if (root.getTag(R.id.keyboard_focus_ring) === this) {
            root.setTag(R.id.keyboard_focus_ring, null)
        }
    }

    private fun update() {
        val view = target
        if (view == null || root.isInTouchMode || view === root || view is DrawsOwnFocusRing ||
            !view.isAttachedToWindow || !view.isShown || !view.getGlobalVisibleRect(visible)
        ) {
            hide()
            return
        }
        // 根 View 就是窗口的根，getGlobalVisibleRect 的坐标可以直接给 overlay 用。
        val pad = outset.toInt()
        visible.inset(-pad, -pad)
        // 只在变化时设置：GradientDrawable 每次设值都会重绘，每帧都设会一直刷新。
        val radius = cornerRadiusOf(view) + outset
        if (radius != ringRadius) {
            ringRadius = radius
            ring.cornerRadius = radius
        }
        if (ring.bounds != visible) ring.bounds = visible
        if (!showing) {
            root.overlay.add(ring)
            showing = true
        }
    }

    private fun hide() {
        if (!showing) return
        root.overlay.remove(ring)
        showing = false
    }

    private fun cornerRadiusOf(view: View): Float {
        val width = view.width.toFloat()
        val height = view.height.toFloat()
        if (view is Shapeable) {
            shapeBounds.set(0f, 0f, width, height)
            return view.shapeAppearanceModel.topLeftCornerSize.getCornerSize(shapeBounds)
        }
        (view.background as? GradientDrawable)?.let { background ->
            if (background.cornerRadius > 0f) return background.cornerRadius
        }
        // 图标按钮、头像这类接近正方形的控件按圆形画。
        if (abs(width - height) <= squareTolerance) return min(width, height) / 2
        return min(defaultRadius, height / 2)
    }

    companion object {
        private const val SQUARE_TOLERANCE_DP = 4f

        /**
         * 给 Activity 或弹窗的窗口装上焦点环；同一窗口重复调用只装一次。
         * 颜色从 window.context 取：Activity 的 DecorView 只带 Manifest 主题，读不到运行时叠上去的主题色 overlay。
         */
        fun install(window: Window) {
            (window.decorView as? ViewGroup)?.let { install(it, window.context) }
        }

        /** 装在一个窗口的根 View 上（PopupWindow 用 contentView.rootView），[themed] 是带当前主题色的 Context。 */
        fun install(root: ViewGroup, themed: Context) {
            if (root.getTag(R.id.keyboard_focus_ring) != null) return
            val ring = KeyboardFocusRing(root, themed)
            root.setTag(R.id.keyboard_focus_ring, ring)
            root.viewTreeObserver.addOnGlobalFocusChangeListener(ring)
            root.viewTreeObserver.addOnTouchModeChangeListener(ring)
            root.viewTreeObserver.addOnPreDrawListener(ring)
            root.addOnAttachStateChangeListener(ring)
            ring.target = root.findFocus()
        }
    }
}
