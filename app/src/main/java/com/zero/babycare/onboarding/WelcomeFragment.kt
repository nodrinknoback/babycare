package com.zero.babycare.onboarding

import android.os.Bundle
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.activityViewModels
import com.zero.babycare.MainViewModel
import com.zero.babycare.R
import com.zero.babycare.databinding.FragmentWelcomeBinding
import com.zero.babycare.navigation.NavTarget
import com.zero.babycare.settings.backup.BackupImportMode
import com.zero.babycare.settings.backup.BackupImportPrompt
import com.zero.babycare.settings.backup.BackupViewModel
import com.zero.common.ext.launchInLifecycle
import com.zero.components.base.BaseFragment
import com.zero.components.base.applyNavigationBarPadding
import com.zero.components.base.applyStatusBarPadding
import com.zero.components.base.vm.UiState
import com.zero.components.dialog.BabyCareAlertDialog
import com.zero.components.dialog.BabyCareDialogHandle
import kotlinx.coroutines.flow.combine

/**
 * 首次启动第 ① 步：没有宝宝时的根页面（首次安装、删掉最后一个宝宝后）。
 *
 * - 「创建宝宝」进入首次启动版的资料页（第 ② 步），返回回到这里。
 * - 「从文件恢复」复用备份页的导入流程（[BackupViewModel]，Activity 作用域）：新手机上没有可合并的数据，
 *   直接按合并导入，只确认一次条数；成功后立即归档导入报告。
 * - 导入成功、宝宝出现后由根页面规则（OnboardingFlow）带到下一步，这里不跳转。
 */
class WelcomeFragment : BaseFragment<FragmentWelcomeBinding>() {

    private val mainVm by activityViewModels<MainViewModel>()
    private val backupVm by activityViewModels<BackupViewModel>()

    private var dialog: BabyCareDialogHandle? = null
    /** 正在显示的弹窗对应的导入提示 id 或失败对象；状态重放时不重复弹出。 */
    private var shownKey: Any? = null

    private val openDocumentLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            // 在文件选择器里直接返回：留在欢迎页，不提示。
            uri?.let(backupVm::prepareImport)
        }

    override fun initView(view: View, savedInstanceState: Bundle?) {
        super.initView(view, savedInstanceState)
        binding.welcomeContent.applyStatusBarPadding()
        binding.welcomeActions.applyNavigationBarPadding()
        binding.btnCreateBaby.setOnClickListener { mainVm.navigateTo(NavTarget.BabyInfo.onboarding()) }
        binding.btnRestoreBackup.setOnClickListener {
            // 部分手机文件管理器或云盘会把 .json 标成 application/octet-stream，放宽 MIME 避免无法选择。
            openDocumentLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
        }
    }

    override fun initData(view: View, savedInstanceState: Bundle?) {
        super.initData(view, savedInstanceState)
        launchInLifecycle {
            combine(backupVm.importPromptState, backupVm.importState) { prompt, result -> prompt to result }
                .collect { (prompt, result) -> render(prompt, result) }
        }
    }

    override fun onDestroyView() {
        dismissDialog()
        super.onDestroyView()
    }

    private fun render(prompt: UiState<BackupImportPrompt>, result: UiState<*>) {
        // 被「添加宝宝」盖住时不弹窗；回到这里后状态流会重放。
        if (isHidden) return
        val busy = prompt is UiState.Loading || result is UiState.Loading
        binding.btnCreateBaby.isEnabled = !busy
        binding.btnRestoreBackup.isEnabled = !busy
        when {
            prompt is UiState.Loading -> binding.pageState.showLoading(com.zero.common.R.string.backup_import_parsing, delayMillis = 300L)
            result is UiState.Loading -> binding.pageState.showLoading(com.zero.common.R.string.backup_importing, delayMillis = 300L)
            else -> binding.pageState.hide()
        }
        when {
            prompt is UiState.Success -> prompt.data?.let(::showPrompt)
            prompt is UiState.Error -> showFailure(prompt) { backupVm.consumeImportPromptError() }
            result is UiState.Error -> showFailure(result) { backupVm.resetImportState() }
            result is UiState.Success -> {
                // 导入已提交：报告直接归档（备份页的历史报告里能看到），宝宝出现后根页面规则会带到下一步。
                dismissDialog()
                backupVm.resetImportState()
            }
            !busy -> dismissDialog()
        }
    }

    private fun showPrompt(prompt: BackupImportPrompt) {
        when (prompt.step) {
            // 新手机上合并和覆盖结果相同，合并更安全，不让用户选。
            BackupImportPrompt.Step.SELECT_MODE -> backupVm.selectImportMode(prompt.id, BackupImportMode.MERGE)
            BackupImportPrompt.Step.CONFIRM -> {
                if (shownKey == prompt.id) return
                dismissDialog()
                shownKey = prompt.id
                val preview = prompt.preview
                dialog = BabyCareAlertDialog.showConfirm(
                    context = requireContext(),
                    title = getString(R.string.welcome_restore_title),
                    content = getString(
                        R.string.welcome_restore_confirm_format,
                        preview.babyCount, preview.feedingCount, preview.sleepCount, preview.eventCount, preview.childDailyCount
                    ),
                    confirmText = getString(com.zero.common.R.string.action_restore),
                    onConfirm = { if (shownKey == prompt.id) backupVm.confirmImport(prompt.id, autoArchiveOnSuccess = true) },
                    onCancel = { if (shownKey == prompt.id) backupVm.cancelImport(prompt.id) }
                ).also { handle ->
                    // 点外部、返回键关掉也算取消，释放文件授权。
                    handle.setOnDismissListener {
                        if (shownKey != prompt.id) return@setOnDismissListener
                        shownKey = null
                        dialog = null
                        if (view != null && !isHidden) backupVm.cancelImport(prompt.id)
                    }
                }
            }
        }
    }

    /** 失败说明一直留着，用户关掉才消费这条失败状态。 */
    private fun showFailure(error: UiState.Error, consume: () -> Unit) {
        if (shownKey === error) return
        dismissDialog()
        shownKey = error
        val title = getString(com.zero.common.R.string.backup_import_failed)
        dialog = BabyCareAlertDialog.showAlert(requireContext(), title, error.messageFor(requireContext()) ?: title)
            .also { handle ->
                handle.setOnDismissListener {
                    if (shownKey !== error) return@setOnDismissListener
                    shownKey = null
                    dialog = null
                    if (view != null && !isHidden) consume()
                }
            }
    }

    private fun dismissDialog() {
        // 先清标记再关窗：主动关掉的弹窗不算用户取消。
        shownKey = null
        dialog?.dismiss()
        dialog = null
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (view == null) return
        if (hidden) dismissDialog()
        else render(backupVm.importPromptState.value, backupVm.importState.value)
    }
}
