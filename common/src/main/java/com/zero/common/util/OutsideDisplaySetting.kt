package com.zero.common.util

import com.zero.common.mmkv.MMKVKeys
import com.zero.common.mmkv.MMKVStore

/**
 * App 外（锁屏、通知、小组件、磁贴）的显示设置。
 *
 * - 锁屏实时计时：默认开，关掉后计时只在 App 内显示。
 * - 显示名字：默认关，App 外的标题只写「喂奶计时」这类文字；打开后在标题前加宝宝的完整名字。
 *   名字属于敏感数据，锁屏上默认不出现。
 */
object OutsideDisplaySetting {

    fun isLiveTimerEnabled(): Boolean = MMKVStore.getBoolean(MMKVKeys.SETTINGS_LIVE_TIMER_ENABLED, true)

    fun setLiveTimerEnabled(enabled: Boolean) {
        MMKVStore.put(MMKVKeys.SETTINGS_LIVE_TIMER_ENABLED, enabled)
    }

    fun isShowNameEnabled(): Boolean = MMKVStore.getBoolean(MMKVKeys.SETTINGS_SHOW_NAME_OUTSIDE, false)

    fun setShowNameEnabled(enabled: Boolean) {
        MMKVStore.put(MMKVKeys.SETTINGS_SHOW_NAME_OUTSIDE, enabled)
    }
}
