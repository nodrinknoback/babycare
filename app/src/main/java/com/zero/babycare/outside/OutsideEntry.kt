package com.zero.babycare.outside

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.zero.babycare.MainActivity

/**
 * App 外入口（小组件、快捷方式、磁贴、提醒按钮）打开 App 时要做的事。
 *
 * 只写库、不用家长选择的动作（小组件「睡觉」「醒了」、磁贴结束计时）不走这里，由广播交给 WorkManager；
 * 这里都是要在 App 里完成的：选喂哪一侧、选尿布类型、打开对应页面。
 */
internal enum class QuickEntry {
    /** 按首页「喂奶」行「+」的规则分发（[com.zero.babycare.home.FeedingQuickStartPolicy]） */
    START_FEEDING,

    /** 开始睡觉；已经在睡就打开睡眠页 */
    START_SLEEP,

    /** 打开一键尿布面板 */
    RECORD_DIAPER,

    /** 打开喂奶页（小组件点按、待核对的喂奶） */
    OPEN_FEEDING,

    /** 打开睡眠页 */
    OPEN_SLEEP,

    /** 只是回到 App 首页 */
    OPEN_HOME
}

/**
 * 解析后的入口；[babyId] 为空时作用于当前宝宝（快捷方式是固定文字，不绑定宝宝）。
 * [fromReminder] 表示从提醒通知的按钮进来：按钮不会像点通知本身那样自动收起通知，由 App 收起。
 */
internal data class QuickEntryRequest(val entry: QuickEntry, val babyId: Int?, val stableId: String?,
    val fromReminder: Boolean = false)

internal object OutsideEntry {
    const val ACTION = "com.zero.babycare.action.QUICK_ENTRY"
    private const val EXTRA_ENTRY = "quick_entry"
    private const val EXTRA_BABY_ID = "quick_entry_baby_id"
    private const val EXTRA_BABY_STABLE_ID = "quick_entry_baby_stable_id"
    private const val EXTRA_FROM_REMINDER = "quick_entry_from_reminder"

    /** 打开 MainActivity 的 Intent；已在前台时走 onNewIntent，不新建 Activity。 */
    fun intent(context: Context, entry: QuickEntry, babyId: Int? = null, stableId: String? = null,
        fromReminder: Boolean = false): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = ACTION
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            // extras 不参与 PendingIntent 身份匹配；URI 让每个入口、每个宝宝、每个来源各占一个 PendingIntent。
            data = Uri.Builder().scheme("babycare").authority(if (fromReminder) "reminder-entry" else "entry")
                .appendPath(entry.name).appendPath((babyId ?: 0).toString()).build()
            putExtra(EXTRA_ENTRY, entry.name)
            babyId?.let { putExtra(EXTRA_BABY_ID, it) }
            stableId?.let { putExtra(EXTRA_BABY_STABLE_ID, it) }
            if (fromReminder) putExtra(EXTRA_FROM_REMINDER, true)
        }

    fun pendingIntent(context: Context, entry: QuickEntry, babyId: Int? = null, stableId: String? = null,
        fromReminder: Boolean = false): PendingIntent =
        PendingIntent.getActivity(context, 0, intent(context, entry, babyId, stableId, fromReminder),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** 外部传入的参数不可信：动作名不认识就整条丢弃。读完即清掉，Activity 重建时不重复执行。 */
    fun consume(intent: Intent?): QuickEntryRequest? {
        if (intent?.action != ACTION) return null
        val entry = intent.getStringExtra(EXTRA_ENTRY)?.let { runCatching { QuickEntry.valueOf(it) }.getOrNull() }
        val babyId = intent.getIntExtra(EXTRA_BABY_ID, -1).takeIf { it > 0 }
        val stableId = intent.getStringExtra(EXTRA_BABY_STABLE_ID)
        val fromReminder = intent.getBooleanExtra(EXTRA_FROM_REMINDER, false)
        intent.removeExtra(EXTRA_ENTRY)
        intent.removeExtra(EXTRA_BABY_ID)
        intent.removeExtra(EXTRA_BABY_STABLE_ID)
        intent.removeExtra(EXTRA_FROM_REMINDER)
        return entry?.let { QuickEntryRequest(it, babyId, stableId, fromReminder) }
    }

    /** 快捷方式经透明跳板转进来：只带动作名，不带宝宝。 */
    fun forward(source: Intent?, context: Context): Intent? {
        val entry = source?.getStringExtra(EXTRA_ENTRY)?.let { runCatching { QuickEntry.valueOf(it) }.getOrNull() }
            ?: return null
        return intent(context, entry)
    }

    /** 快捷方式的 Intent：目标是透明跳板，带 CLEAR_TASK 只清跳板自己的任务。 */
    fun shortcutIntent(context: Context, entry: QuickEntry): Intent =
        Intent(context, ShortcutTrampolineActivity::class.java).apply {
            action = ACTION
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra(EXTRA_ENTRY, entry.name)
        }
}
