package com.zero.components.dialog

import android.annotation.SuppressLint
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment

/**
 * BabyCare 底部面板基类（MDC 模态 BottomSheet）。
 *
 * - 样式来自主题的 bottomSheetDialogTheme（ThemeOverlay.BabyCare.BottomSheetDialog），平板上限宽 560dp 居中贴底。
 * - 背景铺到导航栏后面，内容由 MDC 按导航栏 inset 抬高，最后一个选项不会再被三键导航栏挡住。
 * - 打开即完全展开，跳过半展开档；内容超出窗口时由面板内的滚动容器滚动。
 * - 手指按在 [protectFromSheetDrag] 登记的滚轮或列表上时，这次手势不拖动面板；抓手和标题行仍可下拉关闭。
 */
abstract class BabyCareSheet : BottomSheetDialogFragment(), BabyCareDialogHandle {

    private val session = DialogSession(this)
    private val dragProtectedViews = mutableListOf<View>()

    /** 子类是否已拿到显示所需的参数与回调；系统重建恢复出来的实例为 false。 */
    protected abstract fun hasContent(): Boolean

    /** 子类只创建内容视图，基类在外层包一层拖动保护。 */
    protected abstract fun onCreateSheetView(inflater: LayoutInflater, container: ViewGroup): View

    internal fun showIn(context: Context) = session.show(context)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!hasContent()) session.discardRestored()
    }

    final override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        if (!hasContent()) return null
        return SheetDragGuardLayout(inflater.context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addView(onCreateSheetView(inflater, this))
        }
    }

    override fun onStart() {
        super.onStart()
        val behavior = (dialog as? BottomSheetDialog)?.behavior ?: return
        behavior.skipCollapsed = true
        behavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    override fun onDestroyView() {
        dragProtectedViews.clear()
        super.onDestroyView()
    }

    /** 登记需要独占纵向手势的内容区（滚轮、选项列表）。 */
    protected fun protectFromSheetDrag(view: View) {
        dragProtectedViews += view
    }

    override fun dismiss() = session.dismiss()

    override fun setOnDismissListener(listener: (() -> Unit)?) = session.setOnDismissListener(listener)

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        session.onDismiss()
    }

    override fun onDetach() {
        super.onDetach()
        session.onDetach()
    }

    /**
     * 按下点落在登记内容里时整次手势暂停面板拖动。
     *
     * BottomSheetBehavior 在 ACTION_DOWN 时不会拦截，从 MOVE 起才判断是否拖动，
     * 所以在子 View 收到 DOWN 时切换 isDraggable 足以让滚轮和列表独占这次手势。
     */
    @SuppressLint("ViewConstructor")
    private inner class SheetDragGuardLayout(context: Context) : FrameLayout(context) {
        override fun dispatchTouchEvent(event: MotionEvent): Boolean {
            val behavior = (dialog as? BottomSheetDialog)?.behavior
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> behavior?.isDraggable =
                    dragProtectedViews.none { it.containsRawPoint(event.rawX, event.rawY) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> behavior?.isDraggable = true
            }
            return super.dispatchTouchEvent(event)
        }
    }
}
