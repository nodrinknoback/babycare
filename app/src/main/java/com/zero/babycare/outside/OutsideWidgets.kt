package com.zero.babycare.outside

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.zero.babycare.R
import com.zero.babycare.home.record.RecordLabels
import com.zero.babycare.home.record.RecordTimeText
import com.zero.babydata.domain.TimerPart
import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.entity.FeedingRecord
import com.zero.babydata.entity.FeedingType
import com.zero.common.R as CommonR
import com.zero.common.util.DurationFormatUtils
import com.zero.common.util.DurationText
import com.zero.common.util.FailureLog
import com.zero.common.util.LanguageManager
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * 桌面小组件的渲染：按 [OutsideSnapshot] 画小号（2×2）和中号（4×2）两种 RemoteViews。
 *
 * - 在桌面进程里渲染：布局只用 RemoteViews 支持的控件，颜色和文字样式用 @color（values / values-night），
 *   跟随系统深浅色，不跟 App 内的深色设置和深夜调光。
 * - 计时中用 RemoteViews 的 Chronometer 交给系统走秒，基准是 elapsedRealtime，重启后归零，
 *   所以开机、改时间时要重画（[TimerBootReceiver]、ReminderSystemReceiver 的补发任务会调用 [OutsideSurfaces.renderNow]）。
 * - 「距上次」这种按分钟的文字由周期任务和写库后的刷新更新，最多滞后 [PERIODIC_MINUTES] 分钟；说明行的时刻始终准确。
 */
internal object OutsideWidgets {
    private const val REFRESH_WORK = "outside_widget_refresh"
    private const val PERIODIC_WORK = "outside_widget_periodic"
    private const val PERIODIC_MINUTES = 15L
    /** 超过一天没有睡醒记录就不说「醒着多久」：长时间没记不代表一直醒着（与首页状态卡同一口径） */
    private val STALE_WAKE_MS = TimeUnit.DAYS.toMillis(1)

    fun hasWidgets(context: Context): Boolean = widgetIds(context, SmallStatusWidget::class.java).isNotEmpty() ||
        widgetIds(context, MediumStatusWidget::class.java).isNotEmpty()

    fun render(context: Context, snapshot: OutsideSnapshot) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val text = LanguageManager.localizedContext(context)
        widgetIds(context, SmallStatusWidget::class.java).takeIf { it.isNotEmpty() }
            ?.let { manager.updateAppWidget(it, smallViews(context, text, snapshot)) }
        widgetIds(context, MediumStatusWidget::class.java).takeIf { it.isNotEmpty() }
            ?.let { manager.updateAppWidget(it, mediumViews(context, text, snapshot)) }
    }

    /**
     * 按下中号小组件的「睡觉 / 醒了」后先把按钮字换成「处理中」：加急任务没有承诺的延迟，
     * 任务写完库后按 Room 整体重画，按钮自然换回。只改这一个文字，不读库，在广播里做也很轻。
     */
    fun markWorking(context: Context) {
        val ids = widgetIds(context, MediumStatusWidget::class.java)
        if (ids.isEmpty()) return
        val views = RemoteViews(context.packageName, R.layout.widget_medium)
        views.setTextViewText(R.id.tvSleepAction, LanguageManager.localizedContext(context).getString(R.string.widget_working))
        AppWidgetManager.getInstance(context)?.partiallyUpdateAppWidget(ids, views)
    }

    /** 小组件被加到桌面、系统定期更新或开机后：交给后台任务按 Room 重画。 */
    fun requestRender(context: Context) {
        val work = OneTimeWorkRequestBuilder<WidgetRefreshWorker>().build()
        WorkManager.getInstance(context).enqueueUniqueWork(REFRESH_WORK, ExistingWorkPolicy.REPLACE, work)
    }

    /** 桌面上有小组件时每 15 分钟重画一次（系统 updatePeriodMillis 最短 30 分钟，只作兜底）。 */
    fun schedulePeriodic(context: Context) {
        val work = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(PERIODIC_MINUTES, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, work)
    }

    fun cancelPeriodicIfUnused(context: Context) {
        if (!hasWidgets(context)) WorkManager.getInstance(context).cancelUniqueWork(PERIODIC_WORK)
    }

    private fun widgetIds(context: Context, provider: Class<out AppWidgetProvider>): IntArray =
        runCatching { AppWidgetManager.getInstance(context)?.getAppWidgetIds(ComponentName(context, provider)) }
            .getOrNull() ?: IntArray(0)

    // ==================== 小号 ====================

    /** 小号：「距上次喂奶 2小时15分 / 14:41 · 母乳 18分」，计时中换成「睡眠中 1:25:08 / 20:40 入睡」；点按打开对应页面。 */
    private fun smallViews(context: Context, text: Context, snapshot: OutsideSnapshot): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_small)
        val baby = snapshot.baby
        if (baby == null) {
            showEmpty(views, text)
            views.setOnClickPendingIntent(android.R.id.background, OutsideEntry.pendingIntent(context, QuickEntry.OPEN_HOME))
            return views
        }
        views.setViewVisibility(R.id.widgetContent, View.VISIBLE)
        views.setViewVisibility(R.id.tvEmpty, View.GONE)
        val timer = snapshot.primaryTimer
        val open = if (timer != null) {
            val label = text.getString(if (timer.kind == TimerRecordKind.SLEEP) R.string.widget_state_sleeping
                else R.string.dashboard_state_feeding)
            views.setTextViewText(R.id.tvLabel, named(text, snapshot, label))
            bindTimer(views, R.id.tvValue, R.id.chValue, timer, text)
            views.setTextViewText(R.id.tvDetail, timerDetail(text, timer))
            if (timer.kind == TimerRecordKind.SLEEP) QuickEntry.OPEN_SLEEP else QuickEntry.OPEN_FEEDING
        } else {
            views.setTextViewText(R.id.tvLabel, named(text, snapshot, text.getString(R.string.widget_since_feeding)))
            bindSince(views, R.id.tvValue, R.id.chValue, text, snapshot.lastFeedingEnd, snapshot.nowWallMs)
            views.setTextViewText(R.id.tvDetail, snapshot.lastFeeding?.let { feedingDetail(text, it) }.orEmpty())
            QuickEntry.OPEN_FEEDING
        }
        views.setOnClickPendingIntent(android.R.id.background,
            OutsideEntry.pendingIntent(context, open, baby.babyId, baby.stableId))
        return views
    }

    // ==================== 中号 ====================

    /** 中号：距上次喂奶、醒着多久（睡着时走秒）、距上次换尿布三栏，加「喂奶」「睡觉 / 醒了」「尿布」三个按钮。 */
    private fun mediumViews(context: Context, text: Context, snapshot: OutsideSnapshot): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_medium)
        val baby = snapshot.baby
        if (baby == null) {
            showEmpty(views, text)
            views.setOnClickPendingIntent(android.R.id.background, OutsideEntry.pendingIntent(context, QuickEntry.OPEN_HOME))
            return views
        }
        views.setViewVisibility(R.id.widgetContent, View.VISIBLE)
        views.setViewVisibility(R.id.tvEmpty, View.GONE)
        views.setTextViewText(R.id.tvHeader, named(text, snapshot, text.getString(R.string.widget_since)))
        views.setOnClickPendingIntent(R.id.metricsRow,
            OutsideEntry.pendingIntent(context, QuickEntry.OPEN_HOME, baby.babyId, baby.stableId))

        // 喂奶栏：计时中显示这次的时长，否则距上次喂奶
        val feeding = snapshot.feeding
        if (feeding != null) {
            bindTimer(views, R.id.tvFeedingValue, R.id.chFeedingValue, feeding, text)
            views.setTextViewText(R.id.tvFeedingLabel, text.getString(
                if (feeding.isRunning) R.string.dashboard_state_feeding else stateWord(feeding)))
        } else {
            bindSince(views, R.id.tvFeedingValue, R.id.chFeedingValue, text, snapshot.lastFeedingEnd, snapshot.nowWallMs)
            views.setTextViewText(R.id.tvFeedingLabel, text.getString(CommonR.string.category_feeding_name))
        }

        // 睡眠栏：睡着时走秒，醒着时显示醒了多久（一天内有睡醒记录才算）
        val sleep = snapshot.sleep
        if (sleep != null) {
            bindTimer(views, R.id.tvSleepValue, R.id.chSleepValue, sleep, text)
            views.setTextViewText(R.id.tvSleepLabel, text.getString(
                if (sleep.isRunning) R.string.dashboard_state_asleep else stateWord(sleep)))
        } else {
            val wokeAt = snapshot.lastSleepEnd?.takeIf { snapshot.nowWallMs - it in 0 until STALE_WAKE_MS }
            bindSince(views, R.id.tvSleepValue, R.id.chSleepValue, text, wokeAt, snapshot.nowWallMs)
            views.setTextViewText(R.id.tvSleepLabel, text.getString(R.string.dashboard_state_awake))
        }

        bindSince(views, R.id.tvDiaperValue, null, text, snapshot.lastDiaperTime, snapshot.nowWallMs)
        views.setTextViewText(R.id.tvDiaperLabel, text.getString(R.string.widget_since_diaper))

        // 按钮：「喂奶」「尿布」要在 App 里选（哪一侧、哪种尿布），直接打开页面；「睡觉 / 醒了」后台写库
        views.setTextViewText(R.id.tvFeedingAction, text.getString(CommonR.string.category_feeding_name))
        views.setOnClickPendingIntent(R.id.btnFeeding,
            OutsideEntry.pendingIntent(context, QuickEntry.START_FEEDING, baby.babyId, baby.stableId))
        views.setTextViewText(R.id.tvDiaperAction, text.getString(CommonR.string.event_category_diaper))
        views.setOnClickPendingIntent(R.id.btnDiaper,
            OutsideEntry.pendingIntent(context, QuickEntry.RECORD_DIAPER, baby.babyId, baby.stableId))
        bindSleepButton(context, text, views, baby.babyId, baby.stableId, sleep)
        return views
    }

    /** 没在睡「睡觉」，睡着或夜醒「醒了」（后台结束并保存），待保存 / 待核对「去保存」「去核对」（打开睡眠页）。 */
    private fun bindSleepButton(context: Context, text: Context, views: RemoteViews, babyId: Int, stableId: String,
        sleep: TimerNotificationPolicy.Model?) {
        val (label, intent) = when {
            sleep == null -> text.getString(R.string.widget_action_sleep) to
                WidgetActionReceiver.pendingIntent(context, TimerActionRequest(TimerActionRequest.Command.START_SLEEP,
                    babyId, TimerRecordKind.SLEEP))
            sleep.needsPage -> text.getString(if (sleep.phase == TimerNotificationPolicy.Phase.PENDING_SAVE)
                CommonR.string.timer_action_go_save else CommonR.string.timer_action_go_review) to
                OutsideEntry.pendingIntent(context, QuickEntry.OPEN_SLEEP, babyId, stableId)
            else -> text.getString(CommonR.string.timer_action_wake) to
                WidgetActionReceiver.pendingIntent(context, TimerActionRequest(TimerActionRequest.Command.END,
                    babyId, TimerRecordKind.SLEEP, sessionId = sleep.sessionId))
        }
        views.setTextViewText(R.id.tvSleepAction, label)
        views.setOnClickPendingIntent(R.id.btnSleep, intent)
    }

    // ==================== 共用 ====================

    private fun showEmpty(views: RemoteViews, text: Context) {
        views.setViewVisibility(R.id.widgetContent, View.GONE)
        views.setViewVisibility(R.id.tvEmpty, View.VISIBLE)
        views.setTextViewText(R.id.tvEmpty, text.getString(R.string.widget_no_baby))
    }

    /** 运行中交给系统走秒；暂停、待保存、待核对显示静止的时长，格式与走秒一致（「08:20」），暂停前后不换格式。 */
    private fun bindTimer(views: RemoteViews, textId: Int, chronometerId: Int, timer: TimerNotificationPolicy.Model,
        text: Context) {
        if (timer.isRunning) {
            views.setViewVisibility(textId, View.GONE)
            views.setViewVisibility(chronometerId, View.VISIBLE)
            views.setChronometer(chronometerId, SystemClock.elapsedRealtime() - timer.elapsedMs, null, true)
        } else {
            views.setChronometer(chronometerId, SystemClock.elapsedRealtime(), null, false)
            views.setViewVisibility(chronometerId, View.GONE)
            views.setViewVisibility(textId, View.VISIBLE)
            views.setTextViewText(textId, DurationFormatUtils.formatTimerClock(timer.elapsedMs))
        }
    }

    /** 「2小时15分」：写出时长单位，免得看成时刻；没有记录写「--」。 */
    private fun bindSince(views: RemoteViews, textId: Int, chronometerId: Int?, text: Context, since: Long?, now: Long) {
        chronometerId?.let {
            views.setChronometer(it, SystemClock.elapsedRealtime(), null, false)
            views.setViewVisibility(it, View.GONE)
        }
        views.setViewVisibility(textId, View.VISIBLE)
        views.setTextViewText(textId, since?.let { DurationText.compact(text, now - it) }
            ?: text.getString(CommonR.string.statistics_trend_placeholder))
    }

    /** 计时说明：运行中「20:40 入睡」「开始于 14:41 · 左侧」，其余写阶段「夜间醒了」「已暂停」「待保存」「待核对」。 */
    private fun timerDetail(text: Context, timer: TimerNotificationPolicy.Model): String {
        if (!timer.isRunning) return text.getString(stateWord(timer))
        val clock = RecordTimeText.clock(text, timer.startAt)
        if (timer.kind == TimerRecordKind.SLEEP) return text.getString(R.string.dashboard_fell_asleep_at_format, clock)
        val startedAt = text.getString(CommonR.string.timer_started_at_format, clock)
        val side = when (timer.part) {
            TimerPart.LEFT -> CommonR.string.left_side
            TimerPart.RIGHT -> CommonR.string.right_side
            else -> null
        } ?: return startedAt
        return text.getString(CommonR.string.dot_pair_format, startedAt, text.getString(side))
    }

    private fun stateWord(timer: TimerNotificationPolicy.Model): Int = when (timer.phase) {
        TimerNotificationPolicy.Phase.PAUSED ->
            if (timer.kind == TimerRecordKind.SLEEP) CommonR.string.timer_sleep_awake else CommonR.string.timer_state_paused
        TimerNotificationPolicy.Phase.PENDING_SAVE -> CommonR.string.timer_state_pending_save
        TimerNotificationPolicy.Phase.TOO_LONG, TimerNotificationPolicy.Phase.NEEDS_REVIEW -> CommonR.string.timer_state_needs_review
        TimerNotificationPolicy.Phase.RUNNING, TimerNotificationPolicy.Phase.RUNNING_AFTER_REBOOT -> CommonR.string.timer_state_running
    }

    /** 上次喂奶的说明「14:41 · 母乳 18分」「09:10 · 配方奶 120 ml」「12:00 · 辅食」：时刻是开始时间。 */
    private fun feedingDetail(text: Context, record: FeedingRecord): String {
        val type = FeedingType.fromType(record.feedingType)
        val name = text.getString(type.displayNameResId)
        val amount = record.feedingAmount
        val extra = when {
            amount != null && amount > 0 && (type == FeedingType.FORMULA || type == FeedingType.MIXED) ->
                RecordLabels.feedingAmount(text, amount)
            // 不到 1 分钟写秒数，不写「0分」
            record.feedingDuration in 1L until 60_000L -> DurationText.precise(text, record.feedingDuration)
            record.feedingDuration > 0L -> DurationText.compact(text, record.feedingDuration)
            else -> null
        }
        val what = extra?.let { text.getString(CommonR.string.record_label_detail_format, name, it) } ?: name
        return text.getString(CommonR.string.dot_pair_format, RecordTimeText.clock(text, record.feedingStart), what)
    }

    /** 打开「通知和小组件显示名字」后在第一行前加名字：「Momo · 距上次喂奶」。 */
    private fun named(text: Context, snapshot: OutsideSnapshot, label: String): String =
        snapshot.namePrefix?.let { text.getString(CommonR.string.dot_pair_format, it, label) } ?: label
}

/** 两种尺寸共用的 Provider：只提交后台任务（AGENTS.md：BroadcastReceiver 只提交 WorkManager 任务），按 Room 重画。 */
abstract class StatusWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        OutsideWidgets.requestRender(context.applicationContext)
    }

    override fun onEnabled(context: Context) {
        OutsideWidgets.schedulePeriodic(context.applicationContext)
        OutsideWidgets.requestRender(context.applicationContext)
    }

    override fun onDisabled(context: Context) {
        OutsideWidgets.cancelPeriodicIfUnused(context.applicationContext)
    }
}

/** 小号桌面小组件（2×2） */
class SmallStatusWidget : StatusWidgetProvider()

/** 中号桌面小组件（4×2） */
class MediumStatusWidget : StatusWidgetProvider()

/** 小组件重画任务：系统更新、开机、周期刷新时按 Room 重画小组件和磁贴。 */
class WidgetRefreshWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        try {
            OutsideSurfaces.renderNow(applicationContext)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            FailureLog.warning(FailureLog.OUTSIDE_SURFACE) { "widget ${failure.javaClass.simpleName}" }
        }
        return Result.success()
    }
}

/**
 * 小组件上只写库的按钮（「睡觉」「醒了」）：先把按钮换成「处理中」，再交给计时通知同一条加急任务链，
 * 写库规则与首页、通知共用 [com.zero.babycare.home.record.QuickTimerCommands]。
 */
class WidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val request = TimerActionRequest.from(intent) ?: return
        val appContext = context.applicationContext
        OutsideWidgets.markWorking(appContext)
        TimerNotifications.enqueue(appContext, request)
    }

    internal companion object {
        const val ACTION = "com.zero.babycare.action.WIDGET_TIMER"

        fun pendingIntent(context: Context, request: TimerActionRequest): PendingIntent {
            val intent = Intent(context, WidgetActionReceiver::class.java).apply {
                action = ACTION
                // 按下后尽快送达：小组件在桌面上，App 多半在后台
                addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                // extras 不参与 PendingIntent 身份匹配；URI 区分命令、宝宝和会话
                data = Uri.Builder().scheme("babycare").authority("widget").appendPath(request.command.name)
                    .appendPath(request.babyId.toString()).appendPath(request.sessionId ?: "-").build()
                request.writeTo(this)
            }
            return PendingIntent.getBroadcast(context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }
}
