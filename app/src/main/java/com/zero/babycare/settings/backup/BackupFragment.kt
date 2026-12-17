package com.zero.babycare.settings.backup

import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.annotation.StringRes
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.blankj.utilcode.util.ToastUtils
import com.zero.babycare.MainViewModel
import com.zero.babycare.R
import com.zero.babycare.databinding.FragmentBackupBinding
import com.zero.babycare.navigation.BackPressHandler
import com.zero.babycare.navigation.NavTarget
import com.zero.common.ext.launchInLifecycle
import com.zero.components.base.BaseFragment
import com.zero.components.base.applyNavigationBarPadding
import com.zero.components.dialog.BabyCareAlertDialog
import com.zero.components.dialog.BabyCareChoiceSheet
import com.zero.components.dialog.BabyCareDialogHandle
import com.zero.components.dialog.ChoiceOption
import com.zero.components.base.vm.UiState
import com.zero.babydata.backup.BackupImportStrategy
import com.zero.babydata.backup.CommittedBackupImport
import kotlinx.coroutines.flow.combine

/**
 * 数据备份页面
 */
class BackupFragment : BaseFragment<FragmentBackupBinding>(), BackPressHandler {

    companion object {
        fun create(): BackupFragment = BackupFragment()
    }

    // 页面出栈即销毁，但保存、导入导出在 ViewModel 里进行，离开页面后要继续完成：作用域放在 Activity 上（与改成页面栈之前页面常驻时一致）。
    private val vm by activityViewModels<BackupViewModel>()
    private val mainVm by activityViewModels<MainViewModel>()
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
    private var displayedFailureIsImport = false
    private var failureDialogEpoch = 0L

    private val exportRow get() = binding.rowBackupExport
    private val importRow get() = binding.rowBackupImport
    private val dedupRow get() = binding.rowBackupDedup
    private val reportClearRow get() = binding.rowBackupReportClear
    private val reportAdapter by lazy {
        BackupReportAdapter(
            onItemClick = { item -> handleReportClick(item) },
            onItemLongClick = { item -> handleReportLongClick(item) }
        )
    }

    private val createDocumentLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            vm.writePendingExport(uri)
        }

    private val openDocumentLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            handleOpenDocumentResult(uri)
        }

    override fun initView(view: View, savedInstanceState: Bundle?) {
        super.initView(view, savedInstanceState)
        // Edge-to-edge：贴到屏幕底部的内容让出导航栏高度，滚动内容可以滑到导航栏后面。
        binding.scrollBackup.applyNavigationBarPadding()
        binding.pageState.applyNavigationBarPadding()
        setupToolbar()
        setupRows()
        setupReportList()
        observeState()
    }

    /**
     * 初始化工具栏
     */
    private fun setupToolbar() {
        binding.toolbar.title = getString(com.zero.common.R.string.settings_backup)
        binding.toolbar.showBackButton { handleBack() }
        binding.toolbar.hideAction()
    }

    /**
     * 初始化功能项
     */
    private fun setupRows() {
        bindGroupedRowBackgrounds()

        exportRow.tvTitle.text = getString(com.zero.common.R.string.backup_export_title)
        exportRow.tvSummary.text = getString(com.zero.common.R.string.backup_export_summary)
        exportRow.tvSummary.visibility = View.VISIBLE
        exportRow.tvValue.text = ""
        exportRow.root.setOnClickListener { vm.prepareExport() }

        importRow.tvTitle.text = getString(com.zero.common.R.string.backup_import_title)
        importRow.tvSummary.text = getString(com.zero.common.R.string.backup_import_summary)
        importRow.tvSummary.visibility = View.VISIBLE
        importRow.tvValue.text = ""
        importRow.root.setOnClickListener {
            openDocumentLauncher.launch(arrayOf("application/json", "text/plain"))
        }

        dedupRow.tvTitle.text = getString(com.zero.common.R.string.backup_dedup_title)
        dedupRow.tvSummary.text = getString(com.zero.common.R.string.backup_dedup_summary)
        dedupRow.tvSummary.visibility = View.VISIBLE
        dedupRow.tvValue.text = formatDedupMinutes(vm.dedupMinutes.value)
        dedupRow.root.setOnClickListener {
            showDedupPicker(vm.dedupMinutes.value)
        }
    }

    /**
     * 备份页沿用设置页分组行规则，让首尾按压态贴合外层圆角。
     */
    private fun bindGroupedRowBackgrounds() {
        exportRow.root.setBackgroundResource(R.drawable.bg_setting_item_top_ripple)
        importRow.root.setBackgroundResource(R.drawable.bg_setting_item_middle_ripple)
        dedupRow.root.setBackgroundResource(R.drawable.bg_setting_item_bottom_ripple)
        reportClearRow.root.setBackgroundResource(R.drawable.bg_setting_item_top_ripple)
    }

    /**
     * 初始化导入报告列表
     */
    private fun setupReportList() {
        binding.rvBackupReports.layoutManager = LinearLayoutManager(requireContext())
        binding.rvBackupReports.adapter = reportAdapter
        setupReportClearRow()
        vm.loadReportList()
    }

    private fun setupReportClearRow() {
        reportClearRow.tvTitle.text = getString(com.zero.common.R.string.backup_report_clear_title)
        reportClearRow.tvSummary.text = getString(com.zero.common.R.string.backup_report_clear_summary)
        reportClearRow.tvSummary.visibility = View.VISIBLE
        reportClearRow.tvValue.text = ""
        reportClearRow.root.setOnClickListener { vm.requestReportClear() }
    }

    /**
     * 观察导出状态
     */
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
            combine(vm.reportSaveState, vm.reportDeleteState, vm.reportClearState) { _, _, _ -> Unit }
                .collect { renderReportFeedback() }
        }
        launchInLifecycle {
            vm.dedupMinutes.collect { minutes -> dedupRow.tvValue.text = formatDedupMinutes(minutes) }
        }
        launchInLifecycle {
            vm.reportListState.collect { state ->
                if (state is UiState.Success) updateReportList(state.data.orEmpty())
                if (state is UiState.Error) renderReportFeedback()
            }
        }
    }

    /** 文件准备可以后台完成；系统选择器和结果反馈只由当前可见页面执行。 */
    private fun renderPendingExports() {
        if (!canShowImportUi()) return
        when (val state = vm.exportState.value) {
            UiState.None -> Unit
            UiState.Loading -> showPageLoading(com.zero.common.R.string.backup_exporting)
            is UiState.Success -> {
                binding.pageState.hide()
                startCreateDocument(state.data)
            }
            is UiState.Error -> {
                binding.pageState.hide()
            }
        }
        when (val state = vm.reportExportState.value) {
            UiState.None -> Unit
            UiState.Loading -> showPageLoading(com.zero.common.R.string.backup_exporting)
            is UiState.Success -> {
                binding.pageState.hide()
                startCreateDocument(state.data)
            }
            is UiState.Error -> {
                binding.pageState.hide()
                ToastUtils.showShort(state.messageFor(requireContext()))
                vm.resetReportExportState()
            }
        }
        when (val state = vm.documentExportState.value) {
            BackupDocumentExportState.Idle -> Unit
            BackupDocumentExportState.Writing -> showPageLoading(com.zero.common.R.string.backup_exporting)
            is BackupDocumentExportState.Finished -> {
                binding.pageState.hide()
                showDocumentExportResult(state.result)
                vm.consumeDocumentExportResult()
            }
        }
        renderBackupFailure()
    }

    /** 导入/导出失败都保留完整解释；统一渲染避免两个状态流各自重复弹窗或误消费。 */
    private fun renderBackupFailure() {
        if (!canShowImportUi()) return
        val importError = vm.importState.value as? UiState.Error
        val isImport = importError != null
        val error = importError ?: (vm.exportState.value as? UiState.Error)
        if (error == null) {
            dismissFailureDialog()
            return
        }
        if (displayedFailure === error && displayedFailureIsImport == isImport) return
        dismissFailureDialog()
        displayedFailure = error
        displayedFailureIsImport = isImport
        val epoch = failureDialogEpoch
        val title = getString(if (isImport) com.zero.common.R.string.backup_import_failed
            else com.zero.common.R.string.backup_export_failed)
        failureDialog = BabyCareAlertDialog.showAlert(
            requireContext(), title, error.messageFor(requireContext()) ?: title
        ).also { popup ->
            popup.setOnDismissListener {
                // 重建和离页只撤窗；旧窗口也不能消费后续操作的失败。
                if (failureDialogEpoch != epoch || displayedFailure !== error || !canShowImportUi()) return@setOnDismissListener
                displayedFailure = null
                failureDialog = null
                if (isImport && vm.importState.value === error) vm.resetImportState()
                if (!isImport && vm.exportState.value === error) vm.resetExportState()
            }
        }
    }

    private fun dismissFailureDialog() {
        failureDialogEpoch++
        displayedFailure = null
        failureDialog?.dismiss()
        failureDialog = null
    }

    private fun renderReportFeedback() {
        if (!canShowImportUi()) return
        when (val state = vm.reportSaveState.value) {
            is UiState.Success -> {
                ToastUtils.showShort(getString(com.zero.common.R.string.backup_import_report_saved, state.data))
                vm.resetReportSaveState()
            }
            is UiState.Error -> { ToastUtils.showShort(state.messageFor(requireContext())); vm.resetReportSaveState() }
            else -> Unit
        }
        when (val state = vm.reportDeleteState.value) {
            is UiState.Success -> {
                ToastUtils.showShort(getString(com.zero.common.R.string.backup_report_deleted_format, state.data))
                vm.resetReportDeleteState()
            }
            is UiState.Error -> { ToastUtils.showShort(state.messageFor(requireContext())); vm.resetReportDeleteState() }
            else -> Unit
        }
        when (val state = vm.reportClearState.value) {
            is UiState.Success -> {
                ToastUtils.showShort(getString(com.zero.common.R.string.backup_report_cleared_format, state.data ?: 0))
                vm.resetReportClearState()
            }
            is UiState.Error -> { ToastUtils.showShort(state.messageFor(requireContext())); vm.resetReportClearState() }
            else -> Unit
        }
        (vm.reportListState.value as? UiState.Error)?.let {
            ToastUtils.showShort(it.messageFor(requireContext()))
            vm.resetReportListState()
        }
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

    /** 文件读写结果由 VM 保留，页面恢复后只负责反馈，不持有正在进行的 IO。 */
    private fun showDocumentExportResult(result: BackupDocumentExportResult) {
        when (result.outcome) {
            BackupExportOutcome.CANCELLED -> ToastUtils.showShort(getString(com.zero.common.R.string.backup_export_cancelled))
            BackupExportOutcome.FAILED -> ToastUtils.showShort(
                getString(if (result.isReport) com.zero.common.R.string.backup_import_report_export_failed
                else com.zero.common.R.string.backup_export_failed)
            )
            BackupExportOutcome.SUCCEEDED -> {
                ToastUtils.showShort(
                    getString(if (result.isReport) com.zero.common.R.string.backup_import_report_exported
                    else com.zero.common.R.string.backup_export_success)
                )
                showExportHint(
                    result.fileName,
                    if (result.isReport) com.zero.common.R.string.backup_import_report_export_hint_format
                    else com.zero.common.R.string.backup_export_hint_format
                )
            }
        }
    }

    /**
     * 处理导入文件选择
     */
    private fun handleOpenDocumentResult(uri: Uri?) {
        if (uri == null) {
            ToastUtils.showShort(getString(com.zero.common.R.string.backup_import_cancelled))
            return
        }
        vm.prepareImport(uri)
    }

    /** 导出 / 导入进行中在页面内显示转圈并挡住操作；超过 300ms 才出现，短操作不闪。 */
    private fun showPageLoading(@StringRes messageResId: Int) {
        binding.pageState.showLoading(messageResId, delayMillis = 300L)
    }

    /** 弹窗只是 VM 状态的渲染；隐藏页面和非前台页面不得显示或消费确认。 */
    private fun canShowImportUi(): Boolean = isAdded && view != null && isResumed && !isHidden &&
        mainVm.navTarget.value is NavTarget.Backup

    private fun renderImportPrompt() {
        if (!canShowImportUi()) return
        when (val state = vm.importPromptState.value) {
            UiState.None -> dismissImportDialog()
            UiState.Loading -> {
                dismissImportDialog()
                showPageLoading(com.zero.common.R.string.backup_import_parsing)
            }
            is UiState.Error -> {
                dismissImportDialog()
                binding.pageState.hide()
                ToastUtils.showShort(state.messageFor(requireContext()))
                vm.consumeImportPromptError()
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
                showPageLoading(com.zero.common.R.string.backup_importing)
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
            title = getString(com.zero.common.R.string.backup_import_confirm_title),
            options = listOf(BackupImportMode.MERGE, BackupImportMode.OVERWRITE).map {
                ChoiceOption(
                    value = it,
                    label = getString(it.labelResId)
                )
            },
            selectedValue = prompt.mode,
            onSelected = { mode ->
                if (acceptsImportCallback(prompt, epoch)) vm.selectImportMode(prompt.id, mode)
            },
            onCancel = {
                if (acceptsImportCallback(prompt, epoch)) {
                    vm.cancelImport(prompt.id)
                    ToastUtils.showShort(getString(com.zero.common.R.string.backup_import_cancelled))
                }
            }
        )

    /**
     * 导入确认弹窗
     */
    private fun showImportConfirm(prompt: BackupImportPrompt, epoch: Long): BabyCareDialogHandle {
        val mode = prompt.mode
        val preview = prompt.preview
        val modeLabel = getString(mode.labelResId)
        val contentResId = when (mode) {
            BackupImportMode.OVERWRITE -> com.zero.common.R.string.backup_import_confirm_overwrite_format
            BackupImportMode.MERGE -> com.zero.common.R.string.backup_import_confirm_merge_format
        }
        val content = getString(
            contentResId,
            modeLabel,
            preview.babyCount,
            preview.feedingCount,
            preview.sleepCount,
            preview.eventCount,
            preview.childDailyCount
        )
        return BabyCareAlertDialog.showConfirm(
            context = requireContext(),
            title = getString(com.zero.common.R.string.backup_import_confirm_title),
            content = content,
            confirmText = getString(com.zero.common.R.string.confirm),
            cancelText = getString(com.zero.common.R.string.cancel),
            onConfirm = {
                if (acceptsImportCallback(prompt, epoch)) vm.confirmImport(prompt.id)
            },
            onCancel = { if (acceptsImportCallback(prompt, epoch)) vm.cancelImport(prompt.id) }
        )
    }

    /**
     * 导入完成报告
     */
    private fun showImportReport(committed: CommittedBackupImport?) {
        if (committed == null || displayedImportCommitId == committed.commitId) return
        dismissImportReportDialog()
        val report = committed.report
        displayedImportCommitId = committed.commitId
        val epoch = importReportEpoch
        val modeLabel = when (report.strategy) {
            BackupImportStrategy.OVERWRITE -> getString(com.zero.common.R.string.backup_import_mode_overwrite)
            BackupImportStrategy.MERGE -> getString(com.zero.common.R.string.backup_import_mode_merge)
        }
        val content = getString(
            com.zero.common.R.string.backup_import_report_format,
            modeLabel,
            report.babyInserted,
            report.babyMatched,
            report.babyDuplicateInBackup,
            report.feedingInserted,
            report.feedingSkipped,
            report.sleepInserted,
            report.sleepSkipped,
            report.eventInserted,
            report.eventSkipped,
            report.childDailyInserted,
            report.childDailyUpdated
        )
        importReportDialog = BabyCareAlertDialog.showAlert(
            context = requireContext(),
            title = getString(com.zero.common.R.string.backup_import_report_title),
            content = content
        ).also { popup ->
            popup.setOnDismissListener {
                // 旋转、隐藏和旧窗口的回调不消费收据；只有当前页面的真实关闭才确认已读。
                if (importReportEpoch != epoch || displayedImportCommitId != committed.commitId || !canShowImportUi()) return@setOnDismissListener
                displayedImportCommitId = null
                importReportDialog = null
                vm.consumeImportResult(committed.commitId)
            }
        }
    }

    private fun handleReportClick(item: BackupReportItem) {
        vm.loadReport(item)
    }

    private fun handleReportLongClick(item: BackupReportItem) {
        vm.requestReportDeletion(item)
    }

    /** 历史报告窗口由 VM 描述；生命周期关闭只撤下窗口，不确认删除、不丢失详情。 */
    private fun renderReportAction() {
        if (!canShowImportUi()) return
        val prompt = vm.reportPrompt.value
        if (prompt == null) { dismissReportActionDialog(); return }
        if (displayedReportActionId == prompt.id) return
        val item = when (prompt.action) {
            BackupReportPrompt.Action.DETAIL -> when (val state = vm.reportLoadState.value) {
                is UiState.Success -> state.data?.takeIf { it.filePath == prompt.filePath } ?: return
                is UiState.Error -> {
                    ToastUtils.showShort(state.messageFor(requireContext()))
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
        val confirm = {
            if (acceptsReportAction(prompt.id, epoch)) vm.confirmReportPrompt(prompt.id)
        }
        val cancel = {
            if (acceptsReportAction(prompt.id, epoch)) vm.dismissReportPrompt(prompt.id)
        }
        reportActionDialog = when (prompt.action) {
            BackupReportPrompt.Action.DETAIL -> showReportDetail(requireNotNull(item), confirm, cancel)
            BackupReportPrompt.Action.DELETE -> BabyCareAlertDialog.showConfirm(
                requireContext(), getString(com.zero.common.R.string.backup_report_delete_title),
                getString(com.zero.common.R.string.backup_report_delete_confirm_format, requireNotNull(item).fileName),
                onConfirm = confirm, onCancel = cancel
            )
            BackupReportPrompt.Action.CLEAR -> BabyCareAlertDialog.showConfirm(
                requireContext(), getString(com.zero.common.R.string.backup_report_clear_title),
                getString(com.zero.common.R.string.backup_report_clear_confirm),
                onConfirm = confirm, onCancel = cancel
            )
        }.also { popup ->
            popup.setOnDismissListener {
                if (acceptsReportAction(prompt.id, epoch)) vm.dismissReportPrompt(prompt.id)
            }
        }
    }

    private fun acceptsReportAction(id: String, epoch: Long): Boolean =
        reportActionEpoch == epoch && displayedReportActionId == id && canShowImportUi()

    private fun updateReportList(list: List<BackupReportItem>) {
        reportAdapter.items = list
        val isEmpty = list.isEmpty()
        binding.rvBackupReports.visibility = if (isEmpty) View.GONE else View.VISIBLE
        binding.tvReportEmpty.visibility = if (isEmpty) View.VISIBLE else View.GONE
    }

    private fun showReportDetail(item: BackupReportItem, confirm: () -> Unit, cancel: () -> Unit): BabyCareDialogHandle {
        val report = requireNotNull(item.report)
        val modeLabel = when (report.strategy) {
            com.zero.babydata.backup.BackupImportStrategy.OVERWRITE ->
                getString(com.zero.common.R.string.backup_import_mode_overwrite)
            com.zero.babydata.backup.BackupImportStrategy.MERGE ->
                getString(com.zero.common.R.string.backup_import_mode_merge)
        }
        val content = getString(
            com.zero.common.R.string.backup_import_report_format,
            modeLabel,
            report.babyInserted,
            report.babyMatched,
            report.babyDuplicateInBackup,
            report.feedingInserted,
            report.feedingSkipped,
            report.sleepInserted,
            report.sleepSkipped,
            report.eventInserted,
            report.eventSkipped,
            report.childDailyInserted,
            report.childDailyUpdated
        )
        return BabyCareAlertDialog.showConfirm(
            context = requireContext(),
            title = getString(com.zero.common.R.string.backup_import_report_detail_title),
            content = content,
            confirmText = getString(com.zero.common.R.string.backup_import_report_export),
            cancelText = getString(com.zero.common.R.string.cancel),
            onConfirm = confirm,
            onCancel = cancel
        )
    }

    private fun showExportHint(fileName: String, hintResId: Int) {
        BabyCareAlertDialog.showAlert(
            context = requireContext(),
            title = getString(com.zero.common.R.string.tip),
            content = getString(hintResId, fileName)
        )
    }

    /**
     * 去重分钟选择
     */
    private fun showDedupPicker(current: Int) {
        val options = vm.getAllowedDedupMinutes()
        BabyCareChoiceSheet.show(
            context = requireContext(),
            title = getString(com.zero.common.R.string.backup_dedup_title),
            options = options.map {
                ChoiceOption(
                    value = it,
                    label = formatDedupMinutes(it)
                )
            },
            selectedValue = current,
            onSelected = { vm.setDedupMinutes(it) }
        )
    }

    /**
     * 去重分钟文案
     */
    private fun formatDedupMinutes(minutes: Int): String {
        return if (minutes <= 0) {
            getString(com.zero.common.R.string.backup_dedup_off)
        } else {
            getString(com.zero.common.R.string.backup_dedup_value_format, minutes)
        }
    }

    /** 返回只是回到上一页，交给页面栈弹出，预测返回才能跟手。 */
    override fun interceptsSystemBack(): Boolean = false

    override fun onSystemBackPressed(): Boolean {
        handleBack()
        return true
    }

    override fun onDestroyView() {
        dismissFailureDialog()
        dismissReportActionDialog()
        dismissImportDialog()
        dismissImportReportDialog()
        binding.rvBackupReports.adapter = null
        super.onDestroyView()
    }

    override fun onPause() {
        dismissFailureDialog()
        dismissReportActionDialog()
        // Activity 重建、系统选择器和离开前台都只撤下窗口，不取消用户正在确认的导入。
        dismissImportDialog()
        dismissImportReportDialog()
        binding.pageState.hide()
        super.onPause()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (hidden) {
            dismissFailureDialog()
            dismissReportActionDialog()
            dismissImportDialog()
            dismissImportReportDialog()
            // 启动时页面以隐藏状态加入，此时还没有视图。
            if (view != null) binding.pageState.hide()
        } else {
            renderImportPrompt()
            renderImportResult()
            renderReportAction()
            renderReportFeedback()
            renderPendingExports()
        }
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

    private fun handleBack() {
        val returnTarget = (mainVm.navTarget.value as? NavTarget.Backup)?.returnTarget ?: NavTarget.Settings()
        mainVm.navigateTo(returnTarget)
    }
}
