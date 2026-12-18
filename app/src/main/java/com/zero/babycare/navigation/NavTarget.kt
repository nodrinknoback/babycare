package com.zero.babycare.navigation

import androidx.fragment.app.Fragment
import com.zero.babycare.babyinfo.UpdateInfoFragment
import com.zero.babycare.growth.GrowthFragment
import com.zero.babycare.home.DashboardFragment
import com.zero.babycare.home.record.FeedingRecordFragment
import com.zero.babycare.home.record.SleepRecordFragment
import com.zero.babycare.home.record.event.EventRecordFragment
import com.zero.babycare.onboarding.NotificationSetupFragment
import com.zero.babycare.onboarding.WelcomeFragment
import com.zero.babycare.settings.SettingsFragment
import com.zero.babycare.settings.backup.BackupFragment
import com.zero.babycare.statistics.StatisticsFragment
import java.io.Serializable

/**
 * 导航目标定义
 * 使用 sealed class 实现类型安全的导航参数传递
 */
sealed class NavTarget : Serializable {
    
    /** 获取对应的 Fragment 类 */
    abstract val fragmentClass: Class<out Fragment>

    /**
     * 判断两个导航目标是否指向同一页面实例，忽略嵌套的 returnTarget，
     * 避免多跳后再次导航到 Statistics/Settings/Backup 时在栈中压入重复实例。
     */
    fun sameDestination(other: NavTarget): Boolean = when (this) {
        Dashboard, Welcome, NotificationSetup, Growth -> this == other
        is Statistics -> other is Statistics
        is Settings -> other is Settings
        is Backup -> other is Backup
        is FeedingRecord -> other is FeedingRecord && editRecordId == other.editRecordId
        is SleepRecord -> other is SleepRecord && editRecordId == other.editRecordId
        is EventRecord -> other is EventRecord && eventType == other.eventType && editRecordId == other.editRecordId
        is BabyInfo -> other is BabyInfo && mode == other.mode && babyId == other.babyId && onboarding == other.onboarding
    }

    /** 概况页 */
    data object Dashboard : NavTarget() {
        override val fragmentClass = DashboardFragment::class.java
    }

    /** 首次启动第 ① 步：没有宝宝时的根页面（创建宝宝 / 从文件恢复）。 */
    data object Welcome : NavTarget() {
        override val fragmentClass = WelcomeFragment::class.java
    }

    /** 首次启动第 ③ 步：有了第一个宝宝、通知还没开时的根页面。 */
    data object NotificationSetup : NavTarget() {
        override val fragmentClass = NotificationSetupFragment::class.java
    }

    /** 数据统计页 */
    data class Statistics(
        val returnTarget: NavTarget? = null
    ) : NavTarget() {
        override val fragmentClass = StatisticsFragment::class.java
    }

    /**
     * 成长页（抽屉「成长」）：WHO 百分位曲线和测量记录。
     * 补填性别 / 生日时从这里进资料页，保存后退回这里刷新百分位带。
     */
    data object Growth : NavTarget() {
        override val fragmentClass = GrowthFragment::class.java
    }

    /**
     * 喂养记录页
     * @param preSelectedType 新建时预选的喂养方式（FeedingType.type），首页「+」按上次方式打开；编辑或恢复计时时忽略
     */
    data class FeedingRecord(
        val editRecordId: Int? = null,
        val returnTarget: NavTarget? = null,
        val preSelectedType: Int? = null
    ) : NavTarget() {
        override val fragmentClass = FeedingRecordFragment::class.java
    }

    /** 睡眠记录页 */
    data class SleepRecord(
        val editRecordId: Int? = null,
        val returnTarget: NavTarget? = null
    ) : NavTarget() {
        override val fragmentClass = SleepRecordFragment::class.java
    }

    /**
     * 活动 / 护理计时页（6 种 EventType.hasDuration 的活动）；其余记录在「其他记录」的小表单里记，不进页面。
     * @param eventType 哪一种活动：新建时必填（每种一个计时槽位），编辑时以记录本身的类型为准
     */
    data class EventRecord(
        val eventType: Int? = null,
        val editRecordId: Int? = null,
        val returnTarget: NavTarget? = null
    ) : NavTarget() {
        override val fragmentClass = EventRecordFragment::class.java
    }

    /**
     * 设置页
     * @param returnTarget 返回目标页面（默认 Dashboard）
     */
    data class Settings(
        val returnTarget: NavTarget? = null
    ) : NavTarget() {
        override val fragmentClass = SettingsFragment::class.java
    }

    /**
     * 数据备份页
     * @param returnTarget 返回目标页面（默认 Settings）
     */
    data class Backup(
        val returnTarget: NavTarget? = null
    ) : NavTarget() {
        override val fragmentClass = BackupFragment::class.java
    }

    /**
     * 宝宝信息页
     * @param mode 页面模式：创建/编辑
     * @param babyId 编辑模式时的宝宝ID（创建模式为 null）
     * @param returnTarget 完成后返回的目标页面（默认 Dashboard）
     */
    data class BabyInfo(
        val mode: Mode,
        val babyId: Int? = null,
        val returnTarget: NavTarget = Dashboard,
        /** 首次启动第 ② 步：显示步骤进度、出生档案默认折叠，保存后由根页面规则带到下一步。 */
        val onboarding: Boolean = false
    ) : NavTarget() {
        override val fragmentClass = UpdateInfoFragment::class.java

        enum class Mode {
            /** 创建新宝宝 */
            CREATE,
            /** 编辑现有宝宝 */
            EDIT
        }

        companion object {
            /** 创建模式 */
            fun create(returnTarget: NavTarget = Dashboard) = BabyInfo(Mode.CREATE, returnTarget = returnTarget)

            /** 首次启动里的「添加宝宝」：从欢迎页进入，返回回到欢迎页。 */
            fun onboarding() = BabyInfo(Mode.CREATE, returnTarget = Welcome, onboarding = true)
            
            /** 编辑模式 */
            fun edit(babyId: Int, returnTarget: NavTarget = Dashboard) = BabyInfo(Mode.EDIT, babyId, returnTarget)
        }
    }
}
