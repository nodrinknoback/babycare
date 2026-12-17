package com.zero.babycare.outside

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Data
import com.zero.babydata.domain.TimerRecordKind

/**
 * 计时通知上的一次操作：写库的按钮（暂停、继续、换侧、结束）、通知被划掉，以及开机、改时间后的补发。
 * [sessionId] 标明按钮属于哪次计时，会话已经结束时不会动到之后新开的计时。
 */
internal data class TimerActionRequest(
    val command: Command,
    val babyId: Int = 0,
    val kind: TimerRecordKind? = null,
    val eventType: Int? = null,
    val sessionId: String? = null
) {
    enum class Command { PAUSE, RESUME, SWITCH_SIDE, END, DISMISSED, SYNC }

    /** 按钮和划掉走加急任务，尽快生效（划掉要在下次重画前记下，否则会被重新发出）；补发不赶时间。 */
    val expedited: Boolean get() = command != Command.SYNC

    fun writeTo(intent: Intent) {
        intent.putExtra(KEY_COMMAND, command.name)
        intent.putExtra(KEY_BABY_ID, babyId)
        kind?.let { intent.putExtra(KEY_KIND, it.name) }
        eventType?.let { intent.putExtra(KEY_EVENT_TYPE, it) }
        sessionId?.let { intent.putExtra(KEY_SESSION_ID, it) }
    }

    fun toData(): Data = Data.Builder()
        .putString(KEY_COMMAND, command.name)
        .putInt(KEY_BABY_ID, babyId)
        .putString(KEY_KIND, kind?.name)
        .putInt(KEY_EVENT_TYPE, eventType ?: NO_EVENT_TYPE)
        .putString(KEY_SESSION_ID, sessionId)
        .build()

    companion object {
        private const val KEY_COMMAND = "timer_command"
        private const val KEY_BABY_ID = "timer_baby_id"
        private const val KEY_KIND = "timer_kind"
        private const val KEY_EVENT_TYPE = "timer_event_type"
        private const val KEY_SESSION_ID = "timer_session_id"
        private const val NO_EVENT_TYPE = -1

        /** 广播里的参数不可信：缺字段或取值不合法时整条丢弃，不猜测要操作哪次计时。 */
        fun from(intent: Intent): TimerActionRequest? = parse(
            command = intent.getStringExtra(KEY_COMMAND),
            babyId = intent.getIntExtra(KEY_BABY_ID, 0),
            kind = intent.getStringExtra(KEY_KIND),
            eventType = intent.getIntExtra(KEY_EVENT_TYPE, NO_EVENT_TYPE),
            sessionId = intent.getStringExtra(KEY_SESSION_ID)
        )

        fun from(data: Data): TimerActionRequest? = parse(
            command = data.getString(KEY_COMMAND),
            babyId = data.getInt(KEY_BABY_ID, 0),
            kind = data.getString(KEY_KIND),
            eventType = data.getInt(KEY_EVENT_TYPE, NO_EVENT_TYPE),
            sessionId = data.getString(KEY_SESSION_ID)
        )

        private fun parse(command: String?, babyId: Int, kind: String?, eventType: Int, sessionId: String?): TimerActionRequest? {
            val parsedCommand = command?.let { runCatching { Command.valueOf(it) }.getOrNull() } ?: return null
            if (parsedCommand == Command.SYNC) return TimerActionRequest(Command.SYNC)
            val parsedKind = kind?.let { runCatching { TimerRecordKind.valueOf(it) }.getOrNull() } ?: return null
            val type = eventType.takeIf { it != NO_EVENT_TYPE }
            if (babyId <= 0 || sessionId.isNullOrEmpty()) return null
            if (parsedKind == TimerRecordKind.EVENT && type == null) return null
            return TimerActionRequest(parsedCommand, babyId, parsedKind, type, sessionId)
        }
    }
}

/** 计时通知按钮和划掉通知的广播：只提交 WorkManager 任务，写库和重画通知都在任务里做。 */
class TimerActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val request = TimerActionRequest.from(intent) ?: return
        TimerNotifications.enqueue(context.applicationContext, request)
    }

    companion object {
        const val ACTION = "com.zero.babycare.action.TIMER_NOTIFICATION"
    }
}

/**
 * 开机和 App 更新后补发计时通知（通知不跨重启，更新安装也会被系统清掉）。
 * 只提交 WorkManager 任务：任务按 Room 补发，不改库、不替家长暂停，重启后运行中的计时按墙钟接着走秒。
 */
class TimerBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                TimerNotifications.enqueue(context.applicationContext, TimerActionRequest(TimerActionRequest.Command.SYNC))
        }
    }
}
