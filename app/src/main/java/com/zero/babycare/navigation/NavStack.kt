package com.zero.babycare.navigation

import java.io.Serializable

/**
 * 页面栈：常驻的根页面 + 按需入栈的二级页面，栈顶就是当前页面。
 *
 * 和 FragmentManager 的回退栈一一对应（见 PageStackNavigator），随 SavedStateHandle 跨进程恢复。
 * [entries] 存成 ArrayList，保证序列化后的类型稳定。
 */
data class NavStack(
    val root: NavTarget,
    val entries: ArrayList<NavTarget> = ArrayList()
) : Serializable {

    val top: NavTarget get() = entries.lastOrNull() ?: root

    /**
     * 导航到 [target]：回到根页面清空栈；栈里已有同一个目标时退回到它（旧页面用「返回目标」实现返回）；否则入栈。
     */
    fun navigate(target: NavTarget): NavStack {
        if (target == root || target is NavTarget.Dashboard && root is NavTarget.Dashboard) return copy(entries = ArrayList())
        val index = entries.indexOfFirst { it.sameDestination(target) }
        return if (index >= 0) copy(entries = ArrayList(entries.subList(0, index + 1)))
        else copy(entries = ArrayList(entries + target))
    }

    /** 退回上一页；已在根页面时不变。 */
    fun pop(): NavStack = if (entries.isEmpty()) this else copy(entries = ArrayList(entries.dropLast(1)))

    /** FragmentManager 自己弹出（系统返回、预测返回）后，按它剩下的层数截断。 */
    fun truncate(size: Int): NavStack =
        if (size >= entries.size) this else copy(entries = ArrayList(entries.take(size.coerceAtLeast(0))))

    /** 换根页面并清空二级页面（如没有宝宝时根页面换成首次启动）。 */
    fun withRoot(newRoot: NavTarget): NavStack = NavStack(newRoot)

    companion object {
        private const val serialVersionUID = 1L
    }
}
