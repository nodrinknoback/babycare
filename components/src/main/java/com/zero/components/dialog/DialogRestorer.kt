package com.zero.components.dialog

import android.os.Bundle

/**
 * 页面级弹层的重建恢复：记住页面当前弹出的是哪一个（key + 少量参数），Activity 重建（旋转、分屏、
 * 窗口尺寸变化）后由页面按 key 重新弹出。
 *
 * 弹层的回调是闭包，不能跨实例保留：重建时 FragmentManager 恢复出的旧实例由 [DialogSession] 直接丢弃，
 * 这里只保存 key 和参数，回调由新页面实例重新创建。保存时只记仍处于 [BabyCareDialogHandle.isOpen] 的弹层，
 * 已点选完、正在关闭的面板（如选完主题色紧接着重建）不会被重新弹出。
 * 一个页面同一时间只记一个弹层；由弹层再打开的下一层，用 [show] 的 argsProvider 在保存时把状态写进参数。
 * ViewModel 状态驱动的弹窗（备份导入确认等）本来就能重放，不需要经过这里。
 *
 * 用法：弹出时 `restorer.show(KEY) { BabyCareXxx.show(...) }`；`onSaveInstanceState` 里 [save]；
 * initView 末尾 [restore] 按 key 重新弹出；onDestroyView 里 [dismiss]。
 */
class DialogRestorer {

    private var key: String? = null
    private var args: Bundle? = null
    private var argsProvider: (() -> Bundle?)? = null
    private var handle: BabyCareDialogHandle? = null

    /** 当前句柄；页面需要直接操作弹层时用。 */
    val current: BabyCareDialogHandle? get() = handle?.takeIf { it.isOpen }

    /**
     * 关掉上一个弹层，弹出 [open] 返回的新弹层并记住 [key]。
     * [args] 是重新弹出需要的参数；参数会随弹层里的操作变化时改用 [argsProvider]，在保存那一刻取值。
     */
    fun show(
        key: String,
        args: Bundle? = null,
        argsProvider: (() -> Bundle?)? = null,
        open: () -> BabyCareDialogHandle
    ): BabyCareDialogHandle {
        dismiss()
        val opened = open()
        this.key = key
        this.args = args
        this.argsProvider = argsProvider
        handle = opened
        return opened
    }

    /** 关闭当前弹层并忘掉记录（页面销毁、隐藏或换成别的弹层时）。 */
    fun dismiss() {
        val opened = handle
        handle = null
        key = null
        args = null
        argsProvider = null
        opened?.dismiss()
    }

    fun save(outState: Bundle) {
        val savedKey = key ?: return
        if (handle?.isOpen != true) return
        outState.putString(STATE_KEY, savedKey)
        (argsProvider?.invoke() ?: args)?.let { outState.putBundle(STATE_ARGS, it) }
    }

    /** 重建后调用一次：有记录就按 key 交给页面重新弹出。 */
    fun restore(savedInstanceState: Bundle?, reopen: (key: String, args: Bundle?) -> Unit) {
        val savedKey = savedInstanceState?.getString(STATE_KEY) ?: return
        reopen(savedKey, savedInstanceState.getBundle(STATE_ARGS))
    }

    private companion object {
        const val STATE_KEY = "dialog_restorer_key"
        const val STATE_ARGS = "dialog_restorer_args"
    }
}
