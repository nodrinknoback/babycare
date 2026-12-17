package com.zero.components.dialog

import android.app.Dialog
import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatDialogFragment
import androidx.core.view.updateLayoutParams
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.zero.components.R
import kotlin.math.min

/**
 * 提示框：MaterialAlertDialogBuilder + ThemeOverlay.BabyCare.Alert，内容用 BabyCare 自己的布局。
 *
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
        val cancelOnTouchOutside: Boolean
    )

    private val session = DialogSession(this)
    private var spec: Spec? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (spec == null) session.discardRestored()
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val spec = requireNotNull(spec)
        val builder = MaterialAlertDialogBuilder(requireContext())
        val content = LayoutInflater.from(builder.context)
            .inflate(R.layout.dialog_babycare_confirm, null, false) as MaxHeightLinearLayout
        content.maxHeightPx = (resources.displayMetrics.heightPixels * WINDOW_RATIO).toInt()
        bindContent(content, spec)
        return builder.setView(content).create().apply {
            setCanceledOnTouchOutside(spec.cancelOnTouchOutside)
        }
    }

    override fun onStart() {
        super.onStart()
        val window = dialog?.window ?: return
        val metrics = resources.displayMetrics
        val width = min((MAX_WIDTH_DP * metrics.density).toInt(), (metrics.widthPixels * WINDOW_RATIO).toInt())
        window.setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun bindContent(root: View, spec: Spec) {
        val tvTitle = root.findViewById<TextView>(R.id.tv_title)
        val tvContent = root.findViewById<TextView>(R.id.tv_content)
        val tvCancel = root.findViewById<TextView>(R.id.tv_cancel)
        val tvConfirm = root.findViewById<TextView>(R.id.tv_confirm)
        tvTitle.text = spec.title
        tvTitle.visibility = if (spec.title.isNotEmpty()) View.VISIBLE else View.GONE
        tvContent.text = spec.content
        tvContent.gravity = spec.contentGravity
        tvConfirm.text = spec.confirmText
        if (spec.cancelText == null) {
            tvCancel.visibility = View.GONE
            // 只剩确认按钮时去掉间距，按钮占满整行。
            tvConfirm.updateLayoutParams<LinearLayout.LayoutParams> { marginEnd = 0 }
        } else {
            tvCancel.text = spec.cancelText
            tvCancel.setOnClickListener {
                spec.onCancel?.invoke()
                dismiss()
            }
        }
        tvConfirm.setOnClickListener {
            spec.onConfirm?.invoke()
            dismiss()
        }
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

    companion object {
        private const val MAX_WIDTH_DP = 400
        private const val WINDOW_RATIO = 0.85f

        /**
         * 弹出确认框。
         *
         * @param isHideCancel 只保留确认按钮
         * @param dismissOnTouchOutside 等待明确答复的流程传 false，避免点外部后流程悬空
         * @param dismissOnBackPressed 传 false 时返回键也不能关闭，只能点按钮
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
            dismissOnBackPressed: Boolean = true
        ): BabyCareDialogHandle = show(
            context,
            Spec(
                title = title,
                content = content,
                contentGravity = Gravity.CENTER,
                confirmText = confirmText,
                cancelText = cancelText.takeUnless { isHideCancel },
                onConfirm = onConfirm,
                onCancel = onCancel,
                cancelOnTouchOutside = dismissOnTouchOutside && dismissOnBackPressed
            ),
            cancelable = dismissOnBackPressed
        )

        /** 弹出只有确认按钮的提示。 */
        fun showAlert(
            context: Context,
            title: String,
            content: String,
            confirmText: String = context.getString(com.zero.common.R.string.confirm),
            contentGravity: Int = Gravity.CENTER,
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
                cancelOnTouchOutside = true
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
