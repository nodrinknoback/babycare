package com.zero.components.dialog

import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager

/**
 * 已弹出的底部面板或提示框的句柄。
 *
 * 调用方只负责关闭和监听关闭，不接触 Fragment 事务；在 onPause、onDestroyView 里关闭也不会因状态已保存而崩溃。
 */
interface BabyCareDialogHandle {

    /** 关闭弹层；重复调用、没能显示或已被系统拆除时什么都不做。 */
    fun dismiss()

    /**
     * 弹层因用户操作或代码关闭后回调一次，晚于确认 / 取消回调执行。
     * Activity 重建拆除弹层时不回调，页面按自身状态决定是否重新弹出。
     */
    fun setOnDismissListener(listener: (() -> Unit)?)

    /**
     * 弹层已显示、还没开始关闭。按钮回调里触发的 Activity 重建（换主题色、深色模式）发生在关闭之后，
     * 此时为 false，[DialogRestorer] 据此不在重建后重新弹出已经选完的面板。
     */
    val isOpen: Boolean
}

private val mainHandler = Handler(Looper.getMainLooper())

/**
 * 底部面板与提示框共用的显示、关闭和关闭通知流程。
 *
 * 回调只存在内存里：Activity 重建后由 FragmentManager 恢复出来的实例没有回调，
 * 直接移除且不显示，由页面状态决定是否重新弹出，避免出现点了没反应的弹层。
 */
internal class DialogSession(private val fragment: DialogFragment) {

    private var manager: FragmentManager? = null
    private var detached = false
    private var dismissRequested = false

    val isOpen: Boolean get() = manager != null && !detached && !dismissRequested
    private var dismissNotified = false
    private var dismissListener: (() -> Unit)? = null

    /** 挂到 [context] 所属 Activity 的 FragmentManager；宿主已保存状态或正在销毁时放弃显示。 */
    fun show(context: Context) {
        val activity = context.findFragmentActivity() ?: return
        val fm = activity.supportFragmentManager
        if (fm.isStateSaved || fm.isDestroyed || activity.isFinishing) return
        manager = fm
        fragment.show(fm, fragment.javaClass.simpleName)
    }

    fun dismiss() {
        val fm = manager ?: return
        dismissRequested = true
        // 已被系统拆除的实例不再关联 FragmentManager，再提交移除事务会抛异常。
        if (detached || fm.isDestroyed) return
        fragment.dismissAllowingStateLoss()
    }

    fun setOnDismissListener(listener: (() -> Unit)?) {
        dismissListener = listener
    }

    fun onDetach() {
        detached = true
    }

    /** 重建恢复出来的实例：不创建对话框，直接移除。 */
    fun discardRestored() {
        fragment.showsDialog = false
        fragment.dismissAllowingStateLoss()
    }

    fun onDismiss() {
        dismissRequested = true
        if (dismissNotified) return
        dismissNotified = true
        // Activity 重建拆除时状态已保存，不算用户关闭。
        if (fragment.isStateSaved) return
        val listener = dismissListener ?: return
        // 与旧弹层一致，关闭通知排在按钮回调之后，页面可以先按新状态刷新再处理关闭。
        mainHandler.post(listener)
    }
}

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}

/** 判断屏幕坐标是否落在可见的 View 内。 */
internal fun View.containsRawPoint(rawX: Float, rawY: Float): Boolean {
    if (!isShown) return false
    val location = IntArray(2)
    getLocationOnScreen(location)
    return rawX >= location[0] && rawX < location[0] + width &&
        rawY >= location[1] && rawY < location[1] + height
}

/**
 * 可限高的纵向 LinearLayout。
 *
 * 提示框窗口按内容包裹高度，长正文需要在这里封顶；正文区用 layout_weight 收缩滚动，按钮始终留在窗口内。
 */
class MaxHeightLinearLayout @JvmOverloads constructor(
    context: Context,
    attrs: android.util.AttributeSet? = null
) : LinearLayout(context, attrs) {

    var maxHeightPx: Int = 0
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val limit = maxHeightPx
        if (limit <= 0) return super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val mode = MeasureSpec.getMode(heightMeasureSpec)
        val size = MeasureSpec.getSize(heightMeasureSpec)
        val capped = when (mode) {
            MeasureSpec.UNSPECIFIED -> MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST)
            else -> MeasureSpec.makeMeasureSpec(minOf(size, limit), mode)
        }
        super.onMeasure(widthMeasureSpec, capped)
    }
}
