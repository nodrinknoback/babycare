package com.zero.babycare.outside

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.text.format.DateFormat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.zero.babycare.MainActivity
import com.zero.babycare.R as AppR
import com.zero.babycare.home.record.event.EventSubtype
import com.zero.babycare.outside.TimerNotificationPolicy.Action
import com.zero.babycare.outside.TimerNotificationPolicy.Model
import com.zero.babycare.outside.TimerNotificationPolicy.Phase
import com.zero.babydata.domain.TimerPart
import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.entity.BabyInfo
import com.zero.common.R as CommonR
import com.zero.common.util.DurationFormatUtils
import com.zero.common.util.DurationText
import com.zero.common.util.LanguageManager
import java.util.Date

/**
 * 把 [TimerNotificationPolicy.Model] 画成系统通知：一条计时一条常驻通知，按宝宝和计时槽位区分。
 *
 * - 标题只写「喂奶计时」这类文字；打开「通知和小组件显示名字」后才在前面加宝宝的完整名字，
 *   公开版本（锁屏隐藏敏感内容时显示）始终不带名字。
 * - 运行中交给系统 Chronometer 走秒，起点是扣除暂停后的虚拟起点；暂停、待保存时不走秒，正文写已计时长。
 * - 只写库的按钮发广播给 [TimerActionReceiver]；要打开页面的按钮直接用 Activity 的 PendingIntent。
 */
internal object TimerNotifier {
    const val CHANNEL_ID = "timer"
    /** 加急任务在 Android 12 以下以前台服务运行时，系统要求的临时通知 */
    const val WORKING_NOTIFICATION_ID = 7301

    const val EXTRA_BABY_ID = "timer_baby_id"
    const val EXTRA_BABY_STABLE_ID = "timer_baby_stable_id"
    const val EXTRA_KIND = "timer_kind"
    const val EXTRA_EVENT_TYPE = "timer_event_type"

    private const val TAG_PREFIX = "babycare_timer:"
    private const val NOTIFICATION_ID = 1

    fun tag(babyId: Int, kind: TimerRecordKind, eventType: Int?): String =
        "$TAG_PREFIX$babyId:${kind.name}:${eventType ?: 0}"

    /** 通知总开关、Android 13 起的通知权限和计时渠道都放行时才发；任一被关就不发，也不提示「在通知栏显示」。 */
    fun canPost(context: Context): Boolean {
        val compat = NotificationManagerCompat.from(context)
        if (!compat.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = compat.getNotificationChannel(CHANNEL_ID)
            if (channel?.importance == NotificationManager.IMPORTANCE_NONE) return false
        }
        return true
    }

    /** 渠道名称跟随应用语言，每次同步都重建一遍（重要性等用户改过的设置系统不会覆盖）。 */
    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val localized = LanguageManager.localizedContext(context)
        // 默认重要性：排在通知栏上方、默认锁屏可见（「锁屏实时计时」）；响铃和振动由每条通知的 setSilent 关掉。
        // 重要性不能是最低，否则 Android 16 起不能升级为 Live Updates。
        val channel = NotificationChannel(CHANNEL_ID, localized.getString(CommonR.string.timer_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = localized.getString(CommonR.string.timer_channel_description)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            setShowBadge(false)
        }
        NotificationManagerCompat.from(context).createNotificationChannel(channel)
    }

    /** 发出或更新一条计时通知；系统状态竞态导致失败时返回 false，由下次同步重试。 */
    @SuppressLint("MissingPermission")
    fun post(context: Context, model: Model, baby: BabyInfo?, showName: Boolean): Boolean {
        val localized = LanguageManager.localizedContext(context)
        val title = title(localized, model)
        val body = body(localized, model)
        val name = baby?.name?.trim().orEmpty()
        val namedTitle = if (showName && name.isNotEmpty()) {
            localized.getString(CommonR.string.dot_pair_format, name, title)
        } else title
        val publicVersion = builder(context, localized, model, baby, title, body).build()
        val notification = builder(context, localized, model, baby, namedTitle, body)
            .setPublicVersion(publicVersion)
            .build()
        return runCatching {
            NotificationManagerCompat.from(context).notify(tag(model.babyId, model.kind, model.eventType), NOTIFICATION_ID, notification)
            true
        }.getOrDefault(false)
    }

    /** 撤掉不在 [keep] 里的计时通知：会话结束、被放弃、宝宝被删或设置关掉后都走这里。 */
    fun cancelExcept(context: Context, keep: Set<String>) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val active = runCatching { manager.activeNotifications.toList() }.getOrDefault(emptyList())
        active.filter { it.id == NOTIFICATION_ID && it.tag?.startsWith(TAG_PREFIX) == true && it.tag !in keep }
            .forEach { manager.cancel(it.tag, it.id) }
    }

    /** Android 12 以下加急任务以前台服务运行时显示的临时通知，任务结束系统自动撤掉。 */
    fun workingNotification(context: Context): Notification {
        ensureChannel(context)
        val localized = LanguageManager.localizedContext(context)
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(CommonR.drawable.ic_stat_babycare)
            .setContentTitle(localized.getString(CommonR.string.timer_notification_updating))
            .setSilent(true)
            .setOngoing(true)
            .build()
    }

    private fun builder(
        context: Context,
        localized: Context,
        model: Model,
        baby: BabyInfo?,
        title: String,
        body: String
    ): NotificationCompat.Builder {
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            // 通知小图标由 SystemUI 在 App 主题外加载：用纯白单色的 ic_stat_*，活动计时复用品牌图标。
            .setSmallIcon(when (model.kind) {
                TimerRecordKind.FEEDING -> CommonR.drawable.ic_stat_feeding
                TimerRecordKind.SLEEP -> CommonR.drawable.ic_stat_sleep
                TimerRecordKind.EVENT -> CommonR.drawable.ic_stat_babycare
            })
            .setContentTitle(title)
            .setContentText(body)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openPage(context, model, baby, "open"))
            // Android 14 起常驻通知也能被划掉：记下这个会话，不自动重发，首页提供「在通知栏显示」。
            .setDeleteIntent(broadcast(context, model, TimerActionRequest.Command.DISMISSED))
            // Android 16 QPR2 起升级为 Live Updates，计时出现在锁屏和状态栏；更低版本或用户、厂商不允许时系统忽略，
            // 仍是普通常驻通知。资格要求：常驻、有标题、标准样式、不着色、不用自定义视图、渠道重要性不是最低。
            .setRequestPromotedOngoing(true)
        val base = model.chronometerBase
        if (base != null) {
            // 运行中不设 shortCriticalText：一旦设置，状态栏 chip 就一直显示这段静态文字，不再走秒。
            builder.setShowWhen(true).setUsesChronometer(true).setWhen(base)
        } else {
            builder.setShowWhen(false).setUsesChronometer(false)
                .setShortCriticalText(localized.getString(stateLabel(model)))
        }
        model.actions.forEach { action ->
            val intent = if (action.opensApp) openPage(context, model, baby, action.name)
                else broadcast(context, model, command(action))
            builder.addAction(NotificationCompat.Action.Builder(0, localized.getString(label(action)), intent)
                // 只写库的按钮希望半夜不解锁就能按；这只是请求，系统和厂商仍可能要求解锁。
                .setAuthenticationRequired(action.opensApp)
                .build())
        }
        return builder
    }

    private fun title(context: Context, model: Model): String {
        val name = when (model.kind) {
            TimerRecordKind.FEEDING -> context.getString(CommonR.string.category_feeding_name)
            TimerRecordKind.SLEEP -> context.getString(CommonR.string.sleeping)
            TimerRecordKind.EVENT -> model.eventType?.let(EventSubtype::fromType)?.let { context.getString(it.nameResId) }
                ?: context.getString(CommonR.string.event_category_activity)
        }
        return context.getString(CommonR.string.timer_bar_format, name)
    }

    /** 正文与计时页一致：运行中写侧别和开始时间；暂停、待保存写状态和已计时长（同计时环的 08:20 格式）。 */
    private fun body(context: Context, model: Model): String {
        val startedAt = context.getString(CommonR.string.timer_started_at_format,
            DateFormat.getTimeFormat(context).format(Date(model.startAt)))
        val total = DurationFormatUtils.formatTimerClock(model.elapsedMs)
        return when (model.phase) {
            Phase.RUNNING -> when (model.part) {
                TimerPart.LEFT -> dotPair(context, context.getString(CommonR.string.left_side), startedAt)
                TimerPart.RIGHT -> dotPair(context, context.getString(CommonR.string.right_side), startedAt)
                else -> startedAt
            }
            Phase.RUNNING_AFTER_REBOOT -> context.getString(CommonR.string.timer_notification_rebooted)
            // 睡眠暂停就是夜里醒着，和睡眠页计时环的状态词一致。
            Phase.PAUSED -> dotPair(context, context.getString(if (model.kind == TimerRecordKind.SLEEP)
                AppR.string.dashboard_state_awake else CommonR.string.timer_state_paused), total)
            Phase.PENDING_SAVE -> dotPair(context, context.getString(CommonR.string.timer_state_pending_save), total)
            Phase.TOO_LONG -> context.getString(CommonR.string.timer_long_check_format,
                DurationText.compact(context, model.elapsedMs))
            Phase.NEEDS_REVIEW -> context.getString(CommonR.string.timer_notification_needs_review)
        }
    }

    /** 不走秒时状态栏 chip 上的状态词，和正文开头一致；新建的通知每次从空 Builder 起，恢复走秒时自然回到 null。 */
    private fun stateLabel(model: Model): Int = when (model.phase) {
        Phase.PAUSED -> if (model.kind == TimerRecordKind.SLEEP) AppR.string.dashboard_state_awake
            else CommonR.string.timer_state_paused
        Phase.PENDING_SAVE -> CommonR.string.timer_state_pending_save
        Phase.TOO_LONG, Phase.NEEDS_REVIEW -> CommonR.string.timer_state_needs_review
        Phase.RUNNING, Phase.RUNNING_AFTER_REBOOT -> CommonR.string.timer_state_running
    }

    private fun label(action: Action): Int = when (action) {
        Action.PAUSE -> CommonR.string.timer_pause
        Action.RESUME -> CommonR.string.timer_resume
        Action.SWITCH_SIDE -> CommonR.string.timer_switch_side
        Action.END -> CommonR.string.timer_action_end
        Action.NIGHT_WAKE -> CommonR.string.timer_sleep_awake
        Action.SLEEP_AGAIN -> CommonR.string.timer_sleep_again
        Action.WAKE -> CommonR.string.timer_action_wake
        Action.GO_SAVE -> CommonR.string.timer_action_go_save
        Action.GO_REVIEW -> CommonR.string.timer_action_go_review
    }

    private fun command(action: Action): TimerActionRequest.Command = when (action) {
        Action.PAUSE, Action.NIGHT_WAKE -> TimerActionRequest.Command.PAUSE
        Action.RESUME, Action.SLEEP_AGAIN -> TimerActionRequest.Command.RESUME
        Action.SWITCH_SIDE -> TimerActionRequest.Command.SWITCH_SIDE
        Action.END, Action.WAKE -> TimerActionRequest.Command.END
        Action.GO_SAVE, Action.GO_REVIEW -> error("打开页面的按钮不走广播")
    }

    private fun dotPair(context: Context, first: String, second: String): String =
        context.getString(CommonR.string.dot_pair_format, first, second)

    /** Intent 的 extras 不参与 PendingIntent 身份匹配；URI 让每条通知、每个按钮各占一个 PendingIntent。 */
    private fun uri(model: Model, segment: String): Uri = Uri.Builder().scheme("babycare").authority("timer")
        .appendPath(model.babyId.toString()).appendPath(model.kind.name)
        .appendPath((model.eventType ?: 0).toString()).appendPath(segment).build()

    private fun openPage(context: Context, model: Model, baby: BabyInfo?, segment: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            data = uri(model, segment)
            putExtra(EXTRA_BABY_ID, model.babyId)
            putExtra(EXTRA_KIND, model.kind.name)
            model.eventType?.let { putExtra(EXTRA_EVENT_TYPE, it) }
            baby?.stableId?.let { putExtra(EXTRA_BABY_STABLE_ID, it) }
        }
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun broadcast(context: Context, model: Model, command: TimerActionRequest.Command): PendingIntent {
        val request = TimerActionRequest(command, model.babyId, model.kind, model.eventType, model.sessionId)
        val intent = Intent(context, TimerActionReceiver::class.java).apply {
            action = TimerActionReceiver.ACTION
            data = uri(model, command.name)
            // 按下按钮后尽快送达，免得通知上的状态迟迟不变。
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            request.writeTo(this)
        }
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }
}
