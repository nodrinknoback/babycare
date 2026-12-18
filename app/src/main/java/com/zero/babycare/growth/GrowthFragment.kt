package com.zero.babycare.growth

import android.os.Bundle
import android.view.View
import android.widget.PopupWindow
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import androidx.recyclerview.widget.LinearLayoutManager
import com.zero.babycare.MainViewModel
import com.zero.babycare.R
import com.zero.babycare.databinding.FragmentGrowthBinding
import com.zero.babycare.growth.adapter.GrowthRecordAdapter
import com.zero.babycare.growth.model.GrowthGuide
import com.zero.babycare.growth.model.GrowthMetric
import com.zero.babycare.growth.model.GrowthRowUiModel
import com.zero.babycare.growth.model.GrowthUiState
import com.zero.babycare.home.record.RecordFeedback
import com.zero.babycare.home.record.RecordUndo
import com.zero.babycare.home.record.event.EventFormSheet
import com.zero.babycare.home.record.event.OtherRecordsController
import com.zero.babycare.navigation.BackPressHandler
import com.zero.babycare.navigation.NavTarget
import com.zero.babycare.navigation.showBackUnlessTopLevel
import com.zero.common.ext.launchInLifecycle
import com.zero.components.base.BaseFragment
import com.zero.components.base.applyNavigationBarPadding
import com.zero.components.dialog.BabyCareActionMenu
import com.zero.components.dialog.DialogRestorer
import com.zero.components.widget.BabyCareSnackbar
import com.zero.components.widget.GroupedInsetDecoration
import com.zero.components.widget.ToolbarAction
import kotlinx.coroutines.flow.combine
import com.zero.common.R as CommonR

/**
 * 成长页：体重 / 身高 / 头围按月龄画在 WHO 百分位带上，下面是测量记录。
 *
 * 只负责按状态渲染和转发操作；图表和列表由 [GrowthViewModel] 组装。
 * 右上角「+」添加当前指标的测量，列表点按修改、长按「编辑 / 删除」，删除不确认、可撤销。
 * 缺性别或生日时标题下给补填入口，资料页保存后退回这里重新加载。
 */
class GrowthFragment : BaseFragment<FragmentGrowthBinding>(), BackPressHandler {

    companion object {
        private const val DIALOG_EVENT_FORM = "event_form"
    }

    /** 小表单：旋转、分屏重建后按记录重新弹出。 */
    private val dialogs = DialogRestorer()

    private val vm by viewModels<GrowthViewModel>()
    private val mainVm: MainViewModel by lazy { activityViewModels<MainViewModel>().value }

    private lateinit var recordAdapter: GrowthRecordAdapter
    private var actionMenu: PopupWindow? = null
    private var renderedState: GrowthUiState? = null
    private var shownError: String? = null

    override fun initView(view: View, savedInstanceState: Bundle?) {
        super.initView(view, savedInstanceState)
        // Edge-to-edge：滚动内容可以滑到导航栏后面，最后一项让出导航栏高度。
        binding.scrollGrowth.applyNavigationBarPadding()
        binding.pageState.applyNavigationBarPadding()

        binding.toolbar.title = getString(CommonR.string.event_category_growth)
        binding.toolbar.showBackUnlessTopLevel(this, mainVm.navStack.value) { mainVm.navigateBack() }
        binding.toolbar.bindLargeTitle(binding.tvLargeTitle, binding.scrollGrowth)
        binding.toolbar.setActions(listOf(ToolbarAction(
            iconRes = CommonR.drawable.ic_sym_plus, contentDescription = getString(CommonR.string.add_record)
        ))) { vm.addMeasurement() }

        // 分段只放短名称（英文「Head」），完整的「头围」名称留给记录标题和图表读屏
        binding.segMetric.setSegments(listOf(
            getString(CommonR.string.event_growth_weight),
            getString(CommonR.string.event_growth_height),
            getString(R.string.growth_segment_head)
        ))
        binding.segMetric.onSegmentSelected = { index -> vm.selectMetric(GrowthMetric.entries[index]) }
        binding.btnCompleteProfile.setOnClickListener { openProfileEditor() }
        setupRecords()

        dialogs.restore(savedInstanceState) { key, args ->
            if (key == DIALOG_EVENT_FORM) showEventForm(args)
        }
    }

    override fun initData(view: View, savedInstanceState: Bundle?) {
        super.initData(view, savedInstanceState)
        syncCurrentBaby(refresh = true)
        observeData()
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        // 从资料页、设置页（换单位）退回来时重新加载
        if (!hidden && isCurrentGrowthTarget()) syncCurrentBaby(refresh = true)
    }

    override fun onResume() {
        super.onResume()
        if (!isHidden && isCurrentGrowthTarget()) vm.onResumed()
    }

    private fun setupRecords() {
        recordAdapter = GrowthRecordAdapter(
            onEdit = { row -> vm.editMeasurement(row.recordId) },
            onLongPress = ::showRecordMenu,
            onDelete = { row -> vm.deleteMeasurement(row.recordId) }
        )
        binding.rvRecords.layoutManager = LinearLayoutManager(requireContext())
        binding.rvRecords.adapter = recordAdapter
        // 整个列表是一组：卡片底、首尾圆角，分隔线从文字处开始
        val separatorInset = resources.getDimensionPixelSize(CommonR.dimen.page_horizontal_padding)
        binding.rvRecords.addItemDecoration(GroupedInsetDecoration(
            requireContext(), groupKeyOf = { 0 }, separatorInsetOf = { separatorInset }, horizontalInset = 0
        ))
    }

    private fun observeData() {
        launchInLifecycle {
            // 等待真实宝宝快照；同一页面内切换宝宝时也不能继续显示旧宝宝的曲线。
            combine(mainVm.currentBaby, mainVm.babyDataLoaded, mainVm.navTarget) { _, _, _ -> Unit }
                .collect { syncCurrentBaby(refresh = false) }
        }
        launchInLifecycle { vm.uiState.collect(::render) }
        launchInLifecycle { vm.otherRecords.results.collect(::handleOtherResult) }
    }

    // ==================== 渲染 ====================

    private fun render(state: GrowthUiState) {
        if (renderPageState(state)) return
        val previous = renderedState
        renderedState = state
        val content = state.content ?: return
        binding.progressLocal.visibility = if (state.isLoading) View.VISIBLE else View.INVISIBLE
        binding.segMetric.setSelectedIndex(state.metric.ordinal, animate = previous != null, notify = false)
        binding.tvSubtitle.text = content.ageText
        binding.tvSubtitle.visibility = if (content.ageText == null) View.GONE else View.VISIBLE
        // 无生日时仍保留局部转圈位，防止刷新阶段整个副标题行被收起导致看不到加载状态。
        binding.subtitleRow.visibility = if (content.ageText != null || state.isLoading) View.VISIBLE else View.GONE
        binding.btnCompleteProfile.visibility = if (content.guide == null) View.GONE else View.VISIBLE
        content.guide?.let { binding.btnCompleteProfile.setText(guideTextRes(it)) }

        if (previous == null || previous.content != content || previous.metric != state.metric) {
            val metric = content.metrics[state.metric] ?: return
            val chart = metric.chart
            binding.chartCard.visibility = if (chart == null) View.GONE else View.VISIBLE
            if (chart != null) binding.growthChart.setChart(chart)
            binding.llLegend.visibility = if (chart?.bands == null) View.GONE else View.VISIBLE
            binding.tvBeyondWho.visibility = if (metric.beyondWhoRange) View.VISIBLE else View.GONE
            recordAdapter.submitList(metric.rows)
            binding.rvRecords.visibility = if (metric.rows.isEmpty()) View.GONE else View.VISIBLE
            binding.tvRecordsEmpty.visibility = if (metric.rows.isEmpty()) View.VISIBLE else View.GONE
        }
        // 已有内容时加载失败不清屏，提示一次即可
        if (state.errorMessage != null && state.errorMessage != shownError) {
            BabyCareSnackbar.show(binding.root, state.errorMessage)
        }
        shownError = state.errorMessage
    }

    /** 还没有内容时：宝宝快照未到或第一次加载显示页面级转圈，失败显示重试；有内容后不再整页遮挡。 */
    private fun renderPageState(state: GrowthUiState): Boolean {
        val blocking = when {
            !mainVm.babyDataLoaded.value || (state.content == null && state.errorMessage == null) -> {
                binding.pageState.showLoading(CommonR.string.loading)
                true
            }
            state.content == null -> {
                binding.pageState.showMessage(
                    message = state.errorMessage.orEmpty(),
                    actionText = getString(CommonR.string.retry),
                    onAction = vm::refreshData
                )
                true
            }
            else -> {
                binding.pageState.hide()
                false
            }
        }
        binding.pageState.visibility = if (blocking) View.VISIBLE else View.GONE
        binding.scrollGrowth.visibility = if (blocking) View.INVISIBLE else View.VISIBLE
        if (blocking) {
            renderedState = null
            shownError = state.errorMessage
        }
        return blocking
    }

    private fun guideTextRes(guide: GrowthGuide): Int = when (guide) {
        GrowthGuide.GENDER_AND_BIRTHDAY -> R.string.growth_guide_missing_both
        GrowthGuide.BIRTHDAY -> R.string.growth_guide_missing_birthday
        GrowthGuide.GENDER -> R.string.growth_guide_missing_gender
    }

    // ==================== 操作 ====================

    private fun showRecordMenu(anchor: View, row: GrowthRowUiModel) {
        actionMenu?.dismiss()
        actionMenu = BabyCareActionMenu.show(anchor, listOf(
            BabyCareActionMenu.Item(getString(CommonR.string.edit)) { vm.editMeasurement(row.recordId) },
            BabyCareActionMenu.Item(getString(CommonR.string.action_delete), destructive = true) {
                vm.deleteMeasurement(row.recordId)
            }
        ))
    }

    /** 体重、身高、头围的小表单：新增带「上次 6.6 kg」提示，修改时可删除。 */
    private fun showEventForm(args: Bundle?) {
        args ?: return
        var sheet: EventFormSheet? = null
        dialogs.show(DIALOG_EVENT_FORM, argsProvider = { sheet?.state() }) {
            EventFormSheet.show(requireContext(), args, EventFormSheet.Callbacks(
                onSave = vm::saveMeasurement,
                onDelete = { record -> vm.otherRecords.delete(record) }
            )).also { sheet = it }
        }
    }

    private fun handleOtherResult(result: OtherRecordsController.Result) {
        val activity = activity ?: return
        when (result) {
            is OtherRecordsController.Result.OpenForm -> showEventForm(result.form.toBundle())
            is OtherRecordsController.Result.Added -> RecordFeedback.showAdded(activity, result.record)
            is OtherRecordsController.Result.Edited -> RecordFeedback.showEdited(activity, result.before, result.after)
            is OtherRecordsController.Result.Deleted ->
                RecordFeedback.showDeleted(activity, RecordUndo.RestoreDeleted(result.deleted))
            is OtherRecordsController.Result.Failed ->
                BabyCareSnackbar.show(activity.findViewById(android.R.id.content), getString(result.messageRes))
            is OtherRecordsController.Result.OpenSheet, is OtherRecordsController.Result.OpenTimer -> Unit
        }
    }

    // ==================== 导航与宝宝 ====================

    private fun isCurrentGrowthTarget(): Boolean = mainVm.navTarget.value is NavTarget.Growth

    /** 补填性别 / 生日：资料页保存后退回这里，onHiddenChanged 重新加载出百分位带。 */
    private fun openProfileEditor() {
        val babyId = mainVm.getCurrentBabyInfo()?.babyId ?: return
        mainVm.navigateTo(NavTarget.BabyInfo.edit(babyId, returnTarget = NavTarget.Growth))
    }

    /** 返回只是回到上一页，交给页面栈弹出，预测返回才能跟手。 */
    override fun interceptsSystemBack(): Boolean = false

    override fun onSystemBackPressed(): Boolean {
        mainVm.navigateBack()
        return true
    }

    /** 仅当前成长页消费已加载的宝宝；冷恢复时 Room 还没给出首个快照，不能把 null 当成没有宝宝。 */
    private fun syncCurrentBaby(refresh: Boolean) {
        if (isHidden || !isCurrentGrowthTarget() || !mainVm.babyDataLoaded.value) {
            render(vm.uiState.value)
            return
        }
        val babyId = mainVm.getCurrentBabyInfo()?.babyId
        if (babyId == null) {
            // 没有宝宝时首次启动流程会换掉根页面，这里只清掉旧内容
            vm.setBabyId(0)
        } else if (vm.uiState.value.babyId != babyId) {
            vm.setBabyId(babyId)
        } else if (refresh) {
            vm.refreshData()
        }
        render(vm.uiState.value)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        dialogs.save(outState)
    }

    override fun onDestroyView() {
        dialogs.dismiss()
        actionMenu?.dismiss()
        actionMenu = null
        binding.rvRecords.adapter = null
        renderedState = null
        super.onDestroyView()
    }
}
