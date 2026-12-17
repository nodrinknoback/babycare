package com.zero.babycare

import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import com.blankj.utilcode.util.ToastUtils
import com.zero.babycare.babies.BabyCardUiModel
import com.zero.babycare.databinding.ActivityMainBinding
import com.zero.babycare.databinding.LayoutNavDrawerBinding
import com.zero.babycare.navigation.BackPressHandler
import com.zero.babycare.navigation.NavTarget
import com.zero.babycare.navigation.PageStackNavigator
import com.zero.babycare.reminder.ReminderNotifier
import com.zero.babycare.reminder.ReminderType
import com.zero.babydata.entity.BabyInfo
import com.zero.common.ext.launchInLifecycle
import com.zero.common.theme.ThemeManager
import com.zero.components.base.BaseActivity
import com.zero.components.base.applyHorizontalSystemBarPadding
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlin.getValue

class MainActivity : BaseActivity<ActivityMainBinding>() {

    private val vm by viewModels<MainViewModel>()
    private lateinit var navigator: PageStackNavigator
    private val backPressCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            handleSystemBack()
        }
    }
    
    /** 侧边栏绑定 */
    private val drawerBinding: LayoutNavDrawerBinding by lazy {
        LayoutNavDrawerBinding.bind(binding.navDrawer.root)
    }
    private var shouldChooseInitialDestination = false
    private val ageClockReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            vm.refreshBabyAges()
        }
    }
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleReminderIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        vm.onAppForeground()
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

    /**
     * 覆写主题应用逻辑
     * 根据当前选中的宝宝性别设置主题
     */
    override fun applyThemeIfNeeded() {
        // 此入口在 super.onCreate 前调用，SavedStateRegistry 尚未恢复，不能创建带
        // SavedStateHandle 的 ViewModel。先用缓存主题，Room 就绪后由观察者校正宝宝主题。
        ThemeManager.applyTheme(this)
    }

    /**
     * 切换宝宝并更新主题
     * @param babyInfo 新选中的宝宝信息
     */
    fun switchBabyAndUpdateTheme(babyInfo: BabyInfo) {
        // 保存当前宝宝
        vm.setCurrentBaby(babyInfo)
        // 更新侧边栏显示
        updateDrawerBabyInfo(babyInfo)
        // 检查是否需要切换主题
        if (ThemeManager.switchBabyTheme(babyInfo.gender)) {
            // 主题发生变化，需要重建 Activity
            recreate()
        }
    }

    override fun initView(savedInstanceState: Bundle?) {
        shouldChooseInitialDestination = savedInstanceState == null
        // 横屏时三键导航与挖孔在两侧，由页面容器让开；顶部和底部由各页面的顶栏、滚动容器自己处理。
        binding.flContainer.applyHorizontalSystemBarPadding()
        // 页面栈：首帧前先把根页面放好，之后随 ViewModel 的栈增减页面
        navigator = PageStackNavigator(this, R.id.flContainer, vm::onPagesPopped)
        navigator.render(vm.navStack.value)
        // 初始化侧边栏
        setupDrawer()
        // 统一系统返回
        setupBackPressDispatcher()
        // 监听页面栈变化
        observeNavStack()
        observeCurrentBaby()
        launchInLifecycle {
            vm.currentBabyCard.collectLatest { card ->
                if (card != null && card.baby.babyId == vm.currentBaby.value?.babyId) {
                    renderDrawerBabyInfo(card)
                } else if (vm.babyDataLoaded.value && vm.currentBaby.value == null) {
                    showNoBabyState()
                }
            }
        }
        observeBabyDeletionResults()
    }

    /**
     * 初始化侧边栏
     */
    private fun setupDrawer() {
        // 首页去掉显式菜单按钮后，确保 DrawerLayout 自身的 start 侧边缘手势不被状态恢复锁住。
        binding.drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED, GravityCompat.START)
        binding.drawerLayout.setScrimColor(ContextCompat.getColor(this, com.zero.common.R.color.drawer_scrim))
        binding.drawerLayout.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerSlide(drawerView: View, slideOffset: Float) {
                updateBackPressAvailability(drawerVisible = slideOffset > 0f)
            }

            override fun onDrawerOpened(drawerView: View) {
                vm.refreshBabyAges()
                updateBackPressAvailability()
            }

            override fun onDrawerClosed(drawerView: View) {
                updateBackPressAvailability()
            }
        })
        
        // 更新当前宝宝信息
        val currentBaby = vm.getCurrentBabyInfo()
        if (currentBaby != null) {
            updateDrawerBabyInfo(currentBaby)
        } else {
            showNoBabyState()
        }
        
        // 点击宝宝信息区域 -> 进入宝宝详情
        drawerBinding.clBabyInfo.setOnClickListener {
            closeDrawer()
            val currentBabyInfo = vm.getCurrentBabyInfo()
            if (currentBabyInfo != null) {
                // 进入宝宝详情/编辑页面
                vm.navigateTo(NavTarget.BabyInfo.edit(currentBabyInfo.babyId))
            } else {
                // 没有宝宝，进入创建页面
                vm.navigateTo(NavTarget.BabyInfo.create())
            }
        }

        // 所有宝宝
        drawerBinding.llAllBabies.setOnClickListener {
            closeDrawer()
            vm.navigateTo(NavTarget.AllChildren)
        }
        
        // 设置
        drawerBinding.llSettings.setOnClickListener {
            closeDrawer()
            vm.navigateTo(NavTarget.Settings())
        }
    }

    private fun setupBackPressDispatcher() {
        onBackPressedDispatcher.addCallback(this, backPressCallback)
        updateBackPressAvailability()
    }

    /**
     * 系统在手势开始前就要知道谁处理返回：只有抽屉可见、或栈顶页面要自己拦截（有未保存的修改要确认）时才接管；
     * 其余情况交给 FragmentManager 弹栈（预测返回跟手），在根页面交给系统（回桌面预览）。
     */
    private fun updateBackPressAvailability(
        drawerVisible: Boolean = binding.drawerLayout.isDrawerVisible(GravityCompat.START)
    ) {
        val top = if (::navigator.isInitialized) navigator.topFragment else null
        backPressCallback.isEnabled = drawerVisible || (top as? BackPressHandler)?.interceptsSystemBack() == true
    }

    /**
     * 更新侧边栏宝宝信息
     */
    private fun updateDrawerBabyInfo(babyInfo: BabyInfo) {
        drawerBinding.tvBabyName.text = babyInfo.name
        // 年龄由 VM 的完整 UI 状态更新；切换宝宝时不短暂展示上一个宝宝的年龄。
        vm.currentBabyCard.value?.takeIf { it.baby.babyId == babyInfo.babyId }?.let(::renderDrawerBabyInfo)
            ?: run { drawerBinding.tvBabyDays.visibility = View.GONE }
    }

    private fun renderDrawerBabyInfo(card: BabyCardUiModel) {
        drawerBinding.tvBabyName.text = card.baby.name
        drawerBinding.tvBabyDays.visibility = View.VISIBLE
        drawerBinding.tvBabyDays.text = card.ageDays?.let { getString(card.ageFullTextRes, it) }
            ?: getString(card.ageFullTextRes)
    }

    /**
     * 显示无宝宝状态
     */
    private fun showNoBabyState() {
        drawerBinding.tvBabyName.text = getString(com.zero.common.R.string.no_baby_yet)
        drawerBinding.tvBabyDays.visibility = View.VISIBLE
        drawerBinding.tvBabyDays.text = getString(com.zero.common.R.string.add_baby)
    }

    /** 页面栈变化时增减页面；回到前台时重新收集，补上在后台期间没能提交的变化。 */
    private fun observeNavStack() {
        launchInLifecycle {
            vm.navStack.collect { stack ->
                navigator.render(stack)
                updateBackPressAvailability()
            }
        }
    }

    /** 全局删除结果仅在宿主显示，避免旧页面闭包或多个常驻页面重复消费。 */
    private fun observeBabyDeletionResults() {
        launchInLifecycle {
            vm.babyDeletionEffects.collect { result ->
                val message = when (result) {
                    MainViewModel.BabyDeletionResult.SUCCESS -> com.zero.common.R.string.delete_success
                    MainViewModel.BabyDeletionResult.FAILED -> com.zero.common.R.string.record_delete_failed
                }
                ToastUtils.showShort(getString(message))
            }
        }
    }

    /** 当前宝宝变化时同步侧栏与主题，包括备份覆盖导入后的数据域切换。 */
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

                    if (shouldChooseInitialDestination) {
                        shouldChooseInitialDestination = false
                        vm.navigateTo(if (baby == null) NavTarget.BabyInfo.create() else NavTarget.Dashboard)
                    }

                    if (baby == null) {
                        if (ThemeManager.getSavedTheme() != ThemeManager.BabyTheme.BOY) {
                            ThemeManager.resetToDefaultTheme()
                            recreate()
                            return@collectLatest
                        }
                        showNoBabyState()
                        return@collectLatest
                    }
                    updateDrawerBabyInfo(baby)
                    if (ThemeManager.switchBabyTheme(baby.gender)) {
                        recreate()
                    }
                }
        }
    }

    /**
     * 打开侧边栏
     */
    fun openDrawer() {
        // 打开动画的首帧之前也应先关闭抽屉，不能让快速返回直接退出首页。
        backPressCallback.isEnabled = true
        binding.drawerLayout.openDrawer(GravityCompat.START)
    }

    /**
     * 关闭侧边栏
     */
    fun closeDrawer() {
        binding.drawerLayout.closeDrawer(GravityCompat.START)
    }

    /**
     * 侧边栏是否打开
     */
    fun isDrawerOpen(): Boolean {
        return binding.drawerLayout.isDrawerOpen(GravityCompat.START)
    }

    override fun initData(savedInstanceState: Bundle?) {
        // 系统恢复任务时可能重新传入仍带提醒参数的原始 Intent；此时保存的导航和草稿优先。
        // 真正的新通知由 onNewIntent 处理，仅首次启动消费初始提醒。
        if (savedInstanceState == null && handleReminderIntent(intent)) {
            shouldChooseInitialDestination = false
        }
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
        if (binding.drawerLayout.isDrawerVisible(GravityCompat.START)) {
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

    /**
     * 刷新侧边栏宝宝信息
     */
    fun refreshDrawerBabyInfo() {
        val currentBaby = vm.getCurrentBabyInfo()
        if (currentBaby != null) {
            updateDrawerBabyInfo(currentBaby)
        } else {
            showNoBabyState()
        }
    }
}
