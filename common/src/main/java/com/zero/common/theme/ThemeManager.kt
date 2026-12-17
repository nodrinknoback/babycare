package com.zero.common.theme

import android.app.Activity
import androidx.annotation.StyleRes
import com.zero.common.R
import com.zero.common.mmkv.MMKVStore
import com.zero.common.util.BabyGender

/**
 * 主题管理器：在 Activity 创建前把主题色 overlay 叠到 AppTheme 上。
 * 默认跟随宝宝性别（男孩和未知用海蓝，女孩用玫瑰）；鼠尾草、石墨两种 overlay 已就位，设置项在 P2 接入。
 */
object ThemeManager {

    /**
     * 跟随宝宝性别时用的主题色。
     *
     * 存的是性别对应的枚举名（BOY / GIRL），沿用历史 MMKV 值；真正生效的是 [overlayResId] 指向的主题色 overlay。
     */
    enum class BabyTheme(@StyleRes val overlayResId: Int) {
        /** 男孩和性别未知：海蓝 */
        BOY(R.style.ThemeOverlay_BabyCare_Ocean),
        /** 女孩：玫瑰 */
        GIRL(R.style.ThemeOverlay_BabyCare_Rose)
    }

    private const val KEY_THEME = "baby_theme"

    /**
     * 根据性别编码获取对应主题
     * @param gender 性别编码，兼容历史保存的本地化展示值
     * @return 对应的主题枚举
     */
    fun getThemeByGender(gender: String?): BabyTheme {
        return when (BabyGender.normalize(gender)) {
            BabyGender.GIRL -> BabyTheme.GIRL
            BabyGender.BOY -> BabyTheme.BOY
            // 未识别性别不再进入中性主题，统一回退到男孩主题以保持主题集合只有两种。
            else -> BabyTheme.BOY
        }
    }

    /**
     * 保存当前主题
     */
    fun saveTheme(theme: BabyTheme) {
        MMKVStore.put(KEY_THEME, theme.name)
    }

    /**
     * 获取已保存的主题
     */
    fun getSavedTheme(): BabyTheme {
        return try {
            val name = MMKVStore.getString(KEY_THEME, BabyTheme.BOY.name) ?: BabyTheme.BOY.name
            BabyTheme.valueOf(name)
        } catch (e: Exception) {
            // 兼容历史版本中已保存的旧主题值，读取失败时回退男孩主题。
            BabyTheme.BOY
        }
    }

    /**
     * 应用主题到 Activity
     * ⚠️ 必须在 super.onCreate() 之前调用
     *
     * @param activity 目标 Activity
     * @param theme 要应用的主题，默认使用已保存的主题
     */
    fun applyTheme(activity: Activity, theme: BabyTheme = getSavedTheme()) {
        activity.setTheme(R.style.AppTheme)
        activity.theme.applyStyle(theme.overlayResId, true)
    }

    /**
     * 切换宝宝并更新主题
     * @param gender 新宝宝的性别
     * @return true 如果主题发生变化需要 recreate Activity
     */
    fun switchBabyTheme(gender: String?): Boolean {
        val newTheme = getThemeByGender(gender)
        val oldTheme = getSavedTheme()

        if (newTheme != oldTheme) {
            saveTheme(newTheme)
            return true
        }
        return false
    }

    /**
     * 判断是否需要切换主题（不执行保存）
     * @param gender 新宝宝的性别
     * @return true 如果主题会发生变化
     */
    fun needsThemeChange(gender: String?): Boolean {
        val newTheme = getThemeByGender(gender)
        val oldTheme = getSavedTheme()
        return newTheme != oldTheme
    }

    /**
     * 重置为兜底主题。
     *
     * 兜底值使用男孩主题，避免恢复出产品不再设计的中性主题。
     */
    fun resetToDefaultTheme() {
        saveTheme(BabyTheme.BOY)
    }
}

