package com.zero.babycare

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.drawerlayout.widget.DrawerLayout
import androidx.recyclerview.widget.LinearLayoutManager
import com.zero.babycare.databinding.ActivityMainBinding
import com.zero.babycare.drawer.DrawerAdapter
import com.zero.babycare.drawer.DrawerDestination
import com.zero.babycare.drawer.DrawerGroup
import com.zero.babycare.drawer.DrawerItem
import com.zero.babycare.drawer.DrawerPredictiveBack
import com.zero.babycare.navigation.BackPressHandler
import com.zero.babycare.navigation.NavTarget
import com.zero.babycare.navigation.PageStackNavigator
import com.zero.babycare.reminder.ReminderNotifier
import com.zero.babycare.reminder.ReminderType
import com.zero.babycare.theme.ThemeSwitchTransition
import com.zero.babycare.outside.OutsideEntry
import com.zero.babycare.outside.QuickShortcuts
import com.zero.babycare.outside.TimerNotifier
import com.zero.babydata.domain.TimerRecordKind
import com.zero.common.ext.launchInLifecycle
import com.zero.common.theme.ThemeManager
import com.zero.components.base.BaseActivity
import com.zero.components.base.applyHorizontalSystemBarPadding
import com.zero.components.widget.BabyCareSnackbar
import com.zero.components.widget.GroupedInsetDecoration
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine

/**
 * 唯一的 Activity：页面栈（首页常驻为根）、抽屉、主题色和系统返回的宿主。
 * 抽屉有两种形态：窗口宽度 <840dp 是侧滑抽屉（DrawerLayout）；≥840dp 常驻在左侧（layout-w840dp，没有 DrawerLayout）。
 */
class MainActivity : BaseActivity<ActivityMainBinding>() {

    private val vm by viewModels<MainViewModel>()
    private lateinit var navigator: PageStackNavigator
    private val backPressCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            handleSystemBack()
        }
    }

    private lateinit var drawerAdapter: DrawerAdapter
    private var drawerPredictiveBack: DrawerPredictiveBack? = null
    /** 侧滑抽屉；≥840dp 的布局里没有它，抽屉常驻。 */
    private val drawerLayout: DrawerLayout? get() = binding.drawerLayout

    /** 抽屉常驻在左侧（窗口宽度 ≥840dp）。页面据此隐藏顶层视图的返回键和首页的抽屉头像。 */
    val permanentDrawer: Boolean get() = binding.drawerLayout == null
    /** 主题色要变时抽屉还开着：等它关上再截图重建，截图里不留半开的抽屉。 */
    private var themeRecreatePending = false
    private val ageClockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            vm.refreshBabyAges()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOutsideIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        vm.onAppForeground()
        // 快捷方式的标题跟随应用语言；App 在前台时更新不受系统频率限制
        QuickShortcuts.update(this)
    }

    override fun onStart() {
        super.onStart()
        // 前台跨午夜或修改系统时区后同步年龄；停止时解除，避免 Activity 被接收器持有。
        ContextCompat.registerReceiver(this, ageClockReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStop() {
        unregisterReceiver(ageClockReceiver)
        super.onStop()
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        // 旋转或进程恢复后若抽屉保持打开态，需同步返回拦截并补注册预测返回跟手回调。
        val layout = drawerLayout ?: return
        if (layout.isDrawerOpen(GravityCompat.START)) {
            updateBackPressAvailability(drawerVisible = true)
            binding.navDrawer.root.post {
                if (layout.isDrawerOpen(GravityCompat.START)) drawerPredictiveBack?.register()
            }
        }
    }

    override fun onDestroy() {
        drawerPredictiveBack?.unregister()
        super.onDestroy()
    }

    /**
     * 此入口在 super.onCreate 前调用，SavedStateRegistry 尚未恢复，不能创建带 SavedStateHandle 的 ViewModel。
     * 先用缓存的主题色，宝宝数据就绪后由 [observeCurrentBaby] 校正。
     */
    override fun applyThemeIfNeeded() {
        ThemeManager.applyTheme(this)
    }

    override fun initView(savedInstanceState: Bundle?) {
        // 冷启动等宝宝数据的首帧再画：没有宝宝时直接出欢迎页，不先闪一下空首页。
        if (savedInstanceState == null && !vm.babyDataLoaded.value) holdFirstFrameUntilBabiesLoaded()
        ThemeSwitchTransition.playIfPending(this)
        // 横屏时三键导航与挖孔在两侧，由页面容器让开；顶部和底部由各页面的顶栏、滚动容器自己处理。
        // 常驻侧栏时起始一侧贴着侧栏，由侧栏让开。
        binding.flContainer.applyHorizontalSystemBarPadding(includeStart = !permanentDrawer)
        // 页面栈：首帧前先把根页面放好，之后随 ViewModel 的栈增减页面
        navigator = PageStackNavigator(this, R.id.flContainer, vm::onPagesPopped)
        navigator.render(vm.navStack.value)
        setupDrawer()
        onBackPressedDispatcher.addCallback(this, backPressCallback)
        observeNavStack()
        observeCurrentBaby()
        observeBabyDeletionResults()
        observeMultiBabyTimerHint()
    }

    /**
     * 抽屉：宝宝（切换、编辑、添加）、记录（今天、统计、成长）、管理（数据备份、设置）三组分组列表。
     * 侧滑形态只在首页从左上角头像打开，二级页面锁住抽屉，屏幕左缘只留给系统返回手势；常驻形态一直显示。
     */
    private fun setupDrawer() {
        val drawerPanel = binding.navDrawer.root
        drawerLayout?.let { setupSlidingDrawer(it, drawerPanel) }

        drawerAdapter = DrawerAdapter(
            onBabyClick = ::onDrawerBabyClick,
            onEditBaby = { baby ->
                closeDrawer()
                // 常驻侧栏下当前页面可能有未保存的修改，先请页面确认后再跳转。
                if (permanentDrawer && askTopPageToConfirmLeaving()) return@DrawerAdapter
                vm.navigateTo(NavTarget.BabyInfo.edit(baby.babyId))
            },
            onAddBaby = {
                closeDrawer()
                if (permanentDrawer && askTopPageToConfirmLeaving()) return@DrawerAdapter
                vm.navigateTo(NavTarget.BabyInfo.create())
            },
            onDestination = ::onDrawerDestination,
            permanent = permanentDrawer
        )
        val list = binding.navDrawer.rvDrawer
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = drawerAdapter
        // 分隔线从文字处开始：宝宝组前面是 32dp 头像，其余组是 24dp 图标。
        val rowPadding = resources.getDimensionPixelSize(com.zero.common.R.dimen.page_horizontal_padding)
        val iconGap = resources.getDimensionPixelSize(com.zero.common.R.dimen.icon_text_gap)
        val babyInset = rowPadding + resources.getDimensionPixelSize(com.zero.common.R.dimen.avatar_size_list) + iconGap
        val iconInset = rowPadding + resources.getDimensionPixelSize(com.zero.common.R.dimen.icon_size_standard) + iconGap
        list.addItemDecoration(GroupedInsetDecoration(
            this,
            groupKeyOf = { position -> drawerAdapter.items.getOrNull(position)?.group },
            separatorInsetOf = { position ->
                if (drawerAdapter.items.getOrNull(position)?.group == DrawerGroup.BABIES) babyInset else iconInset
            }
        ))
        applyDrawerInsets(drawerPanel)
        launchInLifecycle {
            vm.drawerItems.collect { items ->
                drawerAdapter.submitList(items) { list.invalidateItemDecorations() }
            }
        }
    }

    /** 侧滑形态：遮罩、预测返回跟手，开合时更新返回处理；主题色等抽屉关上后再截图重建。 */
    private fun setupSlidingDrawer(drawerLayout: DrawerLayout, drawerPanel: View) {
        drawerLayout.setScrimColor(ContextCompat.getColor(this, com.zero.common.R.color.drawer_scrim))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            drawerPredictiveBack = DrawerPredictiveBack(this, drawerLayout, drawerPanel)
        }
        drawerLayout.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerSlide(drawerView: View, slideOffset: Float) {
                updateBackPressAvailability(drawerVisible = slideOffset > 0f)
            }

            override fun onDrawerOpened(drawerView: View) {
                drawerPredictiveBack?.resetTranslation()
                vm.refreshBabyAges()
                updateBackPressAvailability()
                // drawerlayout 在这之后才注册它自己的返回回调，跟手回调要排在它后面。
                drawerView.post { if (drawerLayout.isDrawerOpen(GravityCompat.START)) drawerPredictiveBack?.register() }
            }

            override fun onDrawerClosed(drawerView: View) {
                drawerPredictiveBack?.unregister()
                updateBackPressAvailability()
                if (themeRecreatePending) {
                    themeRecreatePending = false
                    ThemeSwitchTransition.recreateWithFade(this@MainActivity)
                }
            }
        })
    }

    /** 抽屉面板只有一个 inset 监听：顶部让开状态栏，朝屏幕边的一侧让开横屏导航栏与挖孔，列表底部让开导航栏。 */
    private fun applyDrawerInsets(panel: View) {
        val panelLeft = panel.paddingLeft
        val panelTop = panel.paddingTop
        val panelRight = panel.paddingRight
        val list = binding.navDrawer.rvDrawer
        val listBottom = list.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(panel) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val rtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
            view.updatePadding(
                left = if (rtl) panelLeft else panelLeft + bars.left,
                top = panelTop + bars.top,
                right = if (rtl) panelRight + bars.right else panelRight
            )
            list.updatePadding(bottom = listBottom + bars.bottom)
            insets
        }
    }

    private fun onDrawerBabyClick(baby: DrawerItem.Baby) {
        closeDrawer()
        if (baby.isCurrent) return
        // 换宝宝会回到「今天」，常驻侧栏下当前页面可能还有没保存的修改
        if (permanentDrawer && askTopPageToConfirmLeaving()) return
        // 主题色若随之变化，由 observeCurrentBaby 在抽屉关上后截图重建。
        vm.getBabyById(baby.babyId)?.let(vm::setCurrentBaby)
        if (vm.navStack.value.entries.isNotEmpty()) vm.navigateTo(NavTarget.Dashboard)
    }

    private fun onDrawerDestination(destination: DrawerDestination) {
        closeDrawer()
        val target = when (destination) {
            DrawerDestination.TODAY -> NavTarget.Dashboard
            DrawerDestination.STATISTICS -> NavTarget.Statistics()
            DrawerDestination.GROWTH -> NavTarget.Growth
            DrawerDestination.BACKUP -> NavTarget.Backup()
            DrawerDestination.SETTINGS -> NavTarget.Settings()
        }
        if (!permanentDrawer) {
            vm.navigateTo(target)
            return
        }
        if (askTopPageToConfirmLeaving()) return
        vm.openSection(target)
    }

    /**
     * 不经过返回键就要离开当前页面时（常驻侧栏切换、App 外入口关掉同类编辑页）：页面有没保存的修改时，
     * 先交给它确认（「放弃这次修改？」），这一下不继续。返回 true 表示页面拦下了。
     * 侧滑抽屉只在首页能拉出，不需要这一步。
     */
    fun askTopPageToConfirmLeaving(): Boolean {
        val top = navigator.topFragment
        if (top !is BackPressHandler || !top.interceptsSystemBack()) return false
        top.onSystemBackPressed()
        return true
    }

    /** 页面的 [BackPressHandler.interceptsSystemBack] 变了（如表单改动后需要先确认）：重新决定由谁处理返回。 */
    fun onBackInterceptionChanged() {
        updateBackPressAvailability()
    }

    /**
     * 系统在手势开始前就要知道谁处理返回：只有抽屉可见、或栈顶页面要自己拦截（有未保存的修改要确认）时才接管；
     * 其余情况交给 FragmentManager 弹栈（预测返回跟手），在根页面交给系统（回桌面预览）。
     */
    private fun updateBackPressAvailability(
        drawerVisible: Boolean = drawerLayout?.isDrawerVisible(GravityCompat.START) == true
    ) {
        val top = if (::navigator.isInitialized) navigator.topFragment else null
        backPressCallback.isEnabled = drawerVisible || (top as? BackPressHandler)?.interceptsSystemBack() == true
    }

    /** 页面栈变化时增减页面；回到前台时重新收集，补上在后台期间没能提交的变化。 */
    private fun observeNavStack() {
        var renderedRoot: NavTarget? = null
        launchInLifecycle {
            vm.navStack.collect { stack ->
                // 首次启动换根页面（欢迎页 → 开启通知 → 首页）用截图淡出过渡；
                // Activity 重建后的首次渲染，以及冷启动宝宝首帧尚未就绪（首帧被 PreDraw 拦截）时不截取空白画面。
                val rootChanged = renderedRoot != null && renderedRoot != stack.root && vm.babyDataLoaded.value
                renderedRoot = stack.root
                if (rootChanged) ThemeSwitchTransition.crossfade(this@MainActivity) { navigator.render(stack) }
                else navigator.render(stack)
                val drawerLayout = drawerLayout
                if (drawerLayout != null) {
                    // 只有首页能拉出抽屉：二级页面锁住，屏幕左缘只留给系统返回手势；首次启动的页面没有宝宝可切换。
                    val drawerAvailable = stack.entries.isEmpty() && stack.root == NavTarget.Dashboard
                    drawerLayout.setDrawerLockMode(
                        if (drawerAvailable) DrawerLayout.LOCK_MODE_UNLOCKED else DrawerLayout.LOCK_MODE_LOCKED_CLOSED,
                        GravityCompat.START
                    )
                    if (!drawerAvailable && drawerLayout.isDrawerVisible(GravityCompat.START)) closeDrawer()
                } else {
                    // 常驻侧栏：首次启动（欢迎、添加宝宝、开启通知）还没有宝宝可切换，先不显示
                    binding.navDrawer.root.visibility =
                        if (stack.root == NavTarget.Dashboard) View.VISIBLE else View.GONE
                }
                updateBackPressAvailability()
            }
        }
    }

    /** 全局删除结果仅在宿主显示，避免旧页面闭包或多个页面重复消费。 */
    private fun observeBabyDeletionResults() {
        launchInLifecycle {
            vm.babyDeletionEffects.collect { result ->
                val message = when (result) {
                    // 删掉最后一个宝宝后回到欢迎页，换页本身就是结果，不再用提示条挡住底部按钮。
                    MainViewModel.BabyDeletionResult.SUCCESS ->
                        if (vm.navStack.value.root == NavTarget.Welcome) null else com.zero.common.R.string.delete_success
                    MainViewModel.BabyDeletionResult.FAILED -> com.zero.common.R.string.record_delete_failed
                }
                message?.let { BabyCareSnackbar.show(binding.flContainer, getString(it)) }
            }
        }
    }

    /**
     * 两个宝宝同时计时、通知又不显示名字时提醒一次：两条通知都叫「喂奶计时」，锁屏上可能结束错。
     * 状态留在 ViewModel 里，App 在后台时开始的第二个计时等回到前台再提示。
     */
    private fun observeMultiBabyTimerHint() {
        launchInLifecycle {
            vm.multiBabyTimerHint.collect { pending ->
                if (!pending) return@collect
                vm.consumeMultiBabyTimerHint()
                BabyCareSnackbar.show(binding.flContainer, getString(com.zero.common.R.string.timer_multi_baby_hint),
                    getString(com.zero.common.R.string.action_go_settings), onAction = { vm.navigateTo(NavTarget.Settings()) })
            }
        }
    }

    /** 当前宝宝变化时校正主题色（切换宝宝、备份覆盖导入、删除宝宝都会走到这里）。 */
    private fun observeCurrentBaby() {
        launchInLifecycle {
            var popup: com.zero.components.dialog.BabyCareDialogHandle? = null
            try {
                vm.babyLoadFailed.collect { failed ->
                    popup?.dismiss()
                    popup = if (failed) com.zero.components.dialog.BabyCareAlertDialog.showConfirm(
                        this@MainActivity,
                        getString(com.zero.common.R.string.data_load_failed),
                        getString(com.zero.common.R.string.record_load_retry_message),
                        confirmText = getString(com.zero.common.R.string.retry),
                        onConfirm = vm::retryBabyLoading,
                        isHideCancel = !vm.babyDataLoaded.value,
                        dismissOnTouchOutside = false,
                        dismissOnBackPressed = vm.babyDataLoaded.value
                    ) else null
                }
            } finally { popup?.dismiss() }
        }

        launchInLifecycle {
            vm.currentBaby.combine(vm.babyDataLoaded) { baby, loaded -> baby to loaded }
                .collectLatest { (baby, loaded) ->
                    if (!loaded) return@collectLatest
                    // 没有宝宝时的去向由 MainViewModel 的根页面规则决定（欢迎页），这里只校正主题色。
                    if (ThemeManager.updateAppliedColor(baby?.gender)) recreateForTheme()
                }
        }
    }

    /**
     * 挡住第一帧，直到 Room 的宝宝列表首帧到达（或读取失败、超过 [FIRST_FRAME_HOLD_MAX_MS]）。
     * 这段时间系统启动画面一直留在屏幕上；根页面规则会在首帧到达时把根页面换成欢迎页。
     */
    private fun holdFirstFrameUntilBabiesLoaded() {
        val content = findViewById<View>(android.R.id.content)
        val deadline = SystemClock.uptimeMillis() + FIRST_FRAME_HOLD_MAX_MS
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                val ready = vm.babyDataLoaded.value || vm.babyLoadFailed.value || SystemClock.uptimeMillis() >= deadline
                if (ready) content.viewTreeObserver.removeOnPreDrawListener(this)
                return ready
            }
        })
    }

    /** 主题色变了：侧滑抽屉开着就等它关上，再截图淡出重建（常驻侧栏不用等）。 */
    private fun recreateForTheme() {
        if (drawerLayout?.isDrawerVisible(GravityCompat.START) == true) {
            themeRecreatePending = true
            closeDrawer()
        } else {
            ThemeSwitchTransition.recreateWithFade(this)
        }
    }

    /** 首页左上角头像打开抽屉（只有侧滑形态）。 */
    fun openDrawer() {
        val drawerLayout = drawerLayout ?: return
        // 打开动画的首帧之前也应先关闭抽屉，不能让快速返回直接退出首页。
        backPressCallback.isEnabled = true
        drawerLayout.openDrawer(GravityCompat.START)
    }

    fun closeDrawer() {
        drawerLayout?.closeDrawer(GravityCompat.START)
    }

    override fun initData(savedInstanceState: Bundle?) {
        // 系统恢复任务时可能重新传入仍带提醒参数的原始 Intent；此时保存的导航和草稿优先。
        // 真正的新通知由 onNewIntent 处理，仅首次启动消费初始提醒。
        if (savedInstanceState == null) handleOutsideIntent(intent)
    }

    /** App 外的入口：提醒通知、计时通知（点通知本身、「去保存」「去核对」），以及小组件、快捷方式、磁贴和提醒按钮。 */
    private fun handleOutsideIntent(sourceIntent: Intent?): Boolean =
        handleReminderIntent(sourceIntent) || handleTimerIntent(sourceIntent) || handleQuickEntryIntent(sourceIntent)

    /** 动作交给 MainViewModel 按宝宝和页面栈分发；提醒上的按钮不会自己收起通知，这里收起。 */
    private fun handleQuickEntryIntent(sourceIntent: Intent?): Boolean {
        val request = OutsideEntry.consume(sourceIntent) ?: return false
        if (request.fromReminder) {
            request.babyId?.let { ReminderNotifier.clearForBaby(applicationContext, it, ReminderType.FEEDING) }
        }
        QuickShortcuts.reportUsed(this, request.entry)
        vm.openQuickEntry(request)
        return true
    }

    private fun handleTimerIntent(sourceIntent: Intent?): Boolean {
        val babyId = sourceIntent?.getIntExtra(TimerNotifier.EXTRA_BABY_ID, -1) ?: -1
        val kind = sourceIntent?.getStringExtra(TimerNotifier.EXTRA_KIND)
            ?.let { runCatching { TimerRecordKind.valueOf(it) }.getOrNull() }
        if (babyId <= 0 || kind == null) return false
        val eventType = sourceIntent.getIntExtra(TimerNotifier.EXTRA_EVENT_TYPE, -1).takeIf { it >= 0 }
        val stableId = sourceIntent.getStringExtra(TimerNotifier.EXTRA_BABY_STABLE_ID)
        // 同提醒：清掉已消费参数，重建时不重复打开。
        sourceIntent.removeExtra(TimerNotifier.EXTRA_BABY_ID)
        sourceIntent.removeExtra(TimerNotifier.EXTRA_KIND)
        sourceIntent.removeExtra(TimerNotifier.EXTRA_EVENT_TYPE)
        sourceIntent.removeExtra(TimerNotifier.EXTRA_BABY_STABLE_ID)
        vm.openTimerTarget(babyId, kind, eventType, stableId)
        return true
    }

    private fun handleReminderIntent(sourceIntent: Intent?): Boolean {
        val babyId = sourceIntent?.getIntExtra(ReminderNotifier.EXTRA_BABY_ID, -1) ?: -1
        val type = sourceIntent?.getStringExtra(ReminderNotifier.EXTRA_REMINDER_TYPE)
            ?.let { runCatching { ReminderType.valueOf(it) }.getOrNull() }
        if (babyId <= 0 || type == null) return false
        val stableId = sourceIntent.getStringExtra(ReminderNotifier.EXTRA_BABY_STABLE_ID)

        // 清掉已消费参数，Activity 旋转或重建时由 SavedStateHandle 恢复导航，不重复处理通知动作。
        sourceIntent.removeExtra(ReminderNotifier.EXTRA_BABY_ID)
        sourceIntent.removeExtra(ReminderNotifier.EXTRA_REMINDER_TYPE)
        sourceIntent.removeExtra(ReminderNotifier.EXTRA_BABY_STABLE_ID)
        vm.openReminderTarget(babyId, type, stableId)
        return true
    }

    private fun handleSystemBack() {
        if (drawerLayout?.isDrawerVisible(GravityCompat.START) == true) {
            closeDrawer()
            return
        }

        val currentFragment = navigator.topFragment
        if (currentFragment is BackPressHandler && currentFragment.onSystemBackPressed()) {
            return
        }

        if (vm.navStack.value.entries.isNotEmpty()) {
            vm.navigateBack()
            return
        }

        updateBackPressAvailability()
    }

    private companion object {
        /** 宝宝数据迟迟读不出来时最多挡这么久，之后照常显示首页，数据到了再换根页面。 */
        const val FIRST_FRAME_HOLD_MAX_MS = 1_500L
    }
}
