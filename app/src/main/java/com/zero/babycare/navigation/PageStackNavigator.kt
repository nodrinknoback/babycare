package com.zero.babycare.navigation

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.annotation.IdRes
import androidx.core.os.BundleCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import com.zero.components.motion.BabyCareMotion
import com.zero.components.motion.PageSlideTransition

/**
 * 把 MainViewModel 的页面栈落到 FragmentManager：根页面常驻，二级页面按需入栈、返回即销毁。
 *
 * - 入栈：新页面 add 到容器、原栈顶 hide，并 addToBackStack。被盖住的页面保持存活：
 *   旧页面靠 onHiddenChanged 在重新显示时刷新，hide/show 能保留这套语义；出栈的页面才销毁。
 * - 出栈：[render] 发现栈变短时 popBackStack；系统返回（含预测返回）由 FragmentManager 自己弹出，
 *   再由回退栈监听回写 ViewModel（[onPopped]，参数是弹出后剩下的层数），两边只在不一致时才动手，不会互相触发循环。
 * - 每个页面的 NavTarget 存在 arguments 里，Activity 重建、进程恢复后按它比对，不重复入栈。
 * - 转场用 [PageSlideTransition]（AndroidX Transition，可 seek），系统关闭动画时不设转场。
 */
class PageStackNavigator(
    private val activity: FragmentActivity,
    @IdRes private val containerId: Int,
    private val onPopped: (remainingEntries: Int) -> Unit
) {
    private val fragmentManager: FragmentManager get() = activity.supportFragmentManager

    /** render 自己发起的弹栈不回写 ViewModel：它本来就是按 ViewModel 的栈在改。 */
    private var rendering = false

    /**
     * 正在把 FragmentManager 的弹栈回写 ViewModel。此时 FragmentManager 还在执行事务或预测返回的收尾，
     * 而栈的收集方跑在 Main.immediate 上会同步回到 [render]；重入会抛异常或打断收尾，所以这期间的 render 推迟一帧。
     */
    private var reportingPop = false
    private var deferredStack: NavStack? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    init {
        fragmentManager.addOnBackStackChangedListener(object : FragmentManager.OnBackStackChangedListener {
            override fun onBackStackChanged() {
                if (!rendering) reportPopped(fragmentManager.backStackEntryCount)
            }

            // 预测返回（含 API 34+ 的返回键）只在开始时回调 onBackStackChanged，那时计数还包含正在退出的页面；
            // 真正提交时只回调这里，所以按退出页面自己的序号回写，取消手势则什么都不回写。
            override fun onBackStackChangeCommitted(fragment: Fragment, pop: Boolean) {
                if (rendering || !pop || !fragment.isRemoving) return
                entryIndexOf(fragment)?.let(::reportPopped)
            }
        })
        // 进程恢复时页面由系统重新创建，转场对象不会保存，按标签补回。
        fragmentManager.registerFragmentLifecycleCallbacks(object : FragmentManager.FragmentLifecycleCallbacks() {
            override fun onFragmentPreCreated(fm: FragmentManager, f: Fragment, savedInstanceState: Bundle?) {
                val tag = f.tag ?: return
                if (tag == TAG_ROOT || tag.startsWith(ENTRY_TAG_PREFIX)) applyTransitions(f, isEntry = tag != TAG_ROOT)
            }
        }, false)
    }

    /** 当前栈顶页面。 */
    val topFragment: Fragment?
        get() {
            val count = fragmentManager.backStackEntryCount
            return if (count == 0) fragmentManager.findFragmentByTag(TAG_ROOT)
            else fragmentManager.findFragmentByTag(entryTag(count - 1))
        }

    /**
     * 让 FragmentManager 与 [stack] 一致。状态已保存（Activity 在后台）时跳过，
     * 回到前台后收集方会再次拿到最新的栈并补上。
     */
    fun render(stack: NavStack) {
        if (reportingPop) {
            val scheduled = deferredStack != null
            deferredStack = stack
            if (!scheduled) mainHandler.post { deferredStack?.let { deferredStack = null; render(it) } }
            return
        }
        // 直接渲染了更新的栈，之前推迟的那次就不用再做。
        deferredStack = null
        val fm = fragmentManager
        if (fm.isStateSaved || fm.isDestroyed) return
        rendering = true
        try {
            // 系统返回等外部事务可能还没执行，先落地再比对。
            fm.executePendingTransactions()
            reconcile(stack)
            // 本次的弹栈和入栈在标记期间同步执行完，回退栈监听不会把中间状态回写 ViewModel。
            fm.executePendingTransactions()
        } finally {
            rendering = false
        }
    }

    private fun reportPopped(remainingEntries: Int) {
        reportingPop = true
        try {
            onPopped(remainingEntries)
        } finally {
            reportingPop = false
        }
    }

    private fun reconcile(stack: NavStack) {
        val fm = fragmentManager
        val root = fm.findFragmentByTag(TAG_ROOT)
        if (root == null || targetOf(root) != stack.root) {
            replaceRoot(stack)
            return
        }

        val existing = (0 until fm.backStackEntryCount).map { fm.findFragmentByTag(entryTag(it)) }
        var kept = 0
        while (kept < existing.size && kept < stack.entries.size &&
            existing[kept]?.let(::targetOf) == stack.entries[kept]) {
            kept++
        }
        // Activity 旋转、换主题或配置变化重建时，已恢复的 Fragment 不会触发 onFragmentPreCreated；
        // 在此为保留的根页面与二级页面补回转场，保证预测返回和滑出动画不丢失。
        ensureTransitions(root, isEntry = false)
        for (index in 0 until kept) {
            existing[index]?.let { ensureTransitions(it, isEntry = true) }
        }
        if (kept < existing.size) {
            fm.popBackStack(entryTag(kept), FragmentManager.POP_BACK_STACK_INCLUSIVE)
        }
        var below: Fragment = if (kept == 0) root else existing[kept - 1] ?: root
        for (index in kept until stack.entries.size) {
            below = push(stack.entries[index], index, below)
        }
    }

    private fun replaceRoot(stack: NavStack) {
        val fm = fragmentManager
        if (fm.backStackEntryCount > 0) {
            fm.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        }
        val newRoot = instantiate(stack.root)
        applyTransitions(newRoot, isEntry = false)
        fm.beginTransaction()
            .setReorderingAllowed(true)
            .replace(containerId, newRoot, TAG_ROOT)
            .commitNow()
        var below: Fragment = newRoot
        stack.entries.forEachIndexed { index, target -> below = push(target, index, below) }
    }

    private fun push(target: NavTarget, index: Int, below: Fragment): Fragment {
        val page = instantiate(target)
        applyTransitions(page, isEntry = true)
        applyTransitions(below, isEntry = below.tag != TAG_ROOT)
        fragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .hide(below)
            .add(containerId, page, entryTag(index))
            .addToBackStack(entryTag(index))
            .commit()
        return page
    }

    /** 仅在转场缺失或动画开关变化时重新设置，避免常规刷新重复分配转场对象。 */
    private fun ensureTransitions(fragment: Fragment, isEntry: Boolean) {
        val animate = BabyCareMotion.areAnimationsEnabled(activity)
        val hasUnderlay = fragment.exitTransition is PageSlideTransition && fragment.reenterTransition is PageSlideTransition
        val hasEntry = !isEntry || (fragment.enterTransition is PageSlideTransition && fragment.returnTransition is PageSlideTransition)
        if (animate == (hasUnderlay && hasEntry)) return
        applyTransitions(fragment, isEntry)
    }

    /** 入栈页面整页滑入滑出；任何页面被盖住时错开一小段。系统关闭动画时都不设。 */
    private fun applyTransitions(fragment: Fragment, isEntry: Boolean) {
        val animate = BabyCareMotion.areAnimationsEnabled(activity)
        fragment.enterTransition = if (animate && isEntry) PageSlideTransition(1f) else null
        fragment.returnTransition = if (animate && isEntry) PageSlideTransition(1f) else null
        fragment.exitTransition = if (animate) PageSlideTransition(PageSlideTransition.UNDERLAY_FRACTION) else null
        fragment.reenterTransition = if (animate) PageSlideTransition(PageSlideTransition.UNDERLAY_FRACTION) else null
    }

    private fun instantiate(target: NavTarget): Fragment {
        val fragment = fragmentManager.fragmentFactory.instantiate(activity.classLoader, target.fragmentClass.name)
        fragment.arguments = (fragment.arguments ?: Bundle()).apply { putSerializable(ARG_NAV_TARGET, target) }
        return fragment
    }

    companion object {
        private const val TAG_ROOT = "nav_root"
        private const val ENTRY_TAG_PREFIX = "nav_entry_"
        private const val ARG_NAV_TARGET = "nav_target"

        private fun entryTag(index: Int) = "$ENTRY_TAG_PREFIX$index"

        private fun entryIndexOf(fragment: Fragment): Int? =
            fragment.tag?.takeIf { it.startsWith(ENTRY_TAG_PREFIX) }?.removePrefix(ENTRY_TAG_PREFIX)?.toIntOrNull()

        /** 页面自己的导航目标（入栈时写进 arguments）。新页面应读它，而不是读 MainViewModel 的栈顶。 */
        fun targetOf(fragment: Fragment): NavTarget? = fragment.arguments?.let {
            BundleCompat.getSerializable(it, ARG_NAV_TARGET, NavTarget::class.java)
        }
    }
}
