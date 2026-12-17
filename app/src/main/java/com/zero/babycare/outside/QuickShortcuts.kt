package com.zero.babycare.outside

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.zero.babycare.MainActivity
import com.zero.babycare.R
import com.zero.common.R as CommonR
import com.zero.common.util.FailureLog
import com.zero.common.util.LanguageManager

/**
 * 桌面长按图标出现的动态快捷方式「开始喂奶」「开始睡觉」「记尿布」。
 *
 * 不用静态快捷方式：系统启动静态快捷方式时会销毁 App 里已有的 Activity，正在用的页面会丢。
 * 动态快捷方式指向透明跳板 [ShortcutTrampolineActivity]，由它转给 MainActivity。
 * 标题是固定文字，不带宝宝名字；作用于当前宝宝。
 */
internal object QuickShortcuts {

    private val entries = listOf(
        Triple(QuickEntry.START_FEEDING, R.string.shortcut_feeding, CommonR.drawable.ic_shortcut_feeding),
        Triple(QuickEntry.START_SLEEP, R.string.shortcut_sleep, CommonR.drawable.ic_shortcut_sleep),
        Triple(QuickEntry.RECORD_DIAPER, R.string.shortcut_diaper, CommonR.drawable.ic_shortcut_diaper)
    )

    /** App 在前台时调用（后台调用有频率限制）；标题跟随应用语言，每次进入都按当前语言重建。 */
    fun update(context: Context) {
        val localized = LanguageManager.localizedContext(context)
        val shortcuts = entries.mapIndexed { rank, (entry, label, icon) ->
            ShortcutInfoCompat.Builder(context, entry.name.lowercase())
                .setShortLabel(localized.getString(label))
                .setLongLabel(localized.getString(label))
                .setIcon(IconCompat.createWithResource(context, icon))
                .setIntent(OutsideEntry.shortcutIntent(context, entry))
                // 挂在 App 的启动图标上（Debug 包另有组件展示页的启动入口，不指定会挂到它上面）
                .setActivity(ComponentName(context, MainActivity::class.java))
                .setRank(rank)
                .build()
        }
        try {
            ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
        } catch (failure: Exception) {
            // 部分桌面不支持或限流时只是不显示快捷方式，不影响 App 本身。
            FailureLog.warning(FailureLog.OUTSIDE_SURFACE) { "shortcuts ${failure.javaClass.simpleName}" }
        }
    }

    /** 家长用过某个入口，系统据此调整快捷方式的推荐顺序。 */
    fun reportUsed(context: Context, entry: QuickEntry) {
        if (entries.none { it.first == entry }) return
        runCatching { ShortcutManagerCompat.reportShortcutUsed(context, entry.name.lowercase()) }
    }
}

/**
 * 快捷方式的透明跳板：快捷方式按官方建议带 CLEAR_TASK，跳板有自己的 taskAffinity，清掉的只是它自己的任务；
 * 它把动作转给 MainActivity（已在运行时走 onNewIntent，正在编辑的页面不丢），然后立即结束。
 */
class ShortcutTrampolineActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        OutsideEntry.forward(intent, this)?.let(::startActivity)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
