package com.zero.babycare.onboarding

import com.zero.babycare.navigation.NavStack
import com.zero.babycare.navigation.NavTarget

/**
 * 首次启动的根页面规则：根页面跟着「有没有宝宝」走，页面自己不做跳转。
 *
 * - 没有宝宝：根页面是欢迎页（首次安装、删掉最后一个宝宝后）；已在欢迎页时保留上面的「添加宝宝」等页面。
 * - 有了第一个宝宝（新建或从备份恢复）且还停在欢迎页：通知没开先到「开启通知」，开着就直接到首页。
 * - 其余情况不动，「开启通知」页由用户点按钮后调用 MainViewModel.finishOnboarding 离开。
 */
internal object OnboardingFlow {

    /** [notificationsEnabled] 只在离开欢迎页时才查询（读系统服务）。 */
    fun resolve(stack: NavStack, hasBabies: Boolean, notificationsEnabled: () -> Boolean): NavStack = when {
        !hasBabies && stack.root != NavTarget.Welcome -> NavStack(NavTarget.Welcome)
        hasBabies && stack.root == NavTarget.Welcome ->
            NavStack(if (notificationsEnabled()) NavTarget.Dashboard else NavTarget.NotificationSetup)
        else -> stack
    }
}
