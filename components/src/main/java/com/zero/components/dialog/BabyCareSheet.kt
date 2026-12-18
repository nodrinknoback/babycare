package com.zero.components.dialog

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.ViewCompat
import androidx.core.view.updateLayoutParams
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.zero.components.R
import com.zero.components.base.KeyboardFocusRing
import com.zero.components.base.KeyboardSafeScrollDelegate
import com.zero.components.base.NightDimming

/**
 * BabyCare 底部面板基类（MDC 模态 BottomSheet）。
 *
 * - 样式来自主题的 bottomSheetDialogTheme（ThemeOverlay.BabyCare.BottomSheetDialog），平板上限宽 560dp 居中贴底。
 * - 背景铺到导航栏后面，内容由 MDC 按导航栏 inset 抬高，最后一个选项不会再被三键导航栏挡住。
 * - 高度两档：默认 [Detent.FIT] 按内容高度完全展开；[Detent.LARGE] 先停在半屏、可上拉到全高（长列表、许可文本）。
 * - 手指按在 [protectFromSheetDrag] 登记的滚轮或列表上时，这次手势不拖动面板；抓手和标题行仍可下拉关闭。
 */
abstract class BabyCareSheet : BottomSheetDialogFragment(), BabyCareDialogHandle {

    private val session = DialogSession(this)
    private val dragProtectedViews = mutableListOf<View>()
    private var keyboardSafeScroll: KeyboardSafeScrollDelegate? = null

    /** 子类是否已拿到显示所需的参数与回调；系统重建恢复出来的实例为 false。 */
    protected abstract fun hasContent(): Boolean

    /** 子类只创建内容视图，基类在外层包一层拖动保护。 */
    protected abstract fun onCreateSheetView(inflater: LayoutInflater, container: ViewGroup): View

    /** 面板高度档位。 */
    enum class Detent {
        /** 按内容高度完全展开，内容超出窗口时由面板内的滚动容器滚动。 */
        FIT,
        /** 先停在半屏，上拉到全高；下拉一次回半屏，再下拉关闭。 */
        LARGE
    }

    protected open val detent: Detent get() = Detent.FIT

    /** 是否为分组型面板（浅色灰底配白卡、深色深灰底配次级深灰卡），用于磁贴与分组卡片面板。 */
    protected open val groupedSurface: Boolean get() = false

    /** [Detent.LARGE] 半展开高度比例；子类可微调以避免末行被底部导航栏半截断。 */
    protected open val halfExpandedRatio: Float get() = HALF_RATIO

    override fun getTheme(): Int =
        if (groupedSurface) com.zero.common.R.style.ThemeOverlay_BabyCare_BottomSheetDialog_Grouped
        else super.getTheme()

    /** 经 DialogSession 显示；protected 是为了让 app 模块里的页面专属面板也走同一套显示与重建丢弃流程。 */
    protected fun showIn(context: Context) = session.show(context)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!hasContent()) session.discardRestored()
    }

    /** 从深夜调光的计时页打开时，面板也用夜间配置（见 [NightDimming.dialogContext]、[NightDimming.keepNight]）。 */
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val host = requireContext()
        val context = NightDimming.dialogContext(host)
        if (context === host) return BottomSheetDialog(host, theme)
        return object : BottomSheetDialog(context, theme) {
            // 父类构造时就会取 delegate 并应用深浅色，所以在这里先声明深色
            override fun getDelegate(): AppCompatDelegate = super.getDelegate().also(NightDimming::keepNight)
        }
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

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // 为面板内的输入表单自动开启键盘安全滚动，避免多行表单（如疫苗/里程碑）被软键盘遮挡。
        keyboardSafeScroll = KeyboardSafeScrollDelegate.install(view)
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.let { KeyboardFocusRing.install(it) }
        val sheetDialog = dialog as? BottomSheetDialog ?: return
        val behavior = sheetDialog.behavior
        behavior.skipCollapsed = true
        when (detent) {
            Detent.FIT -> behavior.state = BottomSheetBehavior.STATE_EXPANDED
            Detent.LARGE -> {
                sheetDialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                    ?.updateLayoutParams<ViewGroup.LayoutParams> { height = ViewGroup.LayoutParams.MATCH_PARENT }
                behavior.isFitToContents = false
                behavior.halfExpandedRatio = halfExpandedRatio
                if (behavior.state != BottomSheetBehavior.STATE_EXPANDED) {
                    behavior.state = BottomSheetBehavior.STATE_HALF_EXPANDED
                }
            }
        }
    }

    /**
     * 绑定通用顶栏（view_sheet_header）：标题居中并标为读屏标题；取消回调只在点「取消」时触发，
     * 返回键、点外部和下拉关闭只走 [setOnDismissListener]。
     */
    protected fun bindHeader(root: View, title: CharSequence, onCancel: (() -> Unit)?, onConfirm: () -> Unit) {
        root.findViewById<TextView>(R.id.tv_sheet_title).apply {
            text = title
            ViewCompat.setAccessibilityHeading(this, true)
        }
        root.findViewById<View>(R.id.tv_cancel).setOnClickListener {
            // 先标记关闭再回调，确保回调里触发重建或打开下一层弹层时 DialogRestorer 不会误判为仍打开。
            dismiss()
            onCancel?.invoke()
        }
        root.findViewById<View>(R.id.tv_confirm).setOnClickListener {
            dismiss()
            onConfirm()
        }
    }

    override fun onDestroyView() {
        keyboardSafeScroll?.dispose()
        keyboardSafeScroll = null
        dragProtectedViews.clear()
        super.onDestroyView()
    }

    /** 登记需要独占纵向手势的内容区（滚轮、选项列表）。 */
    protected fun protectFromSheetDrag(view: View) {
        dragProtectedViews += view
    }

    override fun dismiss() = session.dismiss()

    override fun setOnDismissListener(listener: (() -> Unit)?) = session.setOnDismissListener(listener)

    override val isOpen: Boolean get() = session.isOpen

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

    private companion object {
        const val HALF_RATIO = 0.5f
    }
}
