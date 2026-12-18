package com.zero.common.theme

import android.app.Activity
import androidx.annotation.ColorRes
import androidx.annotation.StyleRes
import com.zero.common.R
import com.zero.common.mmkv.MMKVKeys
import com.zero.common.mmkv.MMKVStore
import com.zero.common.util.BabyGender
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 主题色管理：在 Activity 创建前把主题色 overlay 叠到 AppTheme 上。
 *
 * 主题色是全局一个设置：默认「跟随宝宝性别」（男孩和性别未知用海蓝，女孩用玫瑰），也可以指定 4 种颜色之一。
 * Activity 创建时 Room 还没读出当前宝宝，所以把上次解析出的颜色缓存在 MMKV，先按缓存上色，
 * 宝宝数据就绪后再用 [updateAppliedColor] 校正，变了才重建 Activity。
 */
object ThemeManager {

    /** 4 种主题色。[storeValue] 写进 MMKV，改了会丢用户的选择。 */
    enum class ThemeColor(
        val storeValue: String,
        @StyleRes val overlayResId: Int,
        /** 头像底色等需要直接取色的地方用它（浅色 / 深色各有取值）。 */
        @ColorRes val brandColorRes: Int
    ) {
        OCEAN("ocean", R.style.ThemeOverlay_BabyCare_Ocean, R.color.theme_ocean_brand),
        ROSE("rose", R.style.ThemeOverlay_BabyCare_Rose, R.color.theme_rose_brand),
        SAGE("sage", R.style.ThemeOverlay_BabyCare_Sage, R.color.theme_sage_brand),
        GRAPHITE("graphite", R.style.ThemeOverlay_BabyCare_Graphite, R.color.theme_graphite_brand);

        companion object {
            fun fromStoreValue(value: String?): ThemeColor? = entries.firstOrNull { it.storeValue == value }
        }
    }

    /** 跟随性别时的颜色：只有女孩用玫瑰，男孩和未填写都用海蓝。 */
    fun colorForGender(gender: String?): ThemeColor =
        if (BabyGender.normalize(gender) == BabyGender.GIRL) ThemeColor.ROSE else ThemeColor.OCEAN

    /** 主题色设置变更通知，供常驻抽屉在无需重建 Activity（如固定色切回跟随性别且当前宝宝同色）时刷新其他宝宝头像色。 */
    private val _fixedColorFlow = MutableStateFlow(getFixedColor())
    val fixedColorFlow: StateFlow<ThemeColor?> = _fixedColorFlow.asStateFlow()

    /** 用户指定的主题色；null 表示跟随宝宝性别（默认）。 */
    fun getFixedColor(): ThemeColor? =
        ThemeColor.fromStoreValue(MMKVStore.getString(MMKVKeys.THEME_COLOR_SETTING))

    /** 保存主题色设置；传 null 恢复跟随性别。调用方随后用 [updateAppliedColor] 判断要不要重建。 */
    fun setFixedColor(color: ThemeColor?) {
        if (color == null) MMKVStore.remove(MMKVKeys.THEME_COLOR_SETTING)
        else MMKVStore.put(MMKVKeys.THEME_COLOR_SETTING, color.storeValue)
        _fixedColorFlow.value = color
    }

    /** 某个宝宝在当前设置下的颜色：当前宝宝决定界面主题色，每个宝宝的头像底色也用它。 */
    fun colorFor(gender: String?): ThemeColor = getFixedColor() ?: colorForGender(gender)

    /** 当前界面用的主题色（上次解析的缓存）。 */
    fun getAppliedColor(): ThemeColor =
        ThemeColor.fromStoreValue(MMKVStore.getString(MMKVKeys.THEME_COLOR_APPLIED)) ?: ThemeColor.OCEAN

    /**
     * 应用主题到 Activity
     * ⚠️ 必须在 super.onCreate() 之前调用
     */
    fun applyTheme(activity: Activity, color: ThemeColor = getAppliedColor()) {
        activity.setTheme(R.style.AppTheme)
        activity.theme.applyStyle(color.overlayResId, true)
    }

    /**
     * 按当前宝宝（没有宝宝时传 null）和主题色设置重新解析并缓存。
     * @return true 表示颜色变了，调用方需要重建 Activity 才能生效
     */
    fun updateAppliedColor(currentBabyGender: String?): Boolean {
        val resolved = colorFor(currentBabyGender)
        if (resolved == getAppliedColor()) return false
        MMKVStore.put(MMKVKeys.THEME_COLOR_APPLIED, resolved.storeValue)
        return true
    }
}
