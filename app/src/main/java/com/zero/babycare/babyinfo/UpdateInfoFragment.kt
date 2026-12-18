package com.zero.babycare.babyinfo

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.EditorInfo
import androidx.core.content.ContextCompat
import androidx.fragment.app.activityViewModels
import com.zero.babycare.MainActivity
import com.zero.babycare.MainViewModel
import com.zero.babycare.R
import com.zero.babycare.databinding.FragmentUpdateInfoBinding
import com.zero.babycare.navigation.BackPressHandler
import com.zero.babycare.navigation.NavTarget
import com.zero.babycare.navigation.PageStackNavigator
import com.zero.babydata.entity.BabyInfo
import com.zero.common.ext.launchInLifecycle
import com.zero.common.theme.ThemeManager
import com.zero.common.util.BabyGender
import com.zero.components.base.BaseFragment
import com.zero.components.base.applyNavigationBarPadding
import com.zero.components.dialog.BabyCareAlertDialog
import com.zero.components.dialog.BabyCareChoiceSheet
import com.zero.components.dialog.BabyCareDateTimeSheet
import com.zero.components.dialog.DialogRestorer
import com.zero.components.dialog.ChoiceOption
import com.zero.components.dialog.DateTimeMode
import com.zero.components.motion.BabyCareHaptics
import com.zero.components.widget.BabyCareSnackbar
import com.zero.components.widget.FormRowView
import com.zero.components.widget.ToolbarAction
import kotlinx.coroutines.flow.combine
import java.text.DateFormat
import java.util.Date

/**
 * 宝宝资料：新建（含首次启动第 ② 步）和编辑共用一页。
 *
 * - 两组表单：基本信息（名字、生日、性别分段）、出生档案（出生体重、出生身高跟随单位设置，血型）；名字必填，其余可空。
 * - 首次启动时顶部写步骤、出生档案先折叠；保存成功后不在这里跳转，由根页面规则带到下一步。
 * - 编辑时最下方红字「删除 某某」，单宝宝也能删；删掉最后一个宝宝后回到欢迎页（根页面规则）。
 * - 草稿、提交身份和保存结果都在 Activity 作用域的 [UpdateInfoViewModel] 里，旋转、进程恢复后表单不丢；
 *   表单改过才在返回时确认放弃，没改过直接交给页面栈（预测返回跟手）。
 */
class UpdateInfoFragment : BaseFragment<FragmentUpdateInfoBinding>(), BackPressHandler {
    companion object {
        fun create(): UpdateInfoFragment = UpdateInfoFragment()

        /** 性别分段的顺序：男孩、女孩、暂不填写（空 code）。 */
        private val GENDER_SEGMENTS = listOf(BabyGender.BOY, BabyGender.GIRL, "")
        private const val ONBOARDING_STEP = 2
        private const val ONBOARDING_STEP_COUNT = 3

        private const val DIALOG_DELETE = "delete"
        private const val DIALOG_DISCARD = "discard"
        private const val DIALOG_BLOOD_TYPE = "blood_type"
        private const val DIALOG_BIRTHDAY = "birthday"
        private const val STATE_BIRTH_EXPANDED = "birth_profile_expanded"

        /** 血型使用语言无关的稳定编码，展示时再映射为当前语言文案，切换语言不破坏旧记录。 */
        private const val BLOOD_UNKNOWN_CODE = "UNKNOWN"
        private val BLOOD_TYPE_OPTIONS = listOf(
            "A" to com.zero.common.R.string.blood_type_a,
            "B" to com.zero.common.R.string.blood_type_b,
            "AB" to com.zero.common.R.string.blood_type_ab,
            "O" to com.zero.common.R.string.blood_type_o,
            BLOOD_UNKNOWN_CODE to com.zero.common.R.string.blood_type_unknown
        )
        private val LEGACY_UNKNOWN_BLOOD_LABELS = setOf("未知", "unknown", "不明", "알 수 없음")
    }

    // 页面出栈即销毁，但保存在 ViewModel 里进行，离开页面后要继续完成：作用域放在 Activity 上。
    private val vm by activityViewModels<UpdateInfoViewModel>()
    private val mainVm by activityViewModels<MainViewModel>()

    /** 这一页自己的导航目标（入栈时写进 arguments），不读 MainViewModel 的栈顶。 */
    private val target: NavTarget.BabyInfo?
        get() = PageStackNavigator.targetOf(this) as? NavTarget.BabyInfo

    /** 当前编辑的宝宝（编辑模式时有值）。 */
    private var editingBaby: BabyInfo? = null
    private val isEditMode: Boolean get() = editingBaby != null

    /** 表单内部保存稳定性别 code，展示文案只在 UI 层按当前语言解析。 */
    private var selectedGenderCode: String = ""
    private var birthdayTimestamp: Long? = null
    private var birthdayText = ""
    private var bloodType = ""

    /** 页面进入某个模式后的初始表单值，用于判断是否真的改过。 */
    private var initialSnapshot = BabyInfoFormSnapshot()
    private var activeTargetKey: String? = null
    private var isRestoringForm = false
    // 表单上的面板和确认框：旋转、分屏重建后按记录重新弹出。
    private val dialogs = DialogRestorer()
    /** 重建前开着的弹窗：等表单按草稿恢复完再弹（删除确认要知道是哪个宝宝，放弃确认要比对改动）。 */
    private var pendingDialogKey: String? = null
    private var primaryActionText: String = ""
    private var lastInterceptsBack = false
    /** 首次启动模式下手动展开出生档案后跨旋转保留展开态。 */
    private var birthProfileExpanded = false

    override fun initView(view: View, savedInstanceState: Bundle?) {
        super.initView(view, savedInstanceState)
        // Edge-to-edge：贴到屏幕底部的内容让出导航栏高度，滚动内容可以滑到导航栏后面。
        binding.scrollBabyInfo.applyNavigationBarPadding()
        binding.pageState.applyNavigationBarPadding()
        binding.toolbar.showBackButton { goBack() }

        binding.rowBirthday.setOnClickListener { showBirthdayPickerSheet() }
        binding.rowBloodType.setOnClickListener { showBloodTypeSheet() }
        binding.segGender.setSegments(listOf(
            getString(com.zero.common.R.string.baby_gender_boy_label),
            getString(com.zero.common.R.string.baby_gender_girl_label),
            getString(R.string.gender_unspecified)
        ))
        binding.segGender.contentDescription = getString(com.zero.common.R.string.babyGender)
        binding.segGender.onSegmentSelected = { index ->
            selectedGenderCode = GENDER_SEGMENTS.getOrElse(index) { "" }
            renderAvatar()
            refreshPrimaryActionState()
        }
        binding.rowBirthExpand.setOnClickListener { expandBirthProfile() }
        binding.btnDeleteBaby.setOnClickListener { showDeleteConfirm() }
        birthProfileExpanded = savedInstanceState?.getBoolean(STATE_BIRTH_EXPANDED) ?: false
        bindFormWatchers()
        dialogs.restore(savedInstanceState) { key, _ -> pendingDialogKey = key }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_BIRTH_EXPANDED, birthProfileExpanded)
        dialogs.save(outState)
    }

    override fun initData(view: View, savedInstanceState: Bundle?) {
        super.initData(view, savedInstanceState)
        launchInLifecycle {
            // 先恢复当前表单，再消费保存结果；冷启动的宝宝加载不能让旧结果抢先导航。
            combine(mainVm.babyDataLoaded, vm.saveState) { loaded, state -> loaded to state }
                .collect { (loaded, state) ->
                    if (loaded && !isHidden) refreshPageMode()
                    if (loaded) renderSaveState(state)
                }
        }
        launchInLifecycle {
            vm.unitState.collect(::bindUnitLabels)
        }
        launchInLifecycle {
            mainVm.deletingBabyIds.collect {
                if (!isHidden) refreshPageMode()
                refreshPrimaryActionState()
            }
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (view == null) return
        if (!hidden) refreshPageMode()
        else dismissFormDialog()
    }

    override fun onResume() {
        super.onResume()
        if (!isHidden) refreshPageMode()
    }

    override fun onPause() {
        // 弹窗不在这里关：旋转时 onPause 早于保存状态，关掉就记不住了；回调由 currentFormGuard 兜底。
        binding.pageState.hide()
        super.onPause()
    }

    override fun onDestroyView() {
        // Fragment 实例可在销毁 View 后继续存在，新 View 必须重新渲染，草稿仍由 ViewModel 保留。
        activeTargetKey = null
        primaryActionText = ""
        dismissFormDialog()
        super.onDestroyView()
    }

    override fun onDestroy() {
        // 页面出栈（返回、保存完成、首次启动换根页面）才结束本次草稿；旋转重建不算。
        if (isRemoving && activity?.isChangingConfigurations != true) vm.clearDraft()
        super.onDestroy()
    }

    // ==================== 模式与表单 ====================

    /** 按导航参数进入新建或编辑模式；同一目标重复调用只刷新生日显示。 */
    private fun refreshPageMode() {
        if (!mainVm.babyDataLoaded.value) return
        val target = target ?: return
        // 删除过程中的 Room 快照可能先于完成意图到达，等统一结果再动。
        if (mainVm.isDeletingBaby(target.babyId)) return
        if (target.mode == NavTarget.BabyInfo.Mode.EDIT && target.babyId?.let(mainVm::getBabyById) == null) {
            // 编辑对象已被删除时不能转成新建，否则同一份表单可能误创建另一个宝宝。
            if (mainVm.navTarget.value == target) mainVm.navigateBack()
            return
        }
        val targetKey = target.key()
        if (activeTargetKey == targetKey) {
            refreshBirthdayDisplay()
            return
        }
        dismissFormDialog()
        val draft = vm.getDraft(targetKey, target.babyId?.let(mainVm::getBabyById)?.stableId)
        activeTargetKey = targetKey
        isRestoringForm = true
        vm.refreshUnitState(draft)
        editingBaby = if (target.mode == NavTarget.BabyInfo.Mode.EDIT) target.babyId?.let(mainVm::getBabyById) else null
        renderMode(target)
        val baby = editingBaby
        if (baby != null) fillForm(baby) else clearForm()
        initialSnapshot = currentSnapshot()
        if (draft != null) {
            initialSnapshot = draft.initial
            selectedGenderCode = draft.form.genderCode
            binding.rowName.value = draft.form.name
            restoreBirthdayInput(draft.form, draft.initial)
            renderGender()
            binding.rowWeight.value = draft.form.weight
            binding.rowHeight.value = draft.form.height
            renderBloodType(draft.form.bloodType)
            // 首次启动时用户已经填过出生档案，恢复后保持展开。
            if (draft.form.weight.isNotBlank() || draft.form.height.isNotBlank() || draft.form.bloodType.isNotBlank()) {
                setBirthProfileCollapsed(false)
            }
        }
        renderAvatar()
        isRestoringForm = false
        refreshPrimaryActionState()
        reopenPendingDialog()
    }

    private fun reopenPendingDialog() {
        val key = pendingDialogKey ?: return
        pendingDialogKey = null
        when (key) {
            DIALOG_DELETE -> showDeleteConfirm()
            DIALOG_DISCARD -> if (currentSnapshot() != initialSnapshot) showDiscardConfirm()
            DIALOG_BLOOD_TYPE -> showBloodTypeSheet()
            DIALOG_BIRTHDAY -> showBirthdayPickerSheet()
        }
    }

    /** 标题、步骤、主操作、删除按钮与出生档案折叠状态。 */
    private fun renderMode(target: NavTarget.BabyInfo) {
        val baby = editingBaby
        val title = getString(if (baby != null) R.string.baby_profile_title else R.string.baby_profile_add_title)
        binding.toolbar.title = title
        binding.tvLargeTitle.text = title
        binding.toolbar.bindLargeTitle(binding.tvLargeTitle, binding.scrollBabyInfo)
        binding.tvOnboardingStep.visibility = if (target.onboarding) View.VISIBLE else View.GONE
        if (target.onboarding) {
            binding.tvOnboardingStep.text = getString(R.string.onboarding_step_format, ONBOARDING_STEP, ONBOARDING_STEP_COUNT)
        }
        primaryActionText = getString(if (baby != null) com.zero.common.R.string.save else com.zero.common.R.string.finish)
        binding.btnDeleteBaby.visibility = if (baby != null) View.VISIBLE else View.GONE
        baby?.let { binding.btnDeleteBaby.text = getString(R.string.delete_baby_named, it.name) }
        setBirthProfileCollapsed(target.onboarding && !birthProfileExpanded)
    }

    private fun setBirthProfileCollapsed(collapsed: Boolean) {
        if (!collapsed) birthProfileExpanded = true
        binding.groupBirthExpand.visibility = if (collapsed) View.VISIBLE else View.GONE
        binding.tvBirthTitle.visibility = if (collapsed) View.GONE else View.VISIBLE
        binding.groupBirth.visibility = if (collapsed) View.GONE else View.VISIBLE
    }

    private fun expandBirthProfile() {
        if (binding.groupBirth.visibility == View.VISIBLE) return
        setBirthProfileCollapsed(false)
        // 展开后让出生档案露出来，并把读屏焦点移到组标题。
        binding.groupBirth.post {
            if (view == null) return@post
            binding.scrollBabyInfo.smoothScrollTo(0, binding.tvBirthTitle.top)
            binding.tvBirthTitle.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_FOCUSED)
        }
    }

    private fun clearForm() {
        selectedGenderCode = ""
        binding.rowName.value = ""
        renderBirthdayInput(null)
        renderGender()
        binding.rowWeight.value = ""
        binding.rowHeight.value = ""
        renderBloodType("")
    }

    private fun fillForm(baby: BabyInfo) {
        binding.rowName.value = baby.name
        selectedGenderCode = BabyGender.normalize(baby.gender)
        renderGender()
        renderBirthdayInput(baby.birthDate.takeIf { it > 0L })
        binding.rowWeight.value = if (baby.birthWeight > 0) vm.formatBirthWeight(baby.birthWeight) else ""
        binding.rowHeight.value = if (baby.birthHeight > 0) vm.formatBirthHeight(baby.birthHeight) else ""
        renderBloodType(baby.bloodType)
    }

    private fun renderGender() {
        binding.segGender.setSelectedIndex(GENDER_SEGMENTS.indexOf(selectedGenderCode).coerceAtLeast(0), animate = false)
    }

    private fun renderBloodType(value: String) {
        bloodType = normalizeBloodTypeCode(value)
        binding.rowBloodType.value = bloodTypeDisplayLabel(bloodType)
    }

    private fun normalizeBloodTypeCode(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val upper = trimmed.uppercase()
        if (upper in setOf("A", "B", "AB", "O", BLOOD_UNKNOWN_CODE)) return upper
        if (trimmed.lowercase() in LEGACY_UNKNOWN_BLOOD_LABELS ||
            trimmed == getString(com.zero.common.R.string.blood_type_unknown)
        ) {
            return BLOOD_UNKNOWN_CODE
        }
        return trimmed
    }

    private fun bloodTypeDisplayLabel(code: String): String {
        if (code.isEmpty()) return ""
        val match = BLOOD_TYPE_OPTIONS.firstOrNull { it.first == code }
        return match?.let { getString(it.second) } ?: code
    }

    /** 头像：名字里的一个字 + 底色（主题色跟随性别时按这里选的性别，固定主题色时用该色）。 */
    private fun renderAvatar() {
        val name = binding.rowName.value?.toString()?.trim().orEmpty()
        binding.avatarProfile.setName(name.ifEmpty { null })
        val color = ThemeManager.colorFor(selectedGenderCode)
        binding.avatarProfile.setCircleColor(ContextCompat.getColor(requireContext(), color.brandColorRes))
    }

    /** 出生体重 / 身高的单位跟随设置页；同步写入输入框读屏标签，TalkBack 可直接听出当前单位。 */
    private fun bindUnitLabels(unitState: BabyInfoUnitState) {
        val weightUnit = getString(unitState.weightUnitLabelResId)
        val heightUnit = getString(unitState.heightUnitLabelResId)
        binding.rowWeight.suffix = weightUnit
        binding.rowHeight.suffix = heightUnit
        binding.rowWeight.editText.contentDescription = getString(
            com.zero.common.R.string.accessibility_pair_format,
            getString(com.zero.common.R.string.babyWeight),
            weightUnit
        )
        binding.rowHeight.editText.contentDescription = getString(
            com.zero.common.R.string.accessibility_pair_format,
            getString(com.zero.common.R.string.babyHeight),
            heightUnit
        )
    }

    // ==================== 保存与删除 ====================

    private fun renderSaveState(state: BabyInfoSaveState) {
        val target = target ?: return
        if (state is BabyInfoSaveState.Saving) {
            // 保存中在页面内转圈并挡住表单，超过 300ms 才出现。
            if (!isHidden && target == state.target) {
                binding.pageState.showLoading(com.zero.common.R.string.loading, delayMillis = 300L)
            }
        } else {
            binding.pageState.hide()
        }
        if (state is BabyInfoSaveState.Finished) {
            val belongs = !isHidden && state.belongsTo(vm.getDraft(state.target.key()), target)
            if (vm.consumeSaveResult(state) && belongs) {
                val error = state.errorRes
                if (error != null) {
                    BabyCareSnackbar.show(binding.root, getString(error))
                } else {
                    // Room 自动刷新当前宝宝和抽屉；页面关闭本身就是保存成功的反馈。
                    activeTargetKey = null
                    // 首次启动：有了宝宝后根页面规则会换到下一步，这里不跳转。
                    if (!state.target.onboarding) mainVm.navigateBack()
                    return
                }
            }
        }
        refreshPrimaryActionState()
    }

    private fun setPrimaryAction(text: String, enabled: Boolean) {
        binding.toolbar.setActions(listOf(ToolbarAction(text = text, enabled = enabled))) { saveBabyInfo() }
    }

    private fun saveBabyInfo() {
        val target = target ?: return
        if (isHidden || activeTargetKey != target.key() || vm.isSavePending || mainVm.isDeletingBaby(editingBaby?.babyId)) return
        val name = binding.rowName.value?.toString()?.trim().orEmpty()
        if (name.isEmpty()) {
            BabyCareHaptics.perform(binding.rowName, BabyCareHaptics.Moment.REJECT)
            binding.rowName.setError(getString(com.zero.common.R.string.nameIsNullTip))
            return
        }

        val baby = editingBaby?.copy() ?: BabyInfo()
        baby.name = name
        baby.gender = selectedGenderCode
        // 编辑页允许把非必填出生信息清空，保存时需要同步清掉旧值。
        baby.birthDate = vm.resolveBirthdayTimestamp(currentSnapshot()) ?: 0L

        val weightText = binding.rowWeight.value?.toString()?.trim().orEmpty()
        val parsedWeight = weightText.takeIf { it.isNotEmpty() }?.let(vm::parseBirthWeightToStorage)
        if (weightText.isNotEmpty() && parsedWeight == null) {
            showFieldError(binding.rowWeight)
            return
        }
        if (!isEditMode || weightText != initialSnapshot.weight.trim()) baby.birthWeight = parsedWeight ?: 0f

        val heightText = binding.rowHeight.value?.toString()?.trim().orEmpty()
        val parsedHeight = heightText.takeIf { it.isNotEmpty() }?.let(vm::parseBirthHeightToStorage)
        if (heightText.isNotEmpty() && parsedHeight == null) {
            showFieldError(binding.rowHeight)
            return
        }
        if (!isEditMode || heightText != initialSnapshot.height.trim()) baby.birthHeight = parsedHeight ?: 0f

        baby.bloodType = bloodType
        vm.save(baby, target)
    }

    /** 数值不合法：错误写在行下，并展开出生档案、聚焦到这一行。 */
    private fun showFieldError(row: FormRowView) {
        BabyCareHaptics.perform(row, BabyCareHaptics.Moment.REJECT)
        setBirthProfileCollapsed(false)
        row.setError(getString(com.zero.common.R.string.measurement_value_invalid))
        row.editText.requestFocus()
    }

    private fun showDeleteConfirm() {
        val baby = editingBaby ?: return
        if (mainVm.isDeletingBaby(baby.babyId) || vm.isSavePending) return
        val acceptsCallback = currentFormGuard()
        dialogs.show(DIALOG_DELETE) { BabyCareAlertDialog.showConfirm(
            context = requireContext(),
            title = getString(R.string.delete_baby_named, baby.name),
            content = getString(R.string.delete_baby_confirm_all, baby.name),
            confirmText = getString(com.zero.common.R.string.action_delete),
            onConfirm = { if (acceptsCallback()) mainVm.deleteBaby(baby) },
            isDestructive = true
        ) }
    }

    // ==================== 返回 ====================

    /** 表单改过才自己处理返回（先确认放弃）；没改过交给页面栈，预测返回跟手。 */
    override fun interceptsSystemBack(): Boolean =
        view != null && activeTargetKey != null && currentSnapshot() != initialSnapshot

    override fun onSystemBackPressed(): Boolean {
        goBack()
        return true
    }

    private fun goBack() {
        if (activeTargetKey == null || currentSnapshot() == initialSnapshot) leaveDiscardingDraft(currentFormGuard())
        else showDiscardConfirm()
    }

    private fun showDiscardConfirm() {
        val acceptsCallback = currentFormGuard()
        dialogs.show(DIALOG_DISCARD) { BabyCareAlertDialog.showConfirm(
            context = requireContext(),
            title = getString(com.zero.common.R.string.discard_changes_title),
            content = getString(com.zero.common.R.string.discard_changes_message),
            confirmText = getString(com.zero.common.R.string.action_discard),
            onConfirm = { leaveDiscardingDraft(acceptsCallback) },
            isDestructive = true
        ) }
    }

    private fun leaveDiscardingDraft(acceptsCallback: () -> Boolean) {
        if (!acceptsCallback()) return
        vm.clearDraft()
        activeTargetKey = null
        mainVm.navigateBack()
    }

    /** 弹窗可能晚于重建或切换目标返回，不能访问旧 View 或修改另一份资料。 */
    private fun currentFormGuard(): () -> Boolean {
        val expectedView = view
        val expectedTarget = target
        val expectedDraftId = expectedTarget?.let { vm.getDraft(it.key())?.draftId }
        return {
            expectedView != null && view === expectedView && !isHidden &&
                expectedTarget == mainVm.navTarget.value &&
                expectedTarget?.let { vm.getDraft(it.key())?.draftId } == expectedDraftId
        }
    }

    private fun dismissFormDialog() {
        dialogs.dismiss()
    }

    // ==================== 选择面板 ====================

    private fun showBloodTypeSheet() {
        val acceptsCallback = currentFormGuard()
        dialogs.show(DIALOG_BLOOD_TYPE) { BabyCareChoiceSheet.show(
            context = requireContext(),
            title = getString(com.zero.common.R.string.babyBloodType),
            options = BLOOD_TYPE_OPTIONS.map { (code, labelRes) -> ChoiceOption(code, getString(labelRes)) },
            selectedValue = bloodType.takeIf { it.isNotBlank() },
            onSelected = {
                if (acceptsCallback()) {
                    renderBloodType(it)
                    refreshPrimaryActionState()
                }
            }
        ) }
    }

    private fun showBirthdayPickerSheet() {
        val acceptsCallback = currentFormGuard()
        val initialTime = vm.resolveBirthdayTimestamp(currentSnapshot()) ?: System.currentTimeMillis()
        dialogs.show(DIALOG_BIRTHDAY) { BabyCareDateTimeSheet.show(
            context = requireContext(),
            title = getString(com.zero.common.R.string.babyBirthday),
            initialTime = initialTime,
            mode = DateTimeMode.DATE_TIME,
            maxTime = System.currentTimeMillis(),
            clearText = if (birthdayTimestamp != null) getString(com.zero.common.R.string.action_clear) else null,
            onClear = if (birthdayTimestamp != null) {
                {
                    if (acceptsCallback()) {
                        renderBirthdayInput(null)
                        refreshPrimaryActionState()
                    }
                }
            } else null,
            onConfirm = { timestamp ->
                if (acceptsCallback()) {
                    renderBirthdayInput(timestamp)
                    refreshPrimaryActionState()
                }
            }
        ) }
    }

    // ==================== 生日显示 ====================

    /** 生日只展示选择时的瞬间；文本和时间戳一起记，恢复时不从显示文本反解析时间。 */
    private fun renderBirthdayInput(timestamp: Long?, fallbackText: String = "") {
        birthdayTimestamp = timestamp
        birthdayText = timestamp?.let(::formatBirthday) ?: fallbackText
        binding.rowBirthday.value = birthdayText
    }

    /** 完整日期 + 时分，按系统语言和 12 / 24 小时制。 */
    private fun formatBirthday(timestamp: Long): String {
        val date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(timestamp))
        val time = android.text.format.DateFormat.getTimeFormat(requireContext()).format(Date(timestamp))
        return getString(com.zero.common.R.string.dot_pair_format, date, time)
    }

    /** 当前值和初始基线一起重渲染，时区变化本身不能被当作用户修改生日。 */
    private fun restoreBirthdayInput(form: BabyInfoFormSnapshot, initial: BabyInfoFormSnapshot) {
        val originalTime = vm.resolveBirthdayTimestamp(initial)
        initialSnapshot = initial.copy(
            birthday = originalTime?.let(::formatBirthday) ?: initial.birthday,
            birthdayTimestamp = originalTime
        )
        renderBirthdayInput(vm.resolveBirthdayTimestamp(form), form.birthday)
    }

    /** 同一 View 留在后台后返回也要刷新显示（时区、语言可能变了）；业务值仍使用此前选择的时间戳。 */
    private fun refreshBirthdayDisplay() {
        val timestamp = birthdayTimestamp ?: return
        if (birthdayText == formatBirthday(timestamp)) return
        isRestoringForm = true
        restoreBirthdayInput(currentSnapshot(), initialSnapshot)
        isRestoringForm = false
        refreshPrimaryActionState()
    }

    // ==================== 状态同步 ====================

    private fun bindFormWatchers() {
        binding.rowName.editText.addTextChangedListener(afterChanged {
            binding.rowName.setError(null)
            renderAvatar()
            refreshPrimaryActionState()
        })
        binding.rowWeight.editText.addTextChangedListener(afterChanged {
            binding.rowWeight.setError(null)
            refreshPrimaryActionState()
        })
        binding.rowHeight.editText.addTextChangedListener(afterChanged {
            binding.rowHeight.setError(null)
            refreshPrimaryActionState()
        })
        // 表单末尾的出生档案数值框按键盘「完成」直接保存，免得填完还要伸手去点右上角。
        // 名字框在最前面，按「完成」只收起键盘（系统默认行为），否则生日、性别还没填就建好了宝宝。
        listOf(binding.rowWeight, binding.rowHeight).forEach { row ->
            row.editText.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    val hasName = binding.rowName.value?.toString()?.trim()?.isNotEmpty() == true
                    val hasChanges = currentSnapshot() != initialSnapshot
                    if (hasName && (!isEditMode || hasChanges)) {
                        saveBabyInfo()
                        return@setOnEditorActionListener true
                    }
                }
                false
            }
        }
    }

    /** 文字变化后回调；视图已销毁时不处理。 */
    private fun afterChanged(block: () -> Unit) = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) {
            if (view != null) block()
        }
    }

    private fun currentSnapshot(): BabyInfoFormSnapshot = BabyInfoFormSnapshot(
        name = binding.rowName.value?.toString().orEmpty(),
        birthday = birthdayText,
        genderCode = selectedGenderCode,
        weight = binding.rowWeight.value?.toString().orEmpty(),
        height = binding.rowHeight.value?.toString().orEmpty(),
        bloodType = bloodType,
        birthdayTimestamp = birthdayTimestamp
    )

    /**
     * 新建只要求名字非空；编辑要求名字非空且确实改过。保存、删除进行中禁用。
     * 同时保存草稿，并在「要不要拦截返回」变化时通知宿主。
     */
    private fun refreshPrimaryActionState() {
        if (primaryActionText.isBlank() || view == null) return
        val hasName = binding.rowName.value?.toString()?.trim()?.isNotEmpty() == true
        val hasChanges = currentSnapshot() != initialSnapshot
        val mutationInProgress = vm.isSavePending || mainVm.isDeletingBaby(editingBaby?.babyId)
        binding.btnDeleteBaby.isEnabled = !mutationInProgress
        setPrimaryAction(primaryActionText, hasName && (!isEditMode || hasChanges) && !mutationInProgress)
        if (!isRestoringForm) {
            activeTargetKey?.let { vm.saveDraft(it, currentSnapshot(), initialSnapshot, editingBaby?.stableId) }
        }
        val intercepts = interceptsSystemBack()
        if (intercepts != lastInterceptsBack) {
            lastInterceptsBack = intercepts
            (activity as? MainActivity)?.onBackInterceptionChanged()
        }
    }
}
