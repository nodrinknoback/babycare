package com.zero.common.theme

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import com.zero.common.mmkv.MMKVKeys
import com.zero.common.mmkv.MMKVStore

/**
 * App 内深色设置：跟随系统 / 浅色 / 深色（纯黑）。
 *
 * App.onCreate 读 MMKV 后调用 [apply]，在任何 Activity 创建前生效，冷启动不会先白一下：
 * - Android 12 起交给 UiModeManager.setApplicationNightMode：系统会记住它，启动画面和系统绘制的界面也按它上色；
 *   AppCompat 保持跟随配置，避免两边各自重建一次 Activity。
 * - Android 11 及以下用 AppCompatDelegate.setDefaultNightMode。
 */
object DarkModeSetting {

    enum class Mode(val storeValue: String) {
        SYSTEM("system"),
        LIGHT("light"),
        DARK("dark");

        companion object {
            fun fromStoreValue(value: String?): Mode = entries.firstOrNull { it.storeValue == value } ?: SYSTEM
        }
    }

    fun get(): Mode = Mode.fromStoreValue(MMKVStore.getString(MMKVKeys.SETTINGS_DARK_MODE))

    /** 保存并立即生效；实际深浅变化时系统或 AppCompat 会重建 Activity。 */
    fun set(context: Context, mode: Mode) {
        MMKVStore.put(MMKVKeys.SETTINGS_DARK_MODE, mode.storeValue)
        apply(context)
    }

    fun apply(context: Context) {
        val mode = get()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
            context.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(
                when (mode) {
                    Mode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
                    Mode.LIGHT -> UiModeManager.MODE_NIGHT_NO
                    Mode.DARK -> UiModeManager.MODE_NIGHT_YES
                }
            )
        } else {
            AppCompatDelegate.setDefaultNightMode(
                when (mode) {
                    Mode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                    Mode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                    Mode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
                }
            )
        }
    }

    /** 切到 [mode] 后界面是否是深色：跟随系统时看系统本身的配置，不看 App 当前的覆盖。 */
    fun resolvesToNight(mode: Mode): Boolean = when (mode) {
        Mode.LIGHT -> false
        Mode.DARK -> true
        Mode.SYSTEM -> (Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }
}
