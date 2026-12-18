package com.zero.babycare.settings

import androidx.annotation.StringRes
import com.zero.common.mmkv.MMKVKeys
import com.zero.common.mmkv.MMKVStore
import com.zero.components.base.vm.BaseViewModel
import com.zero.babycare.reminder.ReminderNotifier
import com.zero.babycare.reminder.ReminderScheduler
import com.zero.babycare.outside.OutsideSurfaces
import com.zero.babycare.outside.TimerNotifications
import com.zero.babycare.outside.TimerNotifier
import com.blankj.utilcode.util.Utils
import com.zero.common.theme.DarkModeSetting
import com.zero.common.theme.NightDimmingSetting
import com.zero.common.theme.ThemeManager
import com.zero.common.util.LanguageManager
import com.zero.common.util.OutsideDisplaySetting
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 设置页 ViewModel
 * 负责读取与持久化轻量设置项，避免 View 层直接操作存储。
 * 主题色、深色模式的「生效」（重建 Activity）由页面在拿到新状态后处理，这里只保存。
 */
class SettingsViewModel : BaseViewModel() {

    private val _settingsState = MutableStateFlow(loadState())
    val settingsState: StateFlow<SettingsUiState> = _settingsState

    /**
     * 读取本地缓存并构建 UI 状态
     */
    private fun loadState(): SettingsUiState {
        val app = Utils.getApp()
        // 提醒必须由用户明确开启，首次安装不主动调度或发送通知。
        val reminderEnabled = MMKVStore.getBoolean(MMKVKeys.SETTINGS_REMINDER_ENABLED, false)
        return SettingsUiState(
            reminderEnabled = reminderEnabled,
            reminderCanPost = ReminderNotifier.canPostNotifications(app),
            liveTimerCanPost = TimerNotifier.canPost(app),
            feedingUnit = FeedingUnit.fromValue(MMKVStore.getString(MMKVKeys.SETTINGS_FEEDING_UNIT, null)),
            weightUnit = WeightUnit.fromValue(MMKVStore.getString(MMKVKeys.SETTINGS_WEIGHT_UNIT, null)),
            heightUnit = HeightUnit.fromValue(MMKVStore.getString(MMKVKeys.SETTINGS_HEIGHT_UNIT, null)),
            languageOption = LanguageOption.fromValue(LanguageManager.getSavedLanguage()),
            themeColor = ThemeManager.getFixedColor(),
            darkMode = DarkModeSetting.get(),
            nightDimmingEnabled = NightDimmingSetting.isEnabled(),
            dimmingStartMinutes = NightDimmingSetting.startMinutes(),
            dimmingEndMinutes = NightDimmingSetting.endMinutes(),
            liveTimerEnabled = OutsideDisplaySetting.isLiveTimerEnabled(),
            showNameOutside = OutsideDisplaySetting.isShowNameEnabled(),
            lastBackupExportAt = MMKVStore.getLong(MMKVKeys.SETTINGS_BACKUP_LAST_EXPORT_AT, 0L).takeIf { it > 0L }
        )
    }

    /** 从备份页返回时刷新「上次导出」，从系统设置返回时刷新提醒的权限说明。 */
    fun reload() {
        _settingsState.value = loadState()
    }

    /**
     * 更新提醒开关
     */
    fun setReminderEnabled(enabled: Boolean) {
        val app = Utils.getApp()
        // 保存并重新规划一次，避免 View 层直接操作系统服务
        ReminderScheduler.setEnabled(app, enabled)
        _settingsState.value = _settingsState.value.copy(
            reminderEnabled = enabled,
            reminderCanPost = ReminderNotifier.canPostNotifications(app)
        )
    }

    fun setFeedingUnit(unit: FeedingUnit) {
        MMKVStore.put(MMKVKeys.SETTINGS_FEEDING_UNIT, unit.storeValue)
        _settingsState.value = _settingsState.value.copy(feedingUnit = unit)
        // 小组件和磁贴里会展示今日奶量，切换 ml / oz 后立即重画外部入口。
        OutsideSurfaces.refresh()
    }

    fun setWeightUnit(unit: WeightUnit) {
        MMKVStore.put(MMKVKeys.SETTINGS_WEIGHT_UNIT, unit.storeValue)
        _settingsState.value = _settingsState.value.copy(weightUnit = unit)
    }

    fun setHeightUnit(unit: HeightUnit) {
        MMKVStore.put(MMKVKeys.SETTINGS_HEIGHT_UNIT, unit.storeValue)
        _settingsState.value = _settingsState.value.copy(heightUnit = unit)
    }

    fun setLanguage(option: LanguageOption) {
        LanguageManager.updateLanguage(option.storeValue)
        _settingsState.value = _settingsState.value.copy(languageOption = option)
    }

    /** 主题色：null 表示跟随宝宝性别。 */
    fun setThemeColor(color: ThemeManager.ThemeColor?) {
        ThemeManager.setFixedColor(color)
        _settingsState.value = _settingsState.value.copy(themeColor = color)
    }

    /** 深色设置写入后立即生效，深浅真的变了时由系统或 AppCompat 重建 Activity。 */
    fun setDarkMode(mode: DarkModeSetting.Mode) {
        DarkModeSetting.set(Utils.getApp(), mode)
        _settingsState.value = _settingsState.value.copy(darkMode = mode)
    }

    fun setNightDimmingEnabled(enabled: Boolean) {
        NightDimmingSetting.setEnabled(enabled)
        _settingsState.value = _settingsState.value.copy(nightDimmingEnabled = enabled)
    }

    fun setDimmingPeriod(startMinutes: Int, endMinutes: Int) {
        NightDimmingSetting.setPeriod(startMinutes, endMinutes)
        _settingsState.value = _settingsState.value.copy(
            dimmingStartMinutes = NightDimmingSetting.startMinutes(),
            dimmingEndMinutes = NightDimmingSetting.endMinutes()
        )
    }

    fun setLiveTimerEnabled(enabled: Boolean) {
        OutsideDisplaySetting.setLiveTimerEnabled(enabled)
        _settingsState.value = _settingsState.value.copy(
            liveTimerEnabled = enabled,
            liveTimerCanPost = TimerNotifier.canPost(Utils.getApp())
        )
        // 关掉后撤掉全部计时通知，打开后按 Room 补发
        TimerNotifications.refresh()
    }

    fun setShowNameOutside(enabled: Boolean) {
        OutsideDisplaySetting.setShowNameEnabled(enabled)
        _settingsState.value = _settingsState.value.copy(showNameOutside = enabled)
        // 计时通知的标题、小组件第一行和磁贴副标题立刻加上或去掉名字
        TimerNotifications.refresh()
        OutsideSurfaces.refresh()
    }
}

/**
 * 设置页 UI 状态
 */
data class SettingsUiState(
    val reminderEnabled: Boolean,
    /** 系统总通知开关、权限及提醒渠道是否可用；纳入状态确保从系统设置返回后 StateFlow 必发变更。 */
    val reminderCanPost: Boolean,
    /** 锁屏实时计时渠道及通知权限是否可用。 */
    val liveTimerCanPost: Boolean,
    val feedingUnit: FeedingUnit,
    val weightUnit: WeightUnit,
    val heightUnit: HeightUnit,
    val languageOption: LanguageOption,
    /** null 表示跟随宝宝性别 */
    val themeColor: ThemeManager.ThemeColor?,
    val darkMode: DarkModeSetting.Mode,
    val nightDimmingEnabled: Boolean,
    val dimmingStartMinutes: Int,
    val dimmingEndMinutes: Int,
    val liveTimerEnabled: Boolean,
    val showNameOutside: Boolean,
    val lastBackupExportAt: Long?
)

/**
 * 语言选项
 */
enum class LanguageOption(@param:StringRes val labelResId: Int, val storeValue: String) {
    SYSTEM(com.zero.common.R.string.settings_language_system, LanguageManager.LANGUAGE_SYSTEM),
    ZH(com.zero.common.R.string.settings_language_zh, LanguageManager.LANGUAGE_ZH),
    EN(com.zero.common.R.string.settings_language_en, LanguageManager.LANGUAGE_EN);

    companion object {
        fun fromValue(value: String?): LanguageOption {
            return values().firstOrNull { it.storeValue == value } ?: SYSTEM
        }
    }
}

/**
 * 喂养单位枚举
 */
enum class FeedingUnit(@param:StringRes val labelResId: Int, val storeValue: String) {
    ML(com.zero.common.R.string.unit_ml_abbr, "ml"),
    OZ(com.zero.common.R.string.unit_oz_abbr, "oz");

    companion object {
        fun fromValue(value: String?): FeedingUnit {
            return values().firstOrNull { it.storeValue == value } ?: ML
        }
    }
}

/**
 * 体重单位枚举
 */
enum class WeightUnit(@param:StringRes val labelResId: Int, val storeValue: String) {
    KG(com.zero.common.R.string.weight_unit, "kg"),
    LB(com.zero.common.R.string.unit_lb_abbr, "lb");

    companion object {
        fun fromValue(value: String?): WeightUnit {
            return values().firstOrNull { it.storeValue == value } ?: KG
        }
    }
}

/**
 * 身高单位枚举
 */
enum class HeightUnit(@param:StringRes val labelResId: Int, val storeValue: String) {
    CM(com.zero.common.R.string.height_unit, "cm"),
    IN(com.zero.common.R.string.unit_in_abbr, "in");

    companion object {
        fun fromValue(value: String?): HeightUnit {
            return values().firstOrNull { it.storeValue == value } ?: CM
        }
    }
}
