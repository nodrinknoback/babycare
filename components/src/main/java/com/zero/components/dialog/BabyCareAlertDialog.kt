package com.zero.components.dialog

import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.content.res.ColorStateList
import android.os.Bundle
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.core.view.ViewCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel
import com.zero.common.ext.getThemeColor
import com.zero.components.R
import com.zero.components.base.KeyboardFocusRing
import com.zero.components.base.NightDimming
import kotlin.math.min

/**
 * 提示框：MaterialAlertDialogBuilder + ThemeOverlay.BabyCare.Alert，内容用 BabyCare 自己的布局。
 *
 * 标题与正文左对齐，按钮全宽上下排列：主操作在上（删除、清空等不可撤销操作用危险色），取消在下。
 * 宽度取 min(400dp, 窗口宽 85%)，高度不超过窗口 85%；正文过长时只滚动正文，按钮始终可见。
 * 取消回调只在点「取消」时触发；返回键和点外部关闭只触发 [BabyCareDialogHandle.setOnDismissListener]。
 */
class BabyCareAlertDialog : AppCompatDialogFragment(), BabyCareDialogHandle {

    private class Spec(
        val title: String,
        val content: String,
        val contentGravity: Int,
        val confirmText: String,
        /** 为空表示只有确认按钮。 */
        val cancelText: String?,
        val onConfirm: (() -> Unit)?,
        val onCancel: (() -> Unit)?,
        val cancelOnTouchOutside: Boolean,
        /** 主操作不可撤销（删除、清空），按钮改用危险色。 */
        val destructive: Boolean
    )

    private val session = DialogSession(this)
    private var spec: Spec? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (spec == null) session.discardRestored()
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val spec = requireNotNull(spec)
        // 从深夜调光的计时页打开时，提示框也用夜间配置
        val host = requireContext()
        val dialogContext = NightDimming.dialogContext(host)
        if (dialogContext === host) {
            val builder = MaterialAlertDialogBuilder(host)
            val content = LayoutInflater.from(builder.context)
                .inflate(R.layout.dialog_babycare_confirm, null, false) as MaxHeightLinearLayout
            content.maxHeightPx = (resources.displayMetrics.heightPixels * WINDOW_RATIO).toInt()
            bindContent(content, spec)
            return builder.setView(content).create().apply {
                setCanceledOnTouchOutside(spec.cancelOnTouchOutside)
            }
        }
        // 深夜调光时直接构造覆写 getDelegate 的 AlertDialog 子类，确保构造期即声明深色，
        // 避免先由 Builder 触发 AppCompat 将共享 Resources 改回浅色再二次改回。
        val themedContext = ContextThemeWrapper(dialogContext, com.zero.common.R.style.ThemeOverlay_BabyCare_Alert)
        val content = LayoutInflater.from(themedContext)
            .inflate(R.layout.dialog_babycare_confirm, null, false) as MaxHeightLinearLayout
        content.maxHeightPx = (resources.displayMetrics.heightPixels * WINDOW_RATIO).toInt()
        bindContent(content, spec)
        return object : AlertDialog(themedContext, com.zero.common.R.style.ThemeOverlay_BabyCare_Alert) {
            override fun getDelegate(): AppCompatDelegate = super.getDelegate().also(NightDimming::keepNight)
        }.apply {
            setView(content)
            setCanceledOnTouchOutside(spec.cancelOnTouchOutside)
            val surface = MaterialShapeDrawable(
                ShapeAppearanceModel.builder(
                    themedContext, com.zero.common.R.style.ShapeAppearance_BabyCare_Dialog, 0
                ).build()
            ).apply {
                fillColor = ColorStateList.valueOf(themedContext.getThemeColor(com.zero.common.R.attr.colorSurface))
                elevation = themedContext.resources.getDimension(com.zero.common.R.dimen.floating_elevation)
            }
            window?.setBackgroundDrawable(surface)
            val dim = TypedValue()
            themedContext.resources.getValue(com.zero.common.R.dimen.scrim_alert, dim, true)
            window?.setDimAmount(dim.float)
        }
    }

    override fun onStart() {
        super.onStart()
        val window = dialog?.window ?: return
        KeyboardFocusRing.install(window)
        val metrics = resources.displayMetrics
        val width = min((MAX_WIDTH_DP * metrics.density).toInt(), (metrics.widthPixels * WINDOW_RATIO).toInt())
        window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun bindContent(root: View, spec: Spec) {
        val tvTitle = root.findViewById<TextView>(R.id.tv_title)
        val tvContent = root.findViewById<TextView>(R.id.tv_content)
        val btnCancel = root.findViewById<Button>(R.id.btn_cancel)
        val btnConfirm = root.findViewById<Button>(R.id.btn_confirm)
        val btnDestructive = root.findViewById<Button>(R.id.btn_confirm_destructive)
        tvTitle.text = spec.title
        tvTitle.visibility = if (spec.title.isNotEmpty()) View.VISIBLE else View.GONE
        ViewCompat.setAccessibilityHeading(tvTitle, true)
        tvContent.text = spec.content
        tvContent.visibility = if (spec.content.isNotEmpty()) View.VISIBLE else View.GONE
        tvContent.gravity = spec.contentGravity
        // 两个主操作按钮只显示一个：样式在 XML 中定义，运行时不改按钮样式。
        val confirm = if (spec.destructive) btnDestructive else btnConfirm
        btnConfirm.visibility = if (spec.destructive) View.GONE else View.VISIBLE
        btnDestructive.visibility = if (spec.destructive) View.VISIBLE else View.GONE
        confirm.text = spec.confirmText
        confirm.setOnClickListener {
            // 先标记关闭再回调，确保回调里触发页面跳转、重弹或 Activity 重建时 DialogRestorer 不会误判为仍打开。
            dismiss()
            spec.onConfirm?.invoke()
        }
        if (spec.cancelText == null) {
            btnCancel.visibility = View.GONE
        } else {
            btnCancel.text = spec.cancelText
            btnCancel.setOnClickListener {
                dismiss()
                spec.onCancel?.invoke()
            }
        }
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

    companion object {
        private const val MAX_WIDTH_DP = 400
        private const val WINDOW_RATIO = 0.85f

        /**
         * 弹出确认框。
         *
         * @param isHideCancel 只保留确认按钮
         * @param dismissOnTouchOutside 等待明确答复的流程传 false，避免点外部后流程悬空
         * @param dismissOnBackPressed 传 false 时返回键也不能关闭，只能点按钮
         * @param isDestructive 确认后不可撤销（删除、清空），确认按钮用危险色
         */
        fun showConfirm(
            context: Context,
            title: String,
            content: String,
            confirmText: String = context.getString(com.zero.common.R.string.confirm),
            cancelText: String = context.getString(com.zero.common.R.string.cancel),
            onConfirm: () -> Unit,
            onCancel: (() -> Unit)? = null,
            isHideCancel: Boolean = false,
            dismissOnTouchOutside: Boolean = true,
            dismissOnBackPressed: Boolean = true,
            isDestructive: Boolean = false
        ): BabyCareDialogHandle = show(
            context,
            Spec(
                title = title,
                content = content,
                contentGravity = Gravity.START,
                confirmText = confirmText,
                cancelText = cancelText.takeUnless { isHideCancel },
                onConfirm = onConfirm,
                onCancel = onCancel,
                cancelOnTouchOutside = dismissOnTouchOutside && dismissOnBackPressed,
                destructive = isDestructive
            ),
            cancelable = dismissOnBackPressed
        )

        /** 弹出只有确认按钮的提示。 */
        fun showAlert(
            context: Context,
            title: String,
            content: String,
            confirmText: String = context.getString(com.zero.common.R.string.confirm),
            contentGravity: Int = Gravity.START,
            onConfirm: (() -> Unit)? = null
        ): BabyCareDialogHandle = show(
            context,
            Spec(
                title = title,
                content = content,
                contentGravity = contentGravity,
                confirmText = confirmText,
                cancelText = null,
                onConfirm = onConfirm,
                onCancel = null,
                cancelOnTouchOutside = true,
                destructive = false
            ),
            cancelable = true
        )

        private fun show(context: Context, spec: Spec, cancelable: Boolean): BabyCareDialogHandle {
            val dialog = BabyCareAlertDialog()
            dialog.spec = spec
            dialog.isCancelable = cancelable
            dialog.session.show(context)
            return dialog
        }
    }
}
