package com.zero.babycare.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import com.blankj.utilcode.util.AppUtils
import com.zero.babycare.MainViewModel
import com.zero.babycare.R
import com.zero.babycare.databinding.FragmentSettingsBinding
import com.zero.babycare.navigation.BackPressHandler
import com.zero.babycare.navigation.NavTarget
import com.zero.babycare.navigation.showBackUnlessTopLevel
import com.zero.babycare.outside.TimerNotifier
import com.zero.babycare.reminder.ReminderNotifier
import com.zero.babycare.theme.ThemeSwitchTransition
import com.zero.babycare.settings.backup.BackupTimeText
import com.zero.common.ext.launchInLifecycle
import com.zero.common.theme.DarkModeSetting
import com.zero.common.theme.ThemeManager
import com.zero.components.base.BaseFragment
import com.zero.components.base.applyNavigationBarPadding
import com.zero.components.dialog.BabyCareAlertDialog
import com.zero.components.dialog.BabyCareChoiceSheet
import com.zero.components.dialog.DialogRestorer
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
    // 页面上的面板和提示框：旋转、分屏重建后按记录重新弹出。
    private val dialogs = DialogRestorer()
    private enum class PermissionTarget { REMINDER, LIVE_TIMER }
    private var pendingPermissionTarget: PermissionTarget? = null
    private var loadingLicenses = false

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val target = pendingPermissionTarget ?: PermissionTarget.REMINDER
            pendingPermissionTarget = null
            val context = requireContext()
            // 通知权限结果决定是否真正开启提醒或锁屏实时计时，避免无权限时「假开启」。
            val allowed = granted && when (target) {
                PermissionTarget.REMINDER -> ReminderNotifier.canPostNotifications(context)
                PermissionTarget.LIVE_TIMER -> TimerNotifier.canPost(context)
            }
            if (allowed) {
                when (target) {
                    PermissionTarget.REMINDER -> vm.setReminderEnabled(true)
                    PermissionTarget.LIVE_TIMER -> vm.setLiveTimerEnabled(true)
                }
            } else {
                vm.reload()
                render(vm.settingsState.value)
                showNotificationSettingsDialog(target)
            }
        }

    override fun initView(view: View, savedInstanceState: Bundle?) {
        super.initView(view, savedInstanceState)
        // Edge-to-edge：贴到屏幕底部的内容让出导航栏高度，滚动内容可以滑到导航栏后面。
        binding.scrollSettings.applyNavigationBarPadding()
        binding.toolbar.title = getString(com.zero.common.R.string.settings)
        binding.toolbar.showBackUnlessTopLevel(this, mainVm.navStack.value) { mainVm.navigateBack() }
        binding.toolbar.hideAction()
        binding.toolbar.bindLargeTitle(binding.tvLargeTitle, binding.scrollSettings)
        setupRows()
        dialogs.restore(savedInstanceState, ::reopenDialog)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        dialogs.save(outState)
    }

    private fun reopenDialog(key: String, args: Bundle?) {
        when (key) {
            DIALOG_THEME_COLOR -> showThemeColorPicker()
            DIALOG_DARK_MODE -> showDarkModePicker()
            DIALOG_LANGUAGE -> showLanguagePicker()
            DIALOG_DIMMING -> showDimmingPeriodSheet(
                args?.getString(ARG_DIMMING_EDITING)?.let(NightDimmingSheet.Editing::valueOf) ?: NightDimmingSheet.Editing.NONE
            )
            DIALOG_PERMISSION_RATIONALE -> showPermissionRationale(
                args?.getString(ARG_PERMISSION_TARGET)?.let(PermissionTarget::valueOf) ?: PermissionTarget.REMINDER
            )
            DIALOG_NOTIFICATION_SETTINGS -> showNotificationSettingsDialog(
                args?.getString(ARG_PERMISSION_TARGET)?.let(PermissionTarget::valueOf) ?: PermissionTarget.REMINDER
            )
            DIALOG_UNITS -> showUnitsSheet()
            DIALOG_PRIVACY -> showPrivacyPolicy()
            DIALOG_LICENSES -> showLicenses()
        }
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
        dialogs.dismiss()
        super.onDestroyView()
    }

    private fun setupRows() {
        binding.rowThemeColor.setOnClickListener { showThemeColorPicker() }
        binding.rowDarkMode.setOnClickListener { showDarkModePicker() }
        binding.rowLanguage.setOnClickListener { showLanguagePicker() }
        binding.rowNightDimming.onCheckedChange = vm::setNightDimmingEnabled
        binding.rowDimmingPeriod.setOnClickListener { showDimmingPeriodSheet() }
        binding.rowLiveTimer.onCheckedChange = ::handleLiveTimerToggle
        binding.rowShowName.onCheckedChange = vm::setShowNameOutside
        binding.rowReminder.onCheckedChange = ::handleReminderToggle
        binding.rowUnits.setOnClickListener { showUnitsSheet() }
        binding.rowBackup.setOnClickListener { mainVm.navigateTo(NavTarget.Backup()) }
        binding.rowPrivacy.setOnClickListener { showPrivacyPolicy() }
        binding.rowLicenses.setOnClickListener { showLicenses() }
        binding.rowVersion.value = AppUtils.getAppVersionName()
        // 版本行只读：使用 isStatic 保证读屏不将其朗读为按钮且无水波纹。
        binding.rowVersion.isStatic = true
    }

    private fun render(state: SettingsUiState) {
        binding.rowThemeColor.value = themeColorLabel(state.themeColor)
        binding.rowDarkMode.value = getString(darkModeLabel(state.darkMode))
        binding.rowLanguage.value = getString(state.languageOption.labelResId)
        binding.rowNightDimming.isChecked = state.nightDimmingEnabled
        binding.rowDimmingPeriod.isEnabled = state.nightDimmingEnabled
        binding.rowDimmingPeriod.value = periodLabel(state.dimmingStartMinutes, state.dimmingEndMinutes)
        val liveTimerBlocked = state.liveTimerEnabled && !state.liveTimerCanPost
        binding.rowLiveTimer.isChecked = state.liveTimerEnabled
        binding.rowLiveTimer.subtitle = getString(
            if (liveTimerBlocked) com.zero.common.R.string.settings_notifications_blocked
            else R.string.settings_live_timer_summary
        )
        binding.rowShowName.isChecked = state.showNameOutside
        // 打开了但系统通知被关掉时如实说明，开关保持用户的选择。
        val reminderBlocked = state.reminderEnabled && !state.reminderCanPost
        binding.rowReminder.isChecked = state.reminderEnabled
        binding.rowReminder.subtitle = getString(
            if (reminderBlocked) com.zero.common.R.string.settings_notifications_blocked
            else com.zero.common.R.string.settings_reminder_switch_summary
        )
        binding.rowUnits.value = listOf(state.feedingUnit.labelResId, state.weightUnit.labelResId, state.heightUnit.labelResId)
            .joinToString(getString(com.zero.common.R.string.list_separator_dot)) { getString(it) }
        binding.rowBackup.subtitle = BackupTimeText.lastExport(requireContext(), state.lastBackupExportAt)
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
        val context = requireContext()
        val ocean = ContextCompat.getColor(context, ThemeManager.ThemeColor.OCEAN.brandColorRes)
        val rose = ContextCompat.getColor(context, ThemeManager.ThemeColor.ROSE.brandColorRes)
        // 选项值包一层：「跟随宝宝性别」是 null，带海蓝/玫瑰双色预览点；点选即刻生效。
        val options = (listOf<ThemeManager.ThemeColor?>(null) + ThemeManager.ThemeColor.entries).map { color ->
            if (color == null) {
                ChoiceOption(ThemeChoice(null), themeColorLabel(null), swatchColor = ocean, secondarySwatchColor = rose)
            } else {
                ChoiceOption(ThemeChoice(color), themeColorLabel(color), swatchColor = ContextCompat.getColor(context, color.brandColorRes))
            }
        }
        dialogs.show(DIALOG_THEME_COLOR) { BabyCareChoiceSheet.show(
            context = context,
            title = getString(R.string.settings_theme_color),
            options = options,
            selectedValue = ThemeChoice(vm.settingsState.value.themeColor),
            instantSelect = true,
            onSelected = { choice ->
                if (choice.color == vm.settingsState.value.themeColor) return@show
                vm.setThemeColor(choice.color)
                // 颜色真的变了才重建；跟随性别时按当前宝宝解析。
                if (ThemeManager.updateAppliedColor(mainVm.currentBaby.value?.gender)) {
                    ThemeSwitchTransition.recreateWithFade(requireActivity())
                }
            }
        ) }
    }

    private fun showDarkModePicker() {
        dialogs.show(DIALOG_DARK_MODE) { BabyCareChoiceSheet.show(
            context = requireContext(),
            title = getString(R.string.settings_dark_mode),
            options = DarkModeSetting.Mode.entries.map { ChoiceOption(it, getString(darkModeLabel(it))) },
            selectedValue = vm.settingsState.value.darkMode,
            instantSelect = true,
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
        ) }
    }

    private fun showLanguagePicker() {
        val current = vm.settingsState.value.languageOption
        dialogs.show(DIALOG_LANGUAGE) { BabyCareChoiceSheet.show(
            context = requireContext(),
            title = getString(com.zero.common.R.string.settings_language),
            options = LanguageOption.entries.map { ChoiceOption(it, getString(it.labelResId)) },
            selectedValue = current,
            onSelected = { selected -> if (selected != current) vm.setLanguage(selected) }
        ) }
    }

    private fun showDimmingPeriodSheet(reopenEditing: NightDimmingSheet.Editing = NightDimmingSheet.Editing.NONE) {
        val state = vm.settingsState.value
        if (!state.nightDimmingEnabled) return
        // 面板里的时间面板开着时把在改的一端一起存下，重建后接着弹出。
        dialogs.show(DIALOG_DIMMING, argsProvider = {
            (dialogs.current as? NightDimmingSheet)?.let { bundleOf(ARG_DIMMING_EDITING to it.editingEnd.name) }
        }) {
            NightDimmingSheet.show(
                context = requireContext(),
                startMinutes = state.dimmingStartMinutes,
                endMinutes = state.dimmingEndMinutes,
                formatMinutes = ::formatMinutes,
                onChanged = vm::setDimmingPeriod,
                reopenEditing = reopenEditing
            )
        }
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

    /** 提醒开关：已开但系统通知被拦截时点击行直接引导去恢复权限，不默默关掉；新开启时先校验权限避免假开启。 */
    private fun handleReminderToggle(enabled: Boolean) {
        val state = vm.settingsState.value
        if (!enabled) {
            if (state.reminderEnabled && !state.reminderCanPost) {
                binding.rowReminder.isChecked = true
                showNotificationSettingsDialog(PermissionTarget.REMINDER)
                return
            }
            vm.setReminderEnabled(false)
            return
        }
        // 开关先回到真实状态，权限结果出来后再由状态刷新。
        binding.rowReminder.isChecked = state.reminderEnabled
        when {
            !hasNotificationPermission() -> requestNotificationPermission(PermissionTarget.REMINDER)
            !ReminderNotifier.canPostNotifications(requireContext()) -> showNotificationSettingsDialog(PermissionTarget.REMINDER)
            else -> vm.setReminderEnabled(true)
        }
    }

    /** 锁屏实时计时开关：与提醒一致，缺少通知权限或渠道被禁用时先申请权限 / 引导设置。 */
    private fun handleLiveTimerToggle(enabled: Boolean) {
        val state = vm.settingsState.value
        if (!enabled) {
            if (state.liveTimerEnabled && !state.liveTimerCanPost) {
                binding.rowLiveTimer.isChecked = true
                showNotificationSettingsDialog(PermissionTarget.LIVE_TIMER)
                return
            }
            vm.setLiveTimerEnabled(false)
            return
        }
        binding.rowLiveTimer.isChecked = state.liveTimerEnabled
        when {
            !hasNotificationPermission() -> requestNotificationPermission(PermissionTarget.LIVE_TIMER)
            !TimerNotifier.canPost(requireContext()) -> showNotificationSettingsDialog(PermissionTarget.LIVE_TIMER)
            else -> vm.setLiveTimerEnabled(true)
        }
    }

    private fun hasNotificationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestNotificationPermission(target: PermissionTarget) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        pendingPermissionTarget = target
        // 用户拒绝过一次：先说明用途，再交给系统弹窗。
        if (shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) showPermissionRationale(target)
        else notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun permissionTitleRes(target: PermissionTarget): Int = when (target) {
        PermissionTarget.REMINDER -> com.zero.common.R.string.settings_reminder_switch_title
        PermissionTarget.LIVE_TIMER -> R.string.settings_live_timer
    }

    private fun showPermissionRationale(target: PermissionTarget) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        dialogs.show(DIALOG_PERMISSION_RATIONALE, argsProvider = { bundleOf(ARG_PERMISSION_TARGET to target.name) }) {
            BabyCareAlertDialog.showConfirm(
                context = requireContext(),
                title = getString(permissionTitleRes(target)),
                content = getString(com.zero.common.R.string.settings_notification_permission_rationale),
                confirmText = getString(com.zero.common.R.string.notification_allow_action),
                onConfirm = {
                    pendingPermissionTarget = target
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            )
        }
    }

    /** 系统总开关、渠道关闭或永久拒绝都给一个能恢复的入口。 */
    private fun showNotificationSettingsDialog(target: PermissionTarget) {
        dialogs.show(DIALOG_NOTIFICATION_SETTINGS, argsProvider = { bundleOf(ARG_PERMISSION_TARGET to target.name) }) {
            BabyCareAlertDialog.showConfirm(
                context = requireContext(),
                title = getString(permissionTitleRes(target)),
                content = getString(com.zero.common.R.string.settings_notifications_blocked),
                confirmText = getString(com.zero.common.R.string.settings_open_notification_settings),
                onConfirm = { startActivity(notificationSettingsIntent()) }
            )
        }
    }

    private fun notificationSettingsIntent(): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, requireContext().packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:${requireContext().packageName}"))
        }

    // ==================== 记录、关于 ====================

    private fun showUnitsSheet() {
        dialogs.show(DIALOG_UNITS) { UnitsSheet.show(
            context = requireContext(),
            state = vm.settingsState.value,
            onFeeding = vm::setFeedingUnit,
            onWeight = vm::setWeightUnit,
            onHeight = vm::setHeightUnit
        ) }
    }

    private fun showPrivacyPolicy() {
        dialogs.show(DIALOG_PRIVACY) {
            BabyCareTextSheet.show(requireContext(), getString(com.zero.common.R.string.privacy_policy_title),
                getString(com.zero.common.R.string.privacy_policy_body))
        }
    }

    /** 开源许可：一句致谢（随语言）+ 许可原文（英文，随安装包提供）；防连点并在弹窗前复查页面存活状态。 */
    private fun showLicenses() {
        if (loadingLicenses) return
        loadingLicenses = true
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val notices = withContext(Dispatchers.IO) {
                    LICENSE_ASSETS.joinToString("\n\n") { name ->
                        runCatching { appContext.assets.open(name).bufferedReader().use { it.readText().trim() } }.getOrDefault("")
                    }
                }
                if (!isAdded || view == null || parentFragmentManager.isStateSaved) return@launch
                dialogs.show(DIALOG_LICENSES) {
                    BabyCareTextSheet.show(requireContext(), getString(R.string.settings_licenses),
                        getString(R.string.licenses_intro) + "\n\n" + notices)
                }
            } finally {
                loadingLicenses = false
            }
        }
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

private const val DIALOG_THEME_COLOR = "theme_color"
private const val DIALOG_DARK_MODE = "dark_mode"
private const val DIALOG_LANGUAGE = "language"
private const val DIALOG_DIMMING = "dimming"
private const val DIALOG_PERMISSION_RATIONALE = "permission_rationale"
private const val DIALOG_NOTIFICATION_SETTINGS = "notification_settings"
private const val DIALOG_UNITS = "units"
private const val DIALOG_PRIVACY = "privacy"
private const val DIALOG_LICENSES = "licenses"
private const val ARG_DIMMING_EDITING = "dimming_editing"
private const val ARG_PERMISSION_TARGET = "permission_target"
