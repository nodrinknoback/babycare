package com.zero.babycare.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateUtils
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import com.blankj.utilcode.util.AppUtils
import com.zero.babycare.MainViewModel
import com.zero.babycare.R
import com.zero.babycare.databinding.FragmentSettingsBinding
import com.zero.babycare.navigation.BackPressHandler
import com.zero.babycare.navigation.NavTarget
import com.zero.babycare.reminder.ReminderNotifier
import com.zero.babycare.theme.ThemeSwitchTransition
import com.zero.common.ext.launchInLifecycle
import com.zero.common.theme.DarkModeSetting
import com.zero.common.theme.ThemeManager
import com.zero.components.base.BaseFragment
import com.zero.components.base.applyNavigationBarPadding
import com.zero.components.dialog.BabyCareAlertDialog
import com.zero.components.dialog.BabyCareChoiceSheet
import com.zero.components.dialog.BabyCareDialogHandle
import com.zero.components.dialog.BabyCareTextSheet
import com.zero.components.dialog.ChoiceOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * 设置：外观（主题色、深色模式、语言、深夜护眼调光）、锁屏与通知（锁屏实时计时、显示名字、唯一的提醒开关）、
 * 记录（单位面板）、数据（备份与恢复）、关于（隐私政策、开源许可、版本）。
 *
 * 页面只渲染 [SettingsViewModel] 的状态并转发点击；主题色和深色变化需要重建 Activity，
 * 由这里截图后交给 [ThemeSwitchTransition] 淡出，页面栈随 SavedStateHandle 恢复，重建后仍停在设置页。
 */
class SettingsFragment : BaseFragment<FragmentSettingsBinding>(), BackPressHandler {

    companion object {
        fun create(): SettingsFragment = SettingsFragment()
    }

    private val vm by viewModels<SettingsViewModel>()
    private val mainVm by activityViewModels<MainViewModel>()
    private var sheet: BabyCareDialogHandle? = null

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            // 通知权限结果决定是否真正开启提醒，避免无权限时「假开启」。
            if (granted && ReminderNotifier.canPostNotifications(requireContext())) {
                vm.setReminderEnabled(true)
            } else {
                render(vm.settingsState.value)
                showNotificationSettingsDialog()
            }
        }

    override fun initView(view: View, savedInstanceState: Bundle?) {
        super.initView(view, savedInstanceState)
        // Edge-to-edge：贴到屏幕底部的内容让出导航栏高度，滚动内容可以滑到导航栏后面。
        binding.scrollSettings.applyNavigationBarPadding()
        binding.toolbar.title = getString(com.zero.common.R.string.settings)
        binding.toolbar.showBackButton { mainVm.navigateBack() }
        binding.toolbar.hideAction()
        binding.toolbar.bindLargeTitle(binding.tvLargeTitle, binding.scrollSettings)
        setupRows()
    }

    override fun initData(view: View, savedInstanceState: Bundle?) {
        super.initData(view, savedInstanceState)
        launchInLifecycle {
            vm.settingsState.collect(::render)
        }
    }

    override fun onResume() {
        super.onResume()
        // 从系统通知设置、备份页返回后重读：提醒的权限说明和「上次导出」可能变了。
        vm.reload()
    }

    override fun onDestroyView() {
        sheet?.dismiss()
        sheet = null
        super.onDestroyView()
    }

    private fun setupRows() {
        binding.rowThemeColor.setOnClickListener { showThemeColorPicker() }
        binding.rowDarkMode.setOnClickListener { showDarkModePicker() }
        binding.rowLanguage.setOnClickListener { showLanguagePicker() }
        binding.rowNightDimming.onCheckedChange = vm::setNightDimmingEnabled
        binding.rowDimmingPeriod.setOnClickListener { showDimmingPeriodSheet() }
        binding.rowLiveTimer.onCheckedChange = vm::setLiveTimerEnabled
        binding.rowShowName.onCheckedChange = vm::setShowNameOutside
        binding.rowReminder.onCheckedChange = ::handleReminderToggle
        binding.rowUnits.setOnClickListener { showUnitsSheet() }
        binding.rowBackup.setOnClickListener { mainVm.navigateTo(NavTarget.Backup()) }
        binding.rowPrivacy.setOnClickListener {
            showSheet(BabyCareTextSheet.show(requireContext(), getString(com.zero.common.R.string.privacy_policy_title),
                getString(com.zero.common.R.string.privacy_policy_body)))
        }
        binding.rowLicenses.setOnClickListener { showLicenses() }
        binding.rowVersion.value = AppUtils.getAppVersionName()
        // 版本行只读：读屏能读到，但不是按钮。
        binding.rowVersion.isClickable = false
        binding.rowVersion.foreground = null
    }

    private fun render(state: SettingsUiState) {
        binding.rowThemeColor.value = themeColorLabel(state.themeColor)
        binding.rowDarkMode.value = getString(darkModeLabel(state.darkMode))
        binding.rowLanguage.value = getString(state.languageOption.labelResId)
        binding.rowNightDimming.isChecked = state.nightDimmingEnabled
        binding.rowDimmingPeriod.isEnabled = state.nightDimmingEnabled
        binding.rowDimmingPeriod.value = periodLabel(state.dimmingStartMinutes, state.dimmingEndMinutes)
        binding.rowLiveTimer.isChecked = state.liveTimerEnabled
        binding.rowShowName.isChecked = state.showNameOutside
        // 打开了但系统通知被关掉时如实说明，开关保持用户的选择。
        val blocked = state.reminderEnabled && !ReminderNotifier.canPostNotifications(requireContext())
        binding.rowReminder.isChecked = state.reminderEnabled
        binding.rowReminder.subtitle = getString(
            if (blocked) com.zero.common.R.string.settings_notifications_blocked
            else com.zero.common.R.string.settings_reminder_switch_summary
        )
        binding.rowUnits.value = listOf(state.feedingUnit.labelResId, state.weightUnit.labelResId, state.heightUnit.labelResId)
            .joinToString(getString(com.zero.common.R.string.list_separator_dot)) { getString(it) }
        binding.rowBackup.subtitle = state.lastBackupExportAt?.let {
            getString(com.zero.common.R.string.backup_last_export_format, DateUtils.formatDateTime(requireContext(), it,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH))
        } ?: getString(com.zero.common.R.string.backup_never_exported)
    }

    // ==================== 外观 ====================

    private fun themeColorLabel(color: ThemeManager.ThemeColor?): String = getString(when (color) {
        null -> R.string.theme_color_follow_gender
        ThemeManager.ThemeColor.OCEAN -> R.string.theme_color_ocean
        ThemeManager.ThemeColor.ROSE -> R.string.theme_color_rose
        ThemeManager.ThemeColor.SAGE -> R.string.theme_color_sage
        ThemeManager.ThemeColor.GRAPHITE -> R.string.theme_color_graphite
    })

    private fun darkModeLabel(mode: DarkModeSetting.Mode): Int = when (mode) {
        DarkModeSetting.Mode.SYSTEM -> R.string.dark_mode_system
        DarkModeSetting.Mode.LIGHT -> R.string.dark_mode_light
        DarkModeSetting.Mode.DARK -> R.string.dark_mode_dark
    }

    private fun showThemeColorPicker() {
        // 选项值包一层：「跟随宝宝性别」是 null，和面板「没有指定选中项」的默认值区分开。
        val options = listOf<ThemeManager.ThemeColor?>(null) + ThemeManager.ThemeColor.entries
        showSheet(BabyCareChoiceSheet.show(
            context = requireContext(),
            title = getString(R.string.settings_theme_color),
            options = options.map { ChoiceOption(ThemeChoice(it), themeColorLabel(it)) },
            selectedValue = ThemeChoice(vm.settingsState.value.themeColor),
            onSelected = { choice ->
                if (choice.color == vm.settingsState.value.themeColor) return@show
                vm.setThemeColor(choice.color)
                // 颜色真的变了才重建；跟随性别时按当前宝宝解析。
                if (ThemeManager.updateAppliedColor(mainVm.currentBaby.value?.gender)) {
                    ThemeSwitchTransition.recreateWithFade(requireActivity())
                }
            }
        ))
    }

    private fun showDarkModePicker() {
        showSheet(BabyCareChoiceSheet.show(
            context = requireContext(),
            title = getString(R.string.settings_dark_mode),
            options = DarkModeSetting.Mode.entries.map { ChoiceOption(it, getString(darkModeLabel(it))) },
            selectedValue = vm.settingsState.value.darkMode,
            onSelected = { mode ->
                if (mode == vm.settingsState.value.darkMode) return@show
                val nightNow = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
                // 深浅真的会变时，系统会重建 Activity：先截图，新 Activity 盖上它再淡出。
                if (DarkModeSetting.resolvesToNight(mode) != nightNow) {
                    ThemeSwitchTransition.captureForRecreate(requireActivity())
                }
                vm.setDarkMode(mode)
            }
        ))
    }

    private fun showLanguagePicker() {
        val current = vm.settingsState.value.languageOption
        showSheet(BabyCareChoiceSheet.show(
            context = requireContext(),
            title = getString(com.zero.common.R.string.settings_language),
            options = LanguageOption.entries.map { ChoiceOption(it, getString(it.labelResId)) },
            selectedValue = current,
            onSelected = { selected -> if (selected != current) vm.setLanguage(selected) }
        ))
    }

    private fun showDimmingPeriodSheet() {
        val state = vm.settingsState.value
        if (!state.nightDimmingEnabled) return
        showSheet(NightDimmingSheet.show(
            context = requireContext(),
            startMinutes = state.dimmingStartMinutes,
            endMinutes = state.dimmingEndMinutes,
            formatMinutes = ::formatMinutes,
            onChanged = vm::setDimmingPeriod
        ))
    }

    private fun periodLabel(start: Int, end: Int): String =
        if (start == end) getString(R.string.night_dimming_all_day)
        else getString(com.zero.common.R.string.time_range_format, formatMinutes(start), formatMinutes(end))

    /** 按系统的 12 / 24 小时制格式化一天中的某个时刻。 */
    private fun formatMinutes(minutes: Int): String {
        val time = LocalTime.of(minutes / 60, minutes % 60)
        return if (android.text.format.DateFormat.is24HourFormat(requireContext())) {
            time.format(DateTimeFormatter.ofPattern("HH:mm"))
        } else {
            time.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
        }
    }

    // ==================== 锁屏与通知 ====================

    /** 提醒开关：没有通知权限时先申请，系统通知被关掉时引导去系统设置，避免「假开启」。 */
    private fun handleReminderToggle(enabled: Boolean) {
        if (!enabled) {
            vm.setReminderEnabled(false)
            return
        }
        // 开关先回到真实状态，权限结果出来后再由状态刷新。
        binding.rowReminder.isChecked = vm.settingsState.value.reminderEnabled
        when {
            !hasNotificationPermission() -> requestNotificationPermission()
            !ReminderNotifier.canPostNotifications(requireContext()) -> showNotificationSettingsDialog()
            else -> vm.setReminderEnabled(true)
        }
    }

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
            // 用户拒绝过一次：先说明用途，再交给系统弹窗。
            showSheet(BabyCareAlertDialog.showConfirm(
                context = requireContext(),
                title = getString(com.zero.common.R.string.settings_reminder_switch_title),
                content = getString(com.zero.common.R.string.settings_notification_permission_rationale),
                confirmText = getString(com.zero.common.R.string.notification_allow_action),
                onConfirm = { notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
            ))
        } else {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** 系统总开关、渠道关闭或永久拒绝都给一个能恢复的入口。 */
    private fun showNotificationSettingsDialog() {
        showSheet(BabyCareAlertDialog.showConfirm(
            context = requireContext(),
            title = getString(com.zero.common.R.string.settings_reminder_switch_title),
            content = getString(com.zero.common.R.string.settings_notifications_blocked),
            confirmText = getString(com.zero.common.R.string.settings_open_notification_settings),
            onConfirm = { startActivity(notificationSettingsIntent()) }
        ))
    }

    private fun notificationSettingsIntent(): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:${requireContext().packageName}"))
        }

    // ==================== 记录、关于 ====================

    private fun showUnitsSheet() {
        showSheet(UnitsSheet.show(
            context = requireContext(),
            state = vm.settingsState.value,
            onFeeding = vm::setFeedingUnit,
            onWeight = vm::setWeightUnit,
            onHeight = vm::setHeightUnit
        ))
    }

    /** 开源许可：一句致谢（随语言）+ 许可原文（英文，随安装包提供）。 */
    private fun showLicenses() {
        val context = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            val notices = withContext(Dispatchers.IO) {
                LICENSE_ASSETS.joinToString("\n\n") { name ->
                    runCatching { context.assets.open(name).bufferedReader().use { it.readText().trim() } }.getOrDefault("")
                }
            }
            showSheet(BabyCareTextSheet.show(context, getString(R.string.settings_licenses),
                getString(R.string.licenses_intro) + "\n\n" + notices))
        }
    }

    private fun showSheet(handle: BabyCareDialogHandle) {
        sheet?.dismiss()
        sheet = handle
    }

    /** 返回只是回到上一页，交给页面栈弹出，预测返回才能跟手。 */
    override fun interceptsSystemBack(): Boolean = false

    override fun onSystemBackPressed(): Boolean {
        mainVm.navigateBack()
        return true
    }

    /** 选项面板的值：包一层让「跟随宝宝性别」（null）也能参与选中比较。 */
    private data class ThemeChoice(val color: ThemeManager.ThemeColor?)
}

private val LICENSE_ASSETS = listOf("licenses/lucide.txt", "licenses/third_party.txt")
