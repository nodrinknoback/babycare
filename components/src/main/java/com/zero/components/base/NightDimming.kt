package com.zero.components.base

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.drawable.ColorDrawable
import android.os.PowerManager
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.google.android.material.button.MaterialButton
import com.zero.common.theme.NightDimmingSetting
import com.zero.common.theme.ThemeManager
import java.lang.ref.WeakReference
import java.util.Calendar
import com.zero.common.R as CommonR

/**
 * 深夜护眼调光（只作用于计时页）：时段判断、夜间配置的 Context 和窗口亮度。
 *
 * 不新增第 3 套主题，也不重建 Activity：App 是浅色时，调光页用 [nightContext] 生成布局，
 * 从这一页打开的面板和提示框经 [dialogContext] 跟着用深色。
 */
object NightDimming {

    /** 手动亮度时降到当前亮度的这个比例。 */
    private const val BRIGHTNESS_FACTOR = 0.6f
    private const val MIN_BRIGHTNESS = 0.01f
    private const val DEFAULT_BRIGHTNESS_MAX = 255

    /** 正在显示、且换成了夜间配置的调光页；只在它可见期间非空。 */
    private var nightPage: WeakReference<Fragment>? = null

    internal fun isDueNow(): Boolean {
        val now = Calendar.getInstance()
        return NightDimmingSetting.isActiveAt(now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE))
    }

    internal fun isNight(context: Context): Boolean =
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    /**
     * 夜间配置的 Context：资源按 values-night 取，主题重新叠 AppTheme 与当前主题色 overlay。
     * 配置整份复制自 [base]，语言、字号、屏幕尺寸都跟页面一致，只改深浅色。
     * 用平台的 ContextThemeWrapper：common 的 getThemeColor 只认它，换成 AppCompat 的会取不到主题色（变透明）。
     */
    internal fun nightContext(base: Context): Context {
        val config = Configuration(base.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
        }
        return ContextThemeWrapper(base, CommonR.style.AppTheme).apply {
            applyOverrideConfiguration(config)
            theme.applyStyle(ThemeManager.getAppliedColor().overlayResId, true)
        }
    }

    /** 面板、提示框创建窗口时调用：调光页换成深色期间弹出的也用夜间配置，半夜不被白底晃眼。 */
    fun dialogContext(context: Context): Context =
        if (nightPage?.get() != null && !isNight(context)) nightContext(context) else context

    /**
     * 用 [dialogContext] 建出的对话框要声明自己是深色。AppCompat 会把对话框的资源配置改回 App 的深浅色，
     * 而这份资源和调光页共用底层实现：改了之后整页都会变回浅色配色。
     * 在 AppCompat 应用深浅色之前调用（如覆写 getDelegate）就不会改动；建好后再调用会立即改回深色。
     */
    fun keepNight(delegate: AppCompatDelegate) {
        delegate.localNightMode = AppCompatDelegate.MODE_NIGHT_YES
    }

    internal fun setNightPage(page: Fragment?) {
        nightPage = page?.let(::WeakReference)
    }

    internal fun isNightPage(page: Fragment): Boolean = nightPage?.get() === page

    /**
     * 调光时的窗口亮度。只在手动亮度时降到当前的 60%：自动亮度已经按暗环境调低，强行设值可能反而更亮；
     * 读到的亮度超出系统量程（个别厂商改过量程）时同样不覆盖。
     */
    internal fun dimmedBrightness(context: Context): Float? {
        val resolver = context.contentResolver
        val mode = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        if (mode != Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) return null
        val current = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, -1)
        val max = brightnessSettingMax()
        if (current <= 0 || current > max) return null
        return (current.toFloat() / max * BRIGHTNESS_FACTOR).coerceAtLeast(MIN_BRIGHTNESS)
    }

    @SuppressLint("DiscouragedApi")
    private fun brightnessSettingMax(): Int {
        val system = Resources.getSystem()
        val id = system.getIdentifier("config_screenBrightnessSettingMaximum", "integer", "android")
        return if (id != 0) runCatching { system.getInteger(id) }.getOrNull()?.takeIf { it > 0 } ?: DEFAULT_BRIGHTNESS_MAX
        else DEFAULT_BRIGHTNESS_MAX
    }
}

/**
 * 一个计时页的调光状态与效果，由页面基类在 onGetLayoutInflater / onViewCreated / onHiddenChanged / onDestroyView 转调，
 * 回到前台与显示时机跟随 Fragment 生命周期。
 *
 * - 进入页面时判断一次；从别的页面返回、从别的 App 切回来时重新判断，结果变了就只重建这一页的 View。
 * - 页面开着期间跨过时段边界不切换（喂到一半不突然变亮）：熄屏再亮屏、转屏都沿用进入时的结果。
 * - 生效时：窗口亮度降低、整页叠 6% 暖色滤镜、主按钮换暖琥珀、底部两个按钮放大；App 是浅色时这一页换深色、状态栏图标改浅色。
 */
class NightDimmingController(private val fragment: Fragment) : DefaultLifecycleObserver {

    /** 转屏重建时沿用进入页面时的判断；进程被回收后重新判断（那算「回到页面」）。 */
    class State : ViewModel() {
        var active: Boolean? = null
    }

    private val state: State by lazy { ViewModelProvider(fragment)[State::class.java] }
    private var nightThemed = false
    private var leftByUser = false
    private var windowApplied = false
    private var savedLightStatusBars = false
    private var savedLightNavigationBars = false

    init {
        fragment.lifecycle.addObserver(this)
    }

    /** onGetLayoutInflater：生效且 App 是浅色时，这一页用夜间配置生成布局。 */
    fun wrapInflater(inflater: LayoutInflater): LayoutInflater {
        val active = state.active ?: NightDimming.isDueNow().also { state.active = it }
        nightThemed = active && !NightDimming.isNight(inflater.context)
        return if (nightThemed) inflater.cloneInContext(NightDimming.nightContext(inflater.context)) else inflater
    }

    /** onViewCreated：整页暖色滤镜，主按钮暖琥珀，底部两个按钮放大一档。 */
    fun decorate(root: View, primary: MaterialButton?, secondary: MaterialButton?) {
        if (state.active != true) return
        root.foreground = ColorDrawable(ContextCompat.getColor(root.context, CommonR.color.night_dimming_filter))
        val height = root.resources.getDimensionPixelSize(CommonR.dimen.night_dimming_button_height)
        primary?.apply {
            backgroundTintList = AppCompatResources.getColorStateList(context, CommonR.color.button_night_dimming_background)
            val content = AppCompatResources.getColorStateList(context, CommonR.color.button_night_dimming_content)
            setTextColor(content)
            iconTint = content
            minHeight = height
        }
        secondary?.minHeight = height
    }

    fun onHiddenChanged(hidden: Boolean) {
        if (hidden) {
            clearWindow()
        } else if (!reevaluate()) {
            applyWindow()
        }
    }

    fun onDestroyView() = clearWindow()

    override fun onStart(owner: LifecycleOwner) {
        if (leftByUser) {
            leftByUser = false
            reevaluate()
        }
    }

    override fun onResume(owner: LifecycleOwner) {
        if (!fragment.isHidden) applyWindow()
    }

    override fun onStop(owner: LifecycleOwner) {
        // 熄屏导致的停止不算离开页面，亮屏回来不重新判断
        val power = fragment.context?.getSystemService(Context.POWER_SERVICE) as? PowerManager
        leftByUser = power?.isInteractive == true
    }

    /** 回到页面时重新判断；结果变了就重建这一页的 View（滤镜、按钮和配色一起换），返回是否变了。 */
    private fun reevaluate(): Boolean {
        val due = NightDimming.isDueNow()
        if (state.active == null || due == state.active) return false
        state.active = due
        clearWindow()
        fragment.view?.post(::recreateView)
        return true
    }

    /** 拆下再装回同一个 Fragment，只重建 View；页面状态在 ViewModel 里不受影响。临时去掉转场，免得整页滑出滑入。 */
    private fun recreateView() {
        if (!fragment.isAdded || fragment.isHidden) return
        val fm = fragment.parentFragmentManager
        if (fm.isStateSaved || fm.isDestroyed) return
        val enter = fragment.enterTransition
        val exit = fragment.exitTransition
        fragment.enterTransition = null
        fragment.exitTransition = null
        try {
            fm.beginTransaction().detach(fragment).commitNow()
            fm.beginTransaction().attach(fragment).commitNow()
        } finally {
            fragment.enterTransition = enter
            fragment.exitTransition = exit
        }
    }

    private fun applyWindow() {
        if (state.active != true || windowApplied) return
        val window = fragment.activity?.window ?: return
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        savedLightStatusBars = bars.isAppearanceLightStatusBars
        savedLightNavigationBars = bars.isAppearanceLightNavigationBars
        bars.isAppearanceLightStatusBars = false
        bars.isAppearanceLightNavigationBars = false
        NightDimming.dimmedBrightness(window.context)?.let { brightness ->
            window.attributes = window.attributes.apply { screenBrightness = brightness }
        }
        if (nightThemed) NightDimming.setNightPage(fragment)
        windowApplied = true
    }

    private fun clearWindow() {
        if (!windowApplied) return
        windowApplied = false
        if (NightDimming.isNightPage(fragment)) NightDimming.setNightPage(null)
        val window = fragment.activity?.window ?: return
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        bars.isAppearanceLightStatusBars = savedLightStatusBars
        bars.isAppearanceLightNavigationBars = savedLightNavigationBars
        window.attributes = window.attributes.apply {
            screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
    }
}
