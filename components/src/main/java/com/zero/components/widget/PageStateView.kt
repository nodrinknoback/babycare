package com.zero.components.widget

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.zero.components.databinding.ViewPageStateBinding

/**
 * 页面级加载与可恢复状态容器：加载是转圈 + 一句说明；出错和空态是线性图标 + 一句说明 + 一个按钮。
 *
 * 组件只负责统一渲染，不判断业务状态；页面仍按 MVVM 状态决定何时显示加载、错误或空态。
 */
class PageStateView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private val binding = ViewPageStateBinding.inflate(LayoutInflater.from(context), this, true)

    init {
        visibility = View.GONE
    }

    /** 等待显示加载态的任务；显示其他状态或隐藏时撤销，避免短操作闪一下转圈。 */
    private var pendingLoading: Runnable? = null

    /**
     * 显示加载态。
     *
     * @param delayMillis 大于 0 时延迟显示，操作在此之前结束就不出现转圈（交互规范：加载超过 300ms 才显示）
     */
    fun showLoading(@StringRes messageResId: Int, delayMillis: Long = 0L) {
        cancelPendingLoading()
        if (delayMillis > 0 && visibility != View.VISIBLE) {
            val task = Runnable {
                pendingLoading = null
                renderLoading(messageResId)
            }
            pendingLoading = task
            postDelayed(task, delayMillis)
            return
        }
        renderLoading(messageResId)
    }

    private fun renderLoading(@StringRes messageResId: Int) {
        visibility = View.VISIBLE
        binding.progressState.visibility = View.VISIBLE
        binding.ivStateIcon.visibility = View.GONE
        binding.tvStateMessage.setText(messageResId)
        binding.btnStateAction.visibility = View.GONE
        binding.btnStateAction.setOnClickListener(null)
    }

    private fun cancelPendingLoading() {
        pendingLoading?.let(::removeCallbacks)
        pendingLoading = null
    }

    /**
     * 显示出错或空态。
     *
     * @param iconRes 线性图标（中性灰）；为空时只显示说明和按钮
     */
    fun showMessage(
        message: CharSequence,
        actionText: CharSequence? = null,
        onAction: (() -> Unit)? = null,
        @DrawableRes iconRes: Int? = null
    ) {
        cancelPendingLoading()
        visibility = View.VISIBLE
        binding.progressState.visibility = View.GONE
        binding.ivStateIcon.visibility = if (iconRes != null) View.VISIBLE else View.GONE
        iconRes?.let(binding.ivStateIcon::setImageResource)
        binding.tvStateMessage.text = message

        val showAction = !actionText.isNullOrBlank() && onAction != null
        binding.btnStateAction.visibility = if (showAction) View.VISIBLE else View.GONE
        binding.btnStateAction.text = actionText
        binding.btnStateAction.setOnClickListener(if (showAction) View.OnClickListener { onAction?.invoke() } else null)
    }

    fun hide() {
        cancelPendingLoading()
        visibility = View.GONE
        binding.btnStateAction.setOnClickListener(null)
    }

    override fun onDetachedFromWindow() {
        cancelPendingLoading()
        super.onDetachedFromWindow()
    }
}
