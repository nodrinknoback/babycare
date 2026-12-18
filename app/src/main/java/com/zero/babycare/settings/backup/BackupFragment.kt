package com.zero.babycare.settings.backup

import android.os.Bundle
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.zero.babycare.MainViewModel
import com.zero.babycare.databinding.FragmentBackupBinding
import com.zero.babycare.navigation.BackPressHandler
import com.zero.babycare.navigation.NavTarget
import com.zero.babycare.navigation.showBackUnlessTopLevel
import com.zero.babydata.backup.BackupImportStrategy
import com.zero.babydata.backup.CommittedBackupImport
import com.zero.common.ext.launchInLifecycle
import com.zero.components.base.BaseFragment
import com.zero.components.base.applyNavigationBarPadding
import com.zero.components.base.vm.UiState
import com.zero.components.dialog.BabyCareAlertDialog
import com.zero.components.dialog.BabyCareChoiceSheet
import com.zero.components.dialog.BabyCareDialogHandle
import com.zero.components.dialog.ChoiceOption
import com.zero.components.dialog.DialogRestorer
import com.zero.components.widget.BabyCareSnackbar
import com.zero.components.widget.GroupedInsetDecoration
import kotlinx.coroutines.flow.combine
import com.zero.common.R as CommonR

/**
 * 数据备份：大标题 + 三组——① 导出到文件 / 从文件导入（副标题写上次导出时间）；② 合并导入的去重范围；
 * ③ 导入报告（点开看详情并可导出，长按或读屏动作删除，组标题右侧「清空」）。
 *
 * 导出、导入和报告操作都在 Activity 作用域的 [BackupViewModel] 里，四套弹窗状态（导入确认、导入结果、
 * 报告操作、失败说明）跨旋转和进程恢复由 VM 重放；页面只渲染，离开或重建只撤下窗口，不替用户确认或取消。
 * 结果反馈：失败说明用可关闭的提示框（关掉才消费），其余成功 / 小失败用胶囊提示；在系统文件选择器里取消不提示。
 */
class BackupFragment : BaseFragment<FragmentBackupBinding>(), BackPressHandler {

    companion object {
        fun create(): BackupFragment = BackupFragment()

        /** 报告列表只有一组。 */
        private const val REPORT_GROUP = "reports"
        private const val DIALOG_DEDUP = "dedup"
    }

    // 页面出栈即销毁，但导入导出在 ViewModel 里进行，离开页面后要继续完成：作用域放在 Activity 上。
    private val vm by activityViewModels<BackupViewModel>()
    private val mainVm by activityViewModels<MainViewModel>()

    // 每套弹窗记住正在显示的提示 id 和「世代」：生命周期主动撤窗时世代 +1，旧窗口的关闭回调不会误消费新状态。
    private var importDialog: BabyCareDialogHandle? = null
    private var displayedImportPromptId: String? = null
    private var importDialogEpoch = 0L
    private var importReportDialog: BabyCareDialogHandle? = null
    private var displayedImportCommitId: String? = null
    private var importReportEpoch = 0L
    private var reportActionDialog: BabyCareDialogHandle? = null
    private var displayedReportActionId: String? = null
    private var reportActionEpoch = 0L
    private var failureDialog: BabyCareDialogHandle? = null
    private var displayedFailure: UiState.Error? = null
    private var failureDialogEpoch = 0L
    // 去重面板不在 ViewModel 状态里：旋转、分屏重建后按记录重新弹出。
    private val pageDialogs = DialogRestorer()

    private val reportAdapter by lazy {
        BackupReportAdapter(
            onItemClick = vm::loadReport,
            onItemDelete = vm::requestReportDeletion
        )
    }

    private val createDocumentLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            vm.writePendingExport(uri)
        }

    private val openDocumentLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            // 在文件选择器里直接返回：用户知道自己取消了，不再提示。
            uri?.let(vm::prepareImport)
        }

    override fun initView(view: View, savedInstanceState: Bundle?) {
        super.initView(view, savedInstanceState)
        // Edge-to-edge：贴到屏幕底部的内容让出导航栏高度，滚动内容可以滑到导航栏后面。
        binding.scrollBackup.applyNavigationBarPadding()
        binding.pageState.applyNavigationBarPadding()
        binding.toolbar.title = getString(CommonR.string.settings_backup)
        binding.toolbar.showBackUnlessTopLevel(this, mainVm.navStack.value) { mainVm.navigateBack() }
        binding.toolbar.hideAction()
        binding.toolbar.bindLargeTitle(binding.tvLargeTitle, binding.scrollBackup)

        binding.rowExport.setOnClickListener { vm.prepareExport() }
        // 部分文件管理器或网盘会把 .json 识别成 application/octet-stream，放宽 MIME 避免无法点选。
        binding.rowImport.setOnClickListener {
            openDocumentLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
        }
        binding.rowDedup.setOnClickListener { showDedupPicker(vm.dedupMinutes.value) }
        binding.btnClearReports.setOnClickListener { vm.requestReportClear() }

        binding.rvBackupReports.layoutManager = LinearLayoutManager(requireContext())
        binding.rvBackupReports.adapter = reportAdapter
        // 列表已在页面边距的内容列里，卡片不再左右内缩。
        binding.rvBackupReports.addItemDecoration(
            GroupedInsetDecoration(requireContext(), groupKeyOf = { REPORT_GROUP }, horizontalInset = 0)
        )
        vm.loadReportList()
        observeState()
        pageDialogs.restore(savedInstanceState) { key, _ -> if (key == DIALOG_DEDUP) showDedupPicker(vm.dedupMinutes.value) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pageDialogs.save(outState)
    }

    private fun observeState() {
        viewLifecycleOwner.launchInLifecycle(minActiveState = Lifecycle.State.RESUMED) {
            combine(vm.exportState, vm.reportExportState, vm.documentExportState) { _, _, _ -> Unit }
                .collect { renderPendingExports() }
        }
        viewLifecycleOwner.launchInLifecycle(minActiveState = Lifecycle.State.RESUMED) {
            vm.importPromptState.collect { renderImportPrompt() }
        }
        viewLifecycleOwner.launchInLifecycle(minActiveState = Lifecycle.State.RESUMED) {
            vm.importState.collect { renderImportResult() }
        }
        viewLifecycleOwner.launchInLifecycle(minActiveState = Lifecycle.State.RESUMED) {
            combine(vm.reportPrompt, vm.reportLoadState) { _, _ -> Unit }.collect { renderReportAction() }
        }
        viewLifecycleOwner.launchInLifecycle(minActiveState = Lifecycle.State.RESUMED) {
            combine(vm.reportSaveState, vm.reportDeleteState, vm.reportClearState, vm.reportListState) { _, _, _, _ -> Unit }
                .collect { renderReportFeedback() }
        }
        launchInLifecycle {
            vm.dedupMinutes.collect { binding.rowDedup.value = formatDedupMinutes(it) }
        }
        launchInLifecycle {
            vm.lastExportAt.collect { binding.rowExport.subtitle = BackupTimeText.lastExport(requireContext(), it) }
        }
        launchInLifecycle {
            vm.reportListState.collect { state -> if (state is UiState.Success) updateReportList(state.data.orEmpty()) }
        }
    }

    /** 弹窗和提示只是 VM 状态的渲染；隐藏页面和非前台页面不显示，也不消费确认。 */
    private fun canShowImportUi(): Boolean = isAdded && view != null && isResumed && !isHidden &&
        mainVm.navTarget.value is NavTarget.Backup

    /** 导出 / 导入进行中在页面内转圈并挡住操作；超过 300ms 才出现，短操作不闪。 */
    private fun showPageLoading(@StringRes messageResId: Int) {
        binding.pageState.showLoading(messageResId, delayMillis = 300L)
    }

    private fun showSnackbar(message: String) {
        BabyCareSnackbar.show(binding.root, message)
    }

    // ==================== 导出 ====================

    /** 文件准备可以后台完成；系统选择器和结果反馈只由当前可见页面执行。 */
    private fun renderPendingExports() {
        if (!canShowImportUi()) return
        when (val state = vm.exportState.value) {
            UiState.Loading -> showPageLoading(CommonR.string.backup_exporting)
            is UiState.Success -> {
                binding.pageState.hide()
                startCreateDocument(state.data)
            }
            // 完整备份导出失败：说明原因的提示框（见 renderBackupFailure）。
            is UiState.Error -> binding.pageState.hide()
            UiState.None -> Unit
        }
        when (val state = vm.reportExportState.value) {
            UiState.Loading -> showPageLoading(CommonR.string.backup_exporting)
            is UiState.Success -> {
                binding.pageState.hide()
                startCreateDocument(state.data)
            }
            is UiState.Error -> {
                binding.pageState.hide()
                state.messageFor(requireContext())?.let(::showSnackbar)
                vm.resetReportExportState()
            }
            UiState.None -> Unit
        }
        when (val state = vm.documentExportState.value) {
            BackupDocumentExportState.Writing -> showPageLoading(CommonR.string.backup_exporting)
            is BackupDocumentExportState.Finished -> {
                binding.pageState.hide()
                showDocumentExportResult(state.result)
                vm.consumeDocumentExportResult()
            }
            BackupDocumentExportState.Idle -> Unit
        }
        renderBackupFailure()
    }

    /** 发起选择前先登记状态，配置重建不能重复打开同一个系统选择器。 */
    private fun startCreateDocument(request: BackupExportRequest?) {
        if (request == null) {
            vm.onExportPickerUnavailable()
            return
        }
        try {
            vm.markExportPickerLaunched(request)
            createDocumentLauncher.launch(request.fileName)
        } catch (_: Exception) {
            vm.onExportPickerUnavailable()
        }
    }

    /** 写出结果由 VM 保留，页面恢复后只负责反馈；上次导出时间由 VM 更新，行副标题跟着变。 */
    private fun showDocumentExportResult(result: BackupDocumentExportResult) {
        when (result.outcome) {
            BackupExportOutcome.CANCELLED -> Unit
            BackupExportOutcome.FAILED -> showSnackbar(
                getString(if (result.isReport) CommonR.string.backup_import_report_export_failed else CommonR.string.backup_export_failed)
            )
            BackupExportOutcome.SUCCEEDED -> showSnackbar(getString(CommonR.string.backup_exported_format, result.fileName))
        }
    }

    // ==================== 失败说明 ====================

    /**
     * 导入准备、导入和完整备份导出的失败都保留完整解释（原因 + 数据是否改变）；统一在一个提示框里渲染，
     * 避免几个状态流各自重复弹窗或误消费。用户关掉才消费，离开页面或重建只撤窗。
     */
    private fun renderBackupFailure() {
        if (!canShowImportUi()) return
        val promptError = vm.importPromptState.value as? UiState.Error
        val importError = vm.importState.value as? UiState.Error
        val exportError = vm.exportState.value as? UiState.Error
        val error = promptError ?: importError ?: exportError
        if (error == null) {
            dismissFailureDialog()
            return
        }
        if (displayedFailure === error) return
        dismissFailureDialog()
        displayedFailure = error
        val epoch = failureDialogEpoch
        val title = getString(if (error === exportError) CommonR.string.backup_export_failed else CommonR.string.backup_import_failed)
        failureDialog = BabyCareAlertDialog.showAlert(
            requireContext(), title, error.messageFor(requireContext()) ?: title
        ).also { popup ->
            popup.setOnDismissListener {
                if (failureDialogEpoch != epoch || displayedFailure !== error || !canShowImportUi()) return@setOnDismissListener
                displayedFailure = null
                failureDialog = null
                when (error) {
                    vm.importPromptState.value -> vm.consumeImportPromptError()
                    vm.importState.value -> vm.resetImportState()
                    vm.exportState.value -> vm.resetExportState()
                }
            }
        }
    }

    private fun dismissFailureDialog() {
        failureDialogEpoch++
        displayedFailure = null
        failureDialog?.dismiss()
        failureDialog = null
    }

    // ==================== 导入 ====================

    private fun renderImportPrompt() {
        if (!canShowImportUi()) return
        when (val state = vm.importPromptState.value) {
            UiState.None -> dismissImportDialog()
            UiState.Loading -> {
                dismissImportDialog()
                showPageLoading(CommonR.string.backup_import_parsing)
            }
            is UiState.Error -> {
                dismissImportDialog()
                binding.pageState.hide()
                renderBackupFailure()
            }
            is UiState.Success -> {
                binding.pageState.hide()
                val prompt = state.data ?: return
                if (displayedImportPromptId == prompt.id) return
                dismissImportDialog()
                displayedImportPromptId = prompt.id
                val epoch = importDialogEpoch
                importDialog = when (prompt.step) {
                    BackupImportPrompt.Step.SELECT_MODE -> showImportModePicker(prompt, epoch)
                    BackupImportPrompt.Step.CONFIRM -> showImportConfirm(prompt, epoch)
                }.also { popup ->
                    popup.setOnDismissListener {
                        // 生命周期清理先递增世代，旧窗口延迟回调不会取消重建后的同一提示。
                        if (importDialogEpoch != epoch || displayedImportPromptId != prompt.id) return@setOnDismissListener
                        importDialog = null
                        displayedImportPromptId = null
                        if (canShowImportUi()) vm.cancelImport(prompt.id)
                    }
                }
            }
        }
    }

    private fun renderImportResult() {
        if (!canShowImportUi()) return
        when (val state = vm.importState.value) {
            UiState.None -> dismissImportReportDialog()
            UiState.Loading -> {
                dismissImportReportDialog()
                showPageLoading(CommonR.string.backup_importing)
            }
            is UiState.Success -> {
                binding.pageState.hide()
                showImportReport(state.data)
            }
            is UiState.Error -> {
                dismissImportReportDialog()
                binding.pageState.hide()
            }
        }
        renderBackupFailure()
    }

    private fun acceptsImportCallback(prompt: BackupImportPrompt, epoch: Long): Boolean =
        importDialogEpoch == epoch && displayedImportPromptId == prompt.id && canShowImportUi()

    /** 合并在首位并默认选中，覆盖必须经过明确选择和第二次确认。 */
    private fun showImportModePicker(prompt: BackupImportPrompt, epoch: Long): BabyCareDialogHandle =
        BabyCareChoiceSheet.show(
            context = requireContext(),
            title = getString(CommonR.string.backup_import_confirm_title),
            options = listOf(BackupImportMode.MERGE, BackupImportMode.OVERWRITE).map {
                ChoiceOption(value = it, label = getString(it.labelResId))
            },
            selectedValue = prompt.mode,
            onSelected = { mode -> if (acceptsImportCallback(prompt, epoch)) vm.selectImportMode(prompt.id, mode) },
            onCancel = { if (acceptsImportCallback(prompt, epoch)) vm.cancelImport(prompt.id) }
        )

    /** 第二次确认：写明条数；覆盖用红字「覆盖」并说明无法恢复。 */
    private fun showImportConfirm(prompt: BackupImportPrompt, epoch: Long): BabyCareDialogHandle {
        val preview = prompt.preview
        val overwrite = prompt.mode == BackupImportMode.OVERWRITE
        val content = getString(
            if (overwrite) CommonR.string.backup_import_confirm_overwrite_format else CommonR.string.backup_import_confirm_merge_format,
            preview.babyCount, preview.feedingCount, preview.sleepCount, preview.eventCount, preview.childDailyCount
        )
        return BabyCareAlertDialog.showConfirm(
            context = requireContext(),
            title = getString(if (overwrite) CommonR.string.backup_import_overwrite_title else CommonR.string.backup_import_mode_merge),
            content = content,
            confirmText = getString(if (overwrite) CommonR.string.action_overwrite else CommonR.string.action_import),
            onConfirm = { if (acceptsImportCallback(prompt, epoch)) vm.confirmImport(prompt.id) },
            onCancel = { if (acceptsImportCallback(prompt, epoch)) vm.cancelImport(prompt.id) },
            isDestructive = overwrite
        )
    }

    /** 导入完成的收据：关掉才归档成报告（出现在第 ③ 组），旋转、隐藏和旧窗口的回调不确认已读。 */
    private fun showImportReport(committed: CommittedBackupImport?) {
        if (committed == null || displayedImportCommitId == committed.commitId) return
        dismissImportReportDialog()
        displayedImportCommitId = committed.commitId
        val epoch = importReportEpoch
        importReportDialog = BabyCareAlertDialog.showAlert(
            context = requireContext(),
            title = getString(CommonR.string.backup_import_report_title),
            content = reportText(committed.report)
        ).also { popup ->
            popup.setOnDismissListener {
                if (importReportEpoch != epoch || displayedImportCommitId != committed.commitId || !canShowImportUi()) return@setOnDismissListener
                displayedImportCommitId = null
                importReportDialog = null
                vm.consumeImportResult(committed.commitId)
            }
        }
    }

    private fun reportText(report: com.zero.babydata.backup.BackupImportReport): String {
        val modeLabel = getString(
            when (report.strategy) {
                BackupImportStrategy.OVERWRITE -> CommonR.string.backup_import_mode_overwrite
                BackupImportStrategy.MERGE -> CommonR.string.backup_import_mode_merge
            }
        )
        return getString(
            CommonR.string.backup_import_report_format,
            modeLabel,
            report.babyInserted, report.babyMatched, report.babyDuplicateInBackup,
            report.feedingInserted, report.feedingSkipped,
            report.sleepInserted, report.sleepSkipped,
            report.eventInserted, report.eventSkipped,
            report.childDailyInserted, report.childDailyUpdated
        )
    }

    // ==================== 导入报告 ====================

    private fun updateReportList(list: List<BackupReportItem>) {
        reportAdapter.items = list
        binding.rvBackupReports.invalidateItemDecorations()
        val isEmpty = list.isEmpty()
        binding.rvBackupReports.visibility = if (isEmpty) View.GONE else View.VISIBLE
        binding.tvReportEmpty.visibility = if (isEmpty) View.VISIBLE else View.GONE
        // 没有报告时「清空」只是让位（INVISIBLE），组标题行高度不变，标题位置不跳。
        binding.btnClearReports.visibility = if (isEmpty) View.INVISIBLE else View.VISIBLE
    }

    /** 历史报告窗口由 VM 描述；生命周期关闭只撤下窗口，不确认删除、不丢失详情。 */
    private fun renderReportAction() {
        if (!canShowImportUi()) return
        val prompt = vm.reportPrompt.value
        if (prompt == null) {
            dismissReportActionDialog()
            return
        }
        if (displayedReportActionId == prompt.id) return
        val item = when (prompt.action) {
            BackupReportPrompt.Action.DETAIL -> when (val state = vm.reportLoadState.value) {
                is UiState.Success -> state.data?.takeIf { it.filePath == prompt.filePath } ?: return
                is UiState.Error -> {
                    state.messageFor(requireContext())?.let(::showSnackbar)
                    vm.dismissReportPrompt(prompt.id)
                    return
                }
                else -> return
            }
            else -> prompt.item()
        }
        dismissReportActionDialog()
        displayedReportActionId = prompt.id
        val epoch = reportActionEpoch
        val confirm = { if (acceptsReportAction(prompt.id, epoch)) vm.confirmReportPrompt(prompt.id) }
        val cancel = { if (acceptsReportAction(prompt.id, epoch)) vm.dismissReportPrompt(prompt.id) }
        reportActionDialog = when (prompt.action) {
            BackupReportPrompt.Action.DETAIL -> BabyCareAlertDialog.showConfirm(
                context = requireContext(),
                title = BackupTimeText.format(requireContext(), requireNotNull(item).lastModified),
                content = reportText(requireNotNull(item.report)),
                confirmText = getString(CommonR.string.backup_import_report_export),
                onConfirm = confirm,
                onCancel = cancel
            )
            BackupReportPrompt.Action.DELETE -> BabyCareAlertDialog.showConfirm(
                context = requireContext(),
                title = getString(CommonR.string.backup_report_delete_title),
                content = getString(
                    CommonR.string.backup_report_delete_confirm_format,
                    BackupTimeText.format(requireContext(), requireNotNull(item).lastModified)
                ),
                confirmText = getString(CommonR.string.action_delete),
                onConfirm = confirm,
                onCancel = cancel,
                isDestructive = true
            )
            BackupReportPrompt.Action.CLEAR -> BabyCareAlertDialog.showConfirm(
                context = requireContext(),
                title = getString(CommonR.string.backup_report_clear_title),
                content = getString(CommonR.string.backup_report_clear_confirm),
                confirmText = getString(CommonR.string.action_clear),
                onConfirm = confirm,
                onCancel = cancel,
                isDestructive = true
            )
        }.also { popup ->
            popup.setOnDismissListener { if (acceptsReportAction(prompt.id, epoch)) vm.dismissReportPrompt(prompt.id) }
        }
    }

    private fun acceptsReportAction(id: String, epoch: Long): Boolean =
        reportActionEpoch == epoch && displayedReportActionId == id && canShowImportUi()

    /** 报告归档、删除、清空的结果用胶囊提示；归档成功不提示（新报告直接出现在列表里）。 */
    private fun renderReportFeedback() {
        if (!canShowImportUi()) return
        (vm.reportSaveState.value as? UiState.Error)?.let { state ->
            state.messageFor(requireContext())?.let(::showSnackbar)
        }
        if (vm.reportSaveState.value is UiState.Success || vm.reportSaveState.value is UiState.Error) vm.resetReportSaveState()
        when (val state = vm.reportDeleteState.value) {
            is UiState.Success -> {
                state.data?.let {
                    showSnackbar(getString(CommonR.string.backup_report_deleted_format, BackupTimeText.format(requireContext(), it.lastModified)))
                }
                vm.resetReportDeleteState()
            }
            is UiState.Error -> {
                state.messageFor(requireContext())?.let(::showSnackbar)
                vm.resetReportDeleteState()
            }
            else -> Unit
        }
        when (val state = vm.reportClearState.value) {
            is UiState.Success -> {
                showSnackbar(getString(CommonR.string.backup_report_cleared_format, state.data ?: 0))
                vm.resetReportClearState()
            }
            is UiState.Error -> {
                state.messageFor(requireContext())?.let(::showSnackbar)
                vm.resetReportClearState()
            }
            else -> Unit
        }
        (vm.reportListState.value as? UiState.Error)?.let {
            it.messageFor(requireContext())?.let(::showSnackbar)
            vm.resetReportListState()
        }
    }

    // ==================== 去重范围 ====================

    private fun showDedupPicker(current: Int) {
        pageDialogs.show(DIALOG_DEDUP) { BabyCareChoiceSheet.show(
            context = requireContext(),
            title = getString(CommonR.string.backup_dedup_title),
            options = vm.getAllowedDedupMinutes().map { ChoiceOption(value = it, label = formatDedupMinutes(it)) },
            selectedValue = current,
            onSelected = { vm.setDedupMinutes(it) }
        ) }
    }

    private fun formatDedupMinutes(minutes: Int): String =
        if (minutes <= 0) getString(CommonR.string.backup_dedup_off)
        else getString(CommonR.string.backup_dedup_value_format, minutes)

    // ==================== 生命周期 ====================

    /** 返回只是回到上一页，交给页面栈弹出，预测返回才能跟手。 */
    override fun interceptsSystemBack(): Boolean = false

    override fun onSystemBackPressed(): Boolean {
        mainVm.navigateBack()
        return true
    }

    override fun onDestroyView() {
        dismissAllDialogs()
        pageDialogs.dismiss()
        binding.rvBackupReports.adapter = null
        super.onDestroyView()
    }

    override fun onPause() {
        // Activity 重建、系统选择器和离开前台都只撤下窗口，不取消用户正在确认的导入。
        dismissAllDialogs()
        binding.pageState.hide()
        super.onPause()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (view == null) return
        if (hidden) {
            dismissAllDialogs()
            binding.pageState.hide()
        } else {
            renderImportPrompt()
            renderImportResult()
            renderReportAction()
            renderReportFeedback()
            renderPendingExports()
        }
    }

    private fun dismissAllDialogs() {
        dismissFailureDialog()
        dismissReportActionDialog()
        dismissImportDialog()
        dismissImportReportDialog()
    }

    private fun dismissImportDialog() {
        importDialogEpoch++
        displayedImportPromptId = null
        val popup = importDialog
        importDialog = null
        popup?.dismiss()
    }

    private fun dismissImportReportDialog() {
        importReportEpoch++
        displayedImportCommitId = null
        val popup = importReportDialog
        importReportDialog = null
        popup?.dismiss()
    }

    private fun dismissReportActionDialog() {
        reportActionEpoch++
        displayedReportActionId = null
        val popup = reportActionDialog
        reportActionDialog = null
        popup?.dismiss()
    }
}
