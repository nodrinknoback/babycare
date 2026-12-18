package com.zero.components.widget

import android.view.View
import com.google.android.material.snackbar.BaseTransientBottomBar
import com.google.android.material.snackbar.Snackbar

/**
 * 胶囊提示：深色胶囊 + 最多一个动作（「撤销」「继续计时」），出现在导航栏和键盘上方。
 *
 * - 纯提示停留 [MESSAGE_DURATION_MS]，带动作停留 [ACTION_DURATION_MS]；开启读屏或系统「操作时间」
 *   设置时，MDC 会按 AccessibilityManager 推荐的时长自动延长，不需要调用方处理。
 * - 同一时间只显示一条，新提示替换旧提示（SnackbarManager 的排队规则）。
 *   SnackbarManager 只弱引用排队中的提示：旧提示淡出期间新提示还没挂到界面上，没人强引用就可能被回收、
 *   再也不出现（如点「继续计时」后紧接着弹出失败说明）。所以这里强引用到它关闭为止。
 * - 挂在离 [anchor] 最近的 Activity 内容区上，页面出栈后「撤销」仍然可见。
 * - 样式来自主题的 snackbarStyle / snackbarTextViewStyle / snackbarButtonStyle（Widget.BabyCare.Snackbar*）。
 */
object BabyCareSnackbar {

    const val MESSAGE_DURATION_MS = 4000
    const val ACTION_DURATION_MS = 5000

    /** 正在显示和排队中的提示；关闭后移除。最多留两条（一条在显示、一条在排队），页面销毁也不会长期持有。 */
    private val alive = LinkedHashSet<Snackbar>()
    private const val MAX_ALIVE = 2

    /**
     * @param actionText 动作文字；为空时只显示消息
     * @param onAction 点动作后回调，随后提示自动关闭
     * @param onDismissed 提示关闭后回调；actionTaken 为 true 表示用户点了动作。
     *   延迟执行的删除可以在 actionTaken 为 false 时真正提交。
     */
    fun show(
        anchor: View,
        message: CharSequence,
        actionText: CharSequence? = null,
        onAction: (() -> Unit)? = null,
        onDismissed: ((actionTaken: Boolean) -> Unit)? = null,
        anchorView: View? = null
    ): Snackbar {
        val hasAction = !actionText.isNullOrEmpty() && onAction != null
        val snackbar = Snackbar.make(anchor, message, if (hasAction) ACTION_DURATION_MS else MESSAGE_DURATION_MS)
            .setAnimationMode(BaseTransientBottomBar.ANIMATION_MODE_FADE)
        if (anchorView != null && anchorView.isShown) {
            snackbar.setAnchorView(anchorView)
        }
        if (hasAction) {
            snackbar.setAction(actionText) { onAction?.invoke() }
        }
        val detachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                v.removeOnAttachStateChangeListener(this)
                alive.remove(snackbar)
            }
        }
        anchor.addOnAttachStateChangeListener(detachListener)
        snackbar.addCallback(object : BaseTransientBottomBar.BaseCallback<Snackbar>() {
            override fun onDismissed(transientBottomBar: Snackbar, event: Int) {
                anchor.removeOnAttachStateChangeListener(detachListener)
                alive.remove(transientBottomBar)
                onDismissed?.invoke(event == DISMISS_EVENT_ACTION)
            }
        })
        alive += snackbar
        while (alive.size > MAX_ALIVE) alive.remove(alive.first())
        snackbar.show()
        return snackbar
    }
}
