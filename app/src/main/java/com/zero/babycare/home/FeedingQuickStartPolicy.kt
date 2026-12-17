package com.zero.babycare.home

import com.zero.babydata.entity.FeedingType

/**
 * 「开始喂奶」的分发规则：首页「喂奶」行的「+」在用，之后的小组件、磁贴、快捷方式和提醒按钮也按它分发，
 * 保证各入口行为一致。
 *
 * 上次是母乳或混合 → 选左 / 右后开始计时；配方奶、辅食、其他不计时 → 打开对应表单；
 * 从没记过喂奶按母乳处理；已有没结束的喂奶计时 → 回到那条计时，不再开第二条。
 */
internal object FeedingQuickStartPolicy {

    sealed interface Action {
        /** 选左 / 右后开始计时，[feedingType] 沿用上次的母乳或混合 */
        data class ChooseSide(val feedingType: Int) : Action

        /** 打开喂奶表单并预选这种方式 */
        data class OpenForm(val feedingType: Int) : Action

        /** 已有没结束的喂奶计时，打开它的计时页 */
        data object ResumeTimer : Action
    }

    fun resolve(lastFeedingType: Int?, hasFeedingTimer: Boolean): Action {
        if (hasFeedingTimer) return Action.ResumeTimer
        return when (val type = lastFeedingType ?: FeedingType.BREAST.type) {
            FeedingType.BREAST.type, FeedingType.MIXED.type -> Action.ChooseSide(type)
            else -> Action.OpenForm(type)
        }
    }
}
