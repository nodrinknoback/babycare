package com.zero.babycare

import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.blankj.utilcode.util.Utils
import com.zero.babycare.drawer.DrawerItem
import com.zero.babycare.drawer.DrawerItemsMapper
import com.zero.babycare.navigation.NavStack
import com.zero.babycare.navigation.NavTarget
import com.zero.babycare.onboarding.OnboardingFlow
import com.zero.babycare.reminder.ReminderScheduler
import com.zero.babycare.reminder.ReminderType
import com.zero.babycare.reminder.ReminderNotifier
import com.zero.babycare.settings.backup.BackupImportRecovery
import com.zero.babydata.entity.BabyInfo
import com.zero.components.base.vm.BaseViewModel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import com.zero.babydata.domain.BabyDataHelper.repository
import com.zero.common.mmkv.MMKVKeys.CURRENT_BABY_ID
import com.zero.common.mmkv.MMKVKeys.LEGACY_BABY_INFO
import com.zero.babycare.babies.CurrentBabySelection
import com.zero.babycare.babies.BabyDeletionNavigation
import com.zero.babycare.babies.BabyAgeReference
import com.zero.babycare.babies.BabyCardUiMapper
import com.zero.babycare.babies.BabyCardUiModel
import com.zero.babycare.outside.OutsideSurfaces
import com.zero.babycare.outside.QuickEntry
import com.zero.babycare.outside.QuickEntryRequest
import com.zero.babycare.outside.TimerNotifications
import com.zero.babydata.domain.TimerRecordKind
import com.zero.common.mmkv.MMKVStore
import com.zero.common.theme.ThemeManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.catch


class MainViewModel @JvmOverloads constructor(
    private val savedStateHandle: SavedStateHandle,
    private val babySnapshots: Flow<List<BabyInfo>> = repository.observeAllBabyInfo(),
    timingBabyIdsSource: Flow<Set<Int>> = repository.timers.observeTimingBabyIds(),
    /** 首次启动有了宝宝后是否跳过「开启通知」：系统通知（含 Android 13 起的权限）已经开着就跳过。 */
    private val notificationsEnabled: () -> Boolean = {
        NotificationManagerCompat.from(Utils.getApp()).areNotificationsEnabled()
    }
) : BaseViewModel() {
    // 只在主线程变更；新通知、手动导航或切宝宝都会使等待首帧的旧点击失效。
    private var reminderRequestVersion = 0L
    
    /**
     * 页面栈：首页常驻为根，二级页面按需入栈（见 [NavStack] 与 PageStackNavigator）。
     * 随 SavedStateHandle 保存，Activity 重建和进程恢复后与 FragmentManager 的回退栈对齐。
     */
    private val _navStack = MutableStateFlow(
        savedStateHandle.get<NavStack>(NAV_STACK_KEY) ?: NavStack(NavTarget.Dashboard)
    )
    val navStack: StateFlow<NavStack> = _navStack.asStateFlow()

    /**
     * 当前页面（栈顶）。和 [navStack] 同步更新：旧页面在 navigateTo 之后会立刻读取它，不能等异步映射。
     */
    private val _navTarget = MutableStateFlow(_navStack.value.top)
    val navTarget: StateFlow<NavTarget> = _navTarget

    /**
     * 当前选中的宝宝。
     *
     * 旧页面仍可使用 getCurrentBabyInfo() 同步读取；新数据流页面应优先收集该 StateFlow，
     * 避免每个 Fragment 自己判断何时重新查询当前宝宝。
     */
    private val _currentBaby = MutableStateFlow<BabyInfo?>(null)
    val currentBaby: StateFlow<BabyInfo?> = _currentBaby.asStateFlow()

    /** 首次 Room 快照到达后才允许 Activity 决定初始页面。 */
    private val _babyDataLoaded = MutableStateFlow(false)
    val babyDataLoaded: StateFlow<Boolean> = _babyDataLoaded.asStateFlow()

    /** 数据库中的宝宝列表是页面与当前宝宝校验的唯一事实源。 */
    private val _allBabies = MutableStateFlow<List<BabyInfo>>(emptyList())
    val allBabies: StateFlow<List<BabyInfo>> = _allBabies.asStateFlow()

    private val ageReference = MutableStateFlow(BabyAgeReference.now())
    val babyCards: StateFlow<List<BabyCardUiModel>> = combine(allBabies, currentBaby, ageReference) { babies, current, reference ->
        babies.map { BabyCardUiMapper.map(it, current?.babyId, reference) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val currentBabyCard: StateFlow<BabyCardUiModel?> = combine(currentBaby, ageReference) { baby, reference ->
        baby?.let { BabyCardUiMapper.map(it, it.babyId, reference) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** 有计时在进行的宝宝；读取失败只影响抽屉的「计时中」标签，按没有处理。 */
    private val timingBabyIds: StateFlow<Set<Int>> = timingBabyIdsSource
        .catch { failure ->
            com.zero.common.util.FailureLog.warning(com.zero.common.util.FailureLog.RECORD_LOAD) { failure.javaClass.simpleName }
            emit(emptySet())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptySet())

    /** 抽屉的分组列表：宝宝（含其他宝宝的计时状态）、记录与管理入口，当前所在的顶层视图带选中底。 */
    val drawerItems: StateFlow<List<DrawerItem>> = combine(
        babyCards, timingBabyIds, navStack, ThemeManager.fixedColorFlow
    ) { cards, timing, stack, _ ->
        DrawerItemsMapper.map(cards, timing, stack)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    enum class BabyDeletionResult { SUCCESS, FAILED }

    private val deletionResults = Channel<BabyDeletionResult>(Channel.BUFFERED)
    // 仅由 MainActivity 收集，隐藏 Fragment 不争抢结果，配置重建期间也不丢失反馈。
    val babyDeletionEffects = deletionResults.receiveAsFlow()
    private val _deletingBabyIds = MutableStateFlow<Set<Int>>(emptySet())
    val deletingBabyIds: StateFlow<Set<Int>> = _deletingBabyIds.asStateFlow()

    fun isDeletingBaby(babyId: Int?): Boolean = babyId != null && babyId in _deletingBabyIds.value

    private val mutableBabyLoadFailed = MutableStateFlow(false)
    val babyLoadFailed = mutableBabyLoadFailed.asStateFlow()
    private var babyLoadJob: kotlinx.coroutines.Job? = null

    init { retryBabyLoading() }

    /** 数据读取失败不能伪装成“没有宝宝”；保留当前选择并由用户重新订阅。 */
    fun retryBabyLoading() {
        babyLoadJob?.cancel()
        mutableBabyLoadFailed.value = false
        babyLoadJob = viewModelScope.launch {
            try {
                babySnapshots.collectLatest { babies ->
                    reconcileBabies(babies)
                    _babyDataLoaded.value = true
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                com.zero.common.util.FailureLog.warning(com.zero.common.util.FailureLog.BABY_LOAD) { failure.javaClass.simpleName }
                mutableBabyLoadFailed.value = true
            }
        }
    }

    /** 系统通知设置可在应用外改变，返回前台时恢复因权限被关闭而结束的提醒任务。 */
    fun onAppForeground() {
        if (mutableBabyLoadFailed.value) retryBabyLoading()
        refreshBabyAges()
        com.zero.babycare.home.BabyRecordChangeBus.refreshReminders()
        // 语言、通知权限可能在 App 外改过：计时通知、小组件和磁贴按 Room 重画一遍。
        TimerNotifications.refresh()
        OutsideSurfaces.refresh()
        // 只恢复已提交导入的派生状态，不会再次执行导入；任务随 Activity 的 ViewModel 释放。
        viewModelScope.launch {
            try { BackupImportRecovery.recoverPending(Utils.getApp()) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                com.zero.common.util.FailureLog.warning(com.zero.common.util.FailureLog.RECORD_REFRESH) { failure.javaClass.simpleName }
            }
        }
    }

    /** 回前台或重新打开宝宝入口时刷新日期/时区，长驻页面不会一直保留昨日年龄。 */
    fun refreshBabyAges() {
        ageReference.value = BabyAgeReference.now()
    }

    /**
     * 导航到指定目标：回到首页清空栈，栈里已有的目标退回到它，其余入栈。
     *
     * 旧页面用「返回目标」实现返回，[resolveReturnTarget] 仍按入栈时的当前页补全，
     * 退回时传入的返回目标和栈里那一项相等，所以会弹栈而不是重复入栈。
     */
    fun navigateTo(target: NavTarget) {
        reminderRequestVersion++
        val current = _navTarget.value
        val resolvedTarget = when (target) {
            is NavTarget.Statistics -> target.copy(
                returnTarget = resolveReturnTarget(target.returnTarget, current, (current as? NavTarget.Statistics)?.returnTarget)
            )
            is NavTarget.FeedingRecord -> target.copy(
                returnTarget = resolveReturnTarget(target.returnTarget, current, (current as? NavTarget.FeedingRecord)?.returnTarget)
            )
            is NavTarget.SleepRecord -> target.copy(
                returnTarget = resolveReturnTarget(target.returnTarget, current, (current as? NavTarget.SleepRecord)?.returnTarget)
            )
            is NavTarget.EventRecord -> target.copy(
                returnTarget = resolveReturnTarget(target.returnTarget, current, (current as? NavTarget.EventRecord)?.returnTarget)
            )
            is NavTarget.Settings -> target.copy(
                returnTarget = resolveReturnTarget(target.returnTarget, current, (current as? NavTarget.Settings)?.returnTarget)
            )
            is NavTarget.Backup -> target.copy(
                returnTarget = resolveReturnTarget(target.returnTarget, current, (current as? NavTarget.Backup)?.returnTarget)
            )
            else -> target
        }
        updateNavStack(_navStack.value.navigate(resolvedTarget))
    }

    /** 退回上一页（新页面用它代替「导航到返回目标」）。 */
    fun navigateBack() {
        reminderRequestVersion++
        updateNavStack(_navStack.value.pop())
    }

    /**
     * FragmentManager 自己弹栈后回写（系统返回与预测返回由它处理，才能跟手）。
     * @param remainingEntries 弹栈后剩下的二级页面层数
     */
    fun onPagesPopped(remainingEntries: Int) {
        val stack = _navStack.value
        if (remainingEntries >= stack.entries.size) return
        reminderRequestVersion++
        updateNavStack(stack.truncate(remainingEntries))
    }

    /**
     * 常驻侧栏（≥840dp）切换顶层视图：替换当前视图、不压返回栈，栈里只留「今天」和这个视图，返回回到「今天」。
     * 首次启动的根页面上不切换。
     */
    fun openSection(target: NavTarget) {
        val root = _navStack.value.root
        if (root != NavTarget.Dashboard) return
        reminderRequestVersion++
        updateNavStack(NavStack(root).navigate(target))
    }

    /** 从 App 外的入口（通知、快捷方式）打开页面：先回到根页面再入栈，返回时回到首页而不是之前停留的页面。 */
    fun openFromOutside(target: NavTarget) {
        reminderRequestVersion++
        updateNavStack(NavStack(_navStack.value.root).navigate(target))
    }

    private fun updateNavStack(stack: NavStack) {
        // 先更新栈顶再更新栈：栈的收集方在 Main.immediate 上同步渲染页面栈，新页面创建时就要读到自己的目标，
        // 否则记录页会按上一页的目标初始化（不恢复进行中的计时、编辑目标为空）。
        _navTarget.value = stack.top
        _navStack.value = stack
        // 导航参数随进程状态保存，Activity 重建后不会丢失编辑对象或返回路径。
        savedStateHandle[NAV_STACK_KEY] = stack
    }

    private fun resolveReturnTarget(
        explicitReturnTarget: NavTarget?,
        current: NavTarget,
        sameTypeReturnTarget: NavTarget?
    ): NavTarget {
        return explicitReturnTarget ?: sameTypeReturnTarget ?: current
    }

    /**
     * 获取当前选中的宝宝信息
     * 
     * 安全策略：验证缓存的宝宝是否仍存在于数据库中
     * 防止因删除宝宝后缓存未清理导致的外键约束失败
     */
    fun getCurrentBabyInfo(): BabyInfo? {
        return _currentBaby.value
    }

    /**
     * 使用数据库最新列表校验当前选择；MMKV 只保存 ID，完整对象始终以 Room 为准。
     */
    private fun reconcileBabies(babies: List<BabyInfo>) {
        _allBabies.value = babies
        val selectedId = CurrentBabySelection.resolveId(
            availableIds = babies.map { it.babyId },
            inMemoryId = _currentBaby.value?.babyId,
            storedId = MMKVStore.getInt(CURRENT_BABY_ID).takeIf { it > 0 },
            legacyJson = MMKVStore.getString(LEGACY_BABY_INFO)
        )
        val selected = babies.firstOrNull { it.babyId == selectedId } ?: babies.firstOrNull()
        val previousId = MMKVStore.getInt(CURRENT_BABY_ID)
        _currentBaby.value = selected
        if (selected == null) {
            MMKVStore.remove(CURRENT_BABY_ID)
        } else {
            MMKVStore.put(CURRENT_BABY_ID, selected.babyId)
        }
        // 小组件和磁贴作用于当前宝宝：当前宝宝换了（删掉了原来的、导入后重选）就跟着重画
        if ((selected?.babyId ?: 0) != previousId) OutsideSurfaces.refresh()
        // 新缓存写入后再删除旧完整对象，升级中断时仍可重试恢复选择。
        MMKVStore.remove(LEGACY_BABY_INFO)
        syncOnboardingRoot(hasBabies = babies.isNotEmpty())
    }

    /** 根页面跟着「有没有宝宝」走（欢迎页 ↔ 开启通知 / 首页），规则见 [OnboardingFlow]。 */
    private fun syncOnboardingRoot(hasBabies: Boolean) {
        val stack = _navStack.value
        val next = OnboardingFlow.resolve(stack, hasBabies) { notificationsEnabled() }
        if (next != stack) {
            reminderRequestVersion++
            updateNavStack(next)
        }
    }

    /** 首次启动第 ③ 步做完（允许或暂不开启通知）：根页面换成首页。 */
    fun finishOnboarding() {
        if (_navStack.value.root != NavTarget.NotificationSetup) return
        reminderRequestVersion++
        updateNavStack(NavStack(NavTarget.Dashboard))
    }

    /**
     * 设置当前选中的宝宝
     */
    fun setCurrentBaby(babyInfo: BabyInfo) {
        reminderRequestVersion++
        val changed = MMKVStore.getInt(CURRENT_BABY_ID) != babyInfo.babyId
        MMKVStore.put(CURRENT_BABY_ID, babyInfo.babyId)
        MMKVStore.remove(LEGACY_BABY_INFO)
        _currentBaby.value = babyInfo
        // 小组件、磁贴作用于当前宝宝，在 App 里切换后一起刷新
        if (changed) OutsideSurfaces.refresh()
    }

    /**
     * 获取所有宝宝列表
     */
    fun getAllBabies(): List<BabyInfo> {
        return _allBabies.value
    }

    /**
     * 根据 ID 获取宝宝信息
     */
    fun getBabyById(babyId: Int): BabyInfo? {
        return _allBabies.value.find { it.babyId == babyId }
    }

    /**
     * 如果编辑的是当前选中的宝宝，更新缓存
     */
    fun updateCurrentBabyIfNeeded(babyInfo: BabyInfo) {
        val currentBaby = _currentBaby.value ?: getCurrentBabyInfo()
        if (currentBaby?.babyId == babyInfo.babyId) {
            setCurrentBaby(babyInfo)
        }
    }

    /**
     * 删除宝宝信息
     */
    fun deleteBaby(babyInfo: BabyInfo) {
        if (isDeletingBaby(babyInfo.babyId)) return
        val requestedFrom = _navTarget.value
        _deletingBabyIds.value += babyInfo.babyId
        // 删除任务只持有数据和导航身份；页面销毁不会留下访问旧 binding 的完成闭包。
        viewModelScope.launch {
            try {
                repository.deleteBabyInfo(babyInfo)
                ReminderNotifier.clearForBaby(Utils.getApp(), babyInfo.babyId)
                com.zero.babycare.home.BabyRecordChangeBus.notifyAllChanged()
                if (_currentBaby.value?.babyId == babyInfo.babyId) {
                    MMKVStore.remove(CURRENT_BABY_ID)
                }
                val remaining = repository.getAllBabyInfo()
                reconcileBabies(remaining)
                BabyDeletionNavigation.destination(
                    deletedBabyId = babyInfo.babyId,
                    requestedFrom = requestedFrom,
                    currentTarget = _navTarget.value,
                    hasRemainingBabies = remaining.isNotEmpty()
                )?.let(::navigateTo)
                deletionResults.send(BabyDeletionResult.SUCCESS)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                deletionResults.send(BabyDeletionResult.FAILED)
            } finally {
                _deletingBabyIds.value -= babyInfo.babyId
            }
        }
    }

    /** 等待 Room 首帧，用最新列表解析通知身份，不能把迟到查询的旧实体写回当前宝宝。 */
    fun openReminderTarget(babyId: Int, type: ReminderType, stableId: String? = null) {
        val requestVersion = ++reminderRequestVersion
        safeLaunch {
            babyDataLoaded.first { it }
            if (requestVersion != reminderRequestVersion) return@safeLaunch
            // 兼容升级前未携带 stableId 的通知；新通知必须同时匹配本地 ID 与稳定身份。
            val baby = _allBabies.value.firstOrNull {
                it.babyId == babyId && (stableId == null || it.stableId == stableId)
            } ?: return@safeLaunch
            if (isDeletingBaby(babyId)) return@safeLaunch
            setCurrentBaby(baby)
            val target = when (type) {
                ReminderType.FEEDING -> NavTarget.FeedingRecord(returnTarget = NavTarget.Dashboard)
                ReminderType.SLEEP -> NavTarget.SleepRecord(returnTarget = NavTarget.Dashboard)
            }
            openFromOutside(target)
        }
    }

    /** 点计时通知（或「去保存」「去核对」）：切到那个宝宝，打开对应的计时页。 */
    fun openTimerTarget(babyId: Int, kind: TimerRecordKind, eventType: Int?, stableId: String? = null) {
        val requestVersion = ++reminderRequestVersion
        safeLaunch {
            babyDataLoaded.first { it }
            if (requestVersion != reminderRequestVersion) return@safeLaunch
            val baby = _allBabies.value.firstOrNull {
                it.babyId == babyId && (stableId == null || it.stableId == stableId)
            } ?: return@safeLaunch
            if (isDeletingBaby(babyId)) return@safeLaunch
            setCurrentBaby(baby)
            val target = when (kind) {
                TimerRecordKind.FEEDING -> NavTarget.FeedingRecord(returnTarget = NavTarget.Dashboard)
                TimerRecordKind.SLEEP -> NavTarget.SleepRecord(returnTarget = NavTarget.Dashboard)
                TimerRecordKind.EVENT -> NavTarget.EventRecord(eventType = eventType ?: return@safeLaunch,
                    returnTarget = NavTarget.Dashboard)
            }
            openFromOutside(target)
        }
    }

    /** App 外入口要首页执行的动作（喂奶分发、尿布面板、开始睡觉）；首页按这个宝宝加载好后执行一次并清掉。 */
    internal data class PendingQuickEntry(val entry: QuickEntry, val babyId: Int)

    private val _pendingQuickEntry = MutableStateFlow<PendingQuickEntry?>(null)
    internal val pendingQuickEntry: StateFlow<PendingQuickEntry?> = _pendingQuickEntry.asStateFlow()

    fun consumeQuickEntry() {
        _pendingQuickEntry.value = null
    }

    /**
     * 小组件、快捷方式、磁贴和提醒按钮打开 App。
     *
     * - 记给入口指定的宝宝（快捷方式不指定，用当前宝宝）；首次启动流程还没走完时只打开 App。
     * - 换了宝宝时先回到首页（同点提醒通知），免得别的页面还停在上一个宝宝；
     *   同一个宝宝时不动页面栈，面板直接盖在当前页面上，正在编辑的记录不会丢。
     * - 「打开喂奶页 / 睡眠页」入栈对应页面；其余交给首页（[pendingQuickEntry]），和首页「+」走同一套规则。
     */
    internal fun openQuickEntry(request: QuickEntryRequest) {
        val requestVersion = ++reminderRequestVersion
        safeLaunch {
            babyDataLoaded.first { it }
            if (requestVersion != reminderRequestVersion) return@safeLaunch
            val baby = if (request.babyId != null) {
                _allBabies.value.firstOrNull {
                    it.babyId == request.babyId && (request.stableId == null || it.stableId == request.stableId)
                }
            } else _currentBaby.value
            if (baby == null || isDeletingBaby(baby.babyId)) return@safeLaunch
            if (_navStack.value.root != NavTarget.Dashboard) return@safeLaunch
            if (_currentBaby.value?.babyId != baby.babyId) {
                updateNavStack(NavStack(NavTarget.Dashboard))
                setCurrentBaby(baby)
            }
            when (request.entry) {
                QuickEntry.OPEN_HOME -> Unit
                QuickEntry.OPEN_FEEDING -> openFromOutside(NavTarget.FeedingRecord(returnTarget = NavTarget.Dashboard))
                QuickEntry.OPEN_SLEEP -> openFromOutside(NavTarget.SleepRecord(returnTarget = NavTarget.Dashboard))
                QuickEntry.START_FEEDING, QuickEntry.START_SLEEP, QuickEntry.RECORD_DIAPER ->
                    _pendingQuickEntry.value = PendingQuickEntry(request.entry, baby.babyId)
            }
        }
    }

    /** 两个宝宝同时计时、通知不显示名字时提醒一次（规则见 TimerNotifications.multiBabyHint）。 */
    val multiBabyTimerHint: StateFlow<Boolean> = TimerNotifications.multiBabyHint

    fun consumeMultiBabyTimerHint() = TimerNotifications.consumeMultiBabyHint()

    private companion object {
        const val NAV_STACK_KEY = "main_nav_stack"
        /** 旋转重建时不断开 Room 订阅 */
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
