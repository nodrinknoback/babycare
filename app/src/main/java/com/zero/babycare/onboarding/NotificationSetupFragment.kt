package com.zero.babycare.onboarding

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.activityViewModels
import com.zero.babycare.MainViewModel
import com.zero.babycare.R
import com.zero.babycare.databinding.FragmentNotificationSetupBinding
import com.zero.babycare.reminder.ReminderNotifier
import com.zero.babycare.reminder.ReminderScheduler
import com.zero.components.base.BaseFragment
import com.zero.components.base.applyNavigationBarPadding
import com.zero.components.base.applyStatusBarPadding

/**
 * 首次启动第 ③ 步：有了第一个宝宝、通知还没开时的根页面。
 *
 * - Android 13 起「允许通知」弹系统权限框；更早的系统没有权限框，通知被关掉时按钮改成去系统通知设置。
 * - 在这里允许通知就同时打开记录提醒（这一页说明的就是锁屏计时和预测提醒）；「暂不开启」不改任何设置。
 * - 权限框有结果就离开首次启动（拒绝了以后可以在设置里再开）；去了系统设置的，回来时通知开了才离开。
 */
class NotificationSetupFragment : BaseFragment<FragmentNotificationSetupBinding>() {

    private val mainVm by activityViewModels<MainViewModel>()
    /** 去了系统通知设置：回到这页时检查是否已打开。跨重建保存。 */
    private var awaitingSystemSettings = false

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted && ReminderNotifier.canPostNotifications(requireContext())) {
                ReminderScheduler.setEnabled(requireContext(), true)
            }
            mainVm.finishOnboarding()
        }

    override fun initView(view: View, savedInstanceState: Bundle?) {
        super.initView(view, savedInstanceState)
        awaitingSystemSettings = savedInstanceState?.getBoolean(KEY_AWAITING_SETTINGS) ?: false
        // 状态栏留白施加在内层滚动容器上，避免被 BaseFragment 根视图的 KeyboardSafeScrollDelegate 覆盖。
        binding.notificationScroll.applyStatusBarPadding()
        binding.notificationActions.applyNavigationBarPadding()
        binding.tvNotificationStep.text = getString(R.string.onboarding_step_format, STEP, STEP_COUNT)
        binding.btnAllowNotifications.setOnClickListener { allow() }
        binding.btnSkipNotifications.setOnClickListener { mainVm.finishOnboarding() }
    }

    override fun onResume() {
        super.onResume()
        val context = requireContext()
        if (awaitingSystemSettings) {
            awaitingSystemSettings = false
            if (ReminderNotifier.canPostNotifications(context)) {
                ReminderScheduler.setEnabled(context, true)
                mainVm.finishOnboarding()
                return
            }
        }
        binding.btnAllowNotifications.setText(
            if (needsSystemSettings()) R.string.notification_setup_open_settings
            else com.zero.common.R.string.notification_allow_action
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_AWAITING_SETTINGS, awaitingSystemSettings)
    }

    private fun allow() {
        val context = requireContext()
        when {
            // 通知已在别处打开：直接打开提醒并进入首页。
            ReminderNotifier.canPostNotifications(context) -> {
                ReminderScheduler.setEnabled(context, true)
                mainVm.finishOnboarding()
            }
            needsSystemSettings() -> {
                awaitingSystemSettings = true
                startActivity(notificationSettingsIntent())
            }
            else -> permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** 没有权限框可弹（Android 12 及以下，或权限已给但通知被关掉）时只能去系统设置。 */
    private fun needsSystemSettings(): Boolean {
        val context = requireContext()
        if (ReminderNotifier.canPostNotifications(context)) return false
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun notificationSettingsIntent(): Intent {
        val packageName = requireContext().packageName
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:$packageName"))
        }
    }

    private companion object {
        const val KEY_AWAITING_SETTINGS = "awaiting_system_settings"
        const val STEP = 3
        const val STEP_COUNT = 3
    }
}
