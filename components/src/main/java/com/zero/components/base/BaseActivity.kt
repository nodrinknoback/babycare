package com.zero.components.base

import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.annotation.IdRes
import androidx.core.view.ViewGroupCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.commit
import androidx.viewbinding.ViewBinding
import com.zero.common.theme.ThemeManager

abstract class BaseActivity<VB : ViewBinding> : BaseBindingActivity<VB>() {

    override fun onCreate(savedInstanceState: Bundle?) {
        // 应用主题 - 必须在 super.onCreate() 之前
        applyThemeIfNeeded()

        super.onCreate(savedInstanceState)
        setupSystemBars()
        KeyboardFocusRing.install(window)
        initView(savedInstanceState)
        initData(savedInstanceState)

    }

    abstract fun initView(savedInstanceState: Bundle?)

    abstract fun initData(savedInstanceState: Bundle?)

    fun addFragmentToView(fragment: Fragment, @IdRes containerViewId: Int) {

        supportFragmentManager.commit {
            setReorderingAllowed(true)
            add(containerViewId, fragment)
            addToBackStack(fragment.javaClass.simpleName)
        }
    }

    /**
     * 应用主题
     * 子类可以覆写此方法来自定义主题应用逻辑
     */
    protected open fun applyThemeIfNeeded() {
        ThemeManager.applyTheme(this)
    }

    /**
     * Edge-to-edge：状态栏透明、图标深浅跟随日夜间；手势导航条透明，三键导航保留系统半透明底。
     * inset 不再由根布局统一加 padding，而是各 View 自己处理（见 SystemBarInsets）。
     * API 29 及以下的 inset 分发会被先消费的兄弟 View 截断，installCompatInsetsDispatch 让它和 API 30+ 一致。
     */
    protected open fun setupSystemBars() {
        enableEdgeToEdge()
        ViewGroupCompat.installCompatInsetsDispatch(binding.root)
    }
}
