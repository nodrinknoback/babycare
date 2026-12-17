package com.zero.babycare.navigation

import androidx.fragment.app.Fragment
import com.zero.babycare.MainActivity
import com.zero.components.widget.BaseToolbar

/**
 * 顶层视图（统计、成长、数据备份、设置）的返回键。
 *
 * 抽屉常驻（窗口宽度 ≥840dp）时，处在栈里第一层的顶层视图和「今天」是侧栏里的同级视图：不显示返回键，
 * 系统返回仍回到「今天」；从别的页面里打开（栈更深）或侧滑抽屉形态时照常显示。
 * 窗口跨过 840dp 会重建 Activity，所以在页面创建时判断一次就够。
 */
internal fun BaseToolbar.showBackUnlessTopLevel(fragment: Fragment, stack: NavStack, onBack: () -> Unit) {
    val permanentDrawer = (fragment.activity as? MainActivity)?.permanentDrawer == true
    val target = PageStackNavigator.targetOf(fragment)
    if (permanentDrawer && target != null && stack.entries.firstOrNull() == target) hideLeftButton()
    else showBackButton(onBack)
}
