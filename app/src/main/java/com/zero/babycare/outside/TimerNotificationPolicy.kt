package com.zero.babycare.outside

import com.zero.babycare.home.record.QuickTimerCommands
import com.zero.babydata.domain.TimerCalculations
import com.zero.babydata.domain.TimerPart
import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.domain.TimerRecordSnapshot
import com.zero.babydata.domain.TimerStatus
import com.zero.common.util.TimerClockSnapshot

/**
 * 计时通知该显示什么：只按 Room 里的计时快照决定阶段和按钮，不读系统、不碰界面。
 *
 * 规则与计时页、首页状态卡一致：
 * - 带待核对标记：只给「去核对」，打开 App 核对，不在后台静默处理。
 * - 待保存：喂奶累计超过 2 小时多半是忘了结束，给「去核对」；其他给「去保存」。
 * - 手机重启后仍在运行：时长按墙钟接着算，只给「结束 / 醒了」；暂停、换侧、夜醒一按就要核对，先不给。
 * - 运行中：分左右侧的母乳「暂停 / 换侧 / 结束」，睡眠「夜间醒了 / 醒了」，其余「暂停 / 结束」。
 * - 暂停中：睡眠「再次入睡 / 醒了」，其余「继续 / 结束」。
 */
internal object TimerNotificationPolicy {

    enum class Phase { RUNNING, RUNNING_AFTER_REBOOT, PAUSED, PENDING_SAVE, TOO_LONG, NEEDS_REVIEW }

    /** [opensApp] 的按钮直接打开页面（Android 12 起通知跳板不能从广播里打开 Activity），其余只写库。 */
    enum class Action(val opensApp: Boolean = false) {
        PAUSE, RESUME, SWITCH_SIDE, END, NIGHT_WAKE, SLEEP_AGAIN, WAKE, GO_SAVE(true), GO_REVIEW(true)
    }

    data class Model(
        val babyId: Int,
        val kind: TimerRecordKind,
        /** 活动计时每种一个槽位，喂奶和睡眠为 null */
        val eventType: Int?,
        val sessionId: String,
        val phase: Phase,
        val elapsedMs: Long,
        val startAt: Long,
        val part: TimerPart,
        /** 走秒的虚拟起点：扣除暂停后的「现在 - 已计时长」，只在运行中给，交给系统 Chronometer */
        val chronometerBase: Long?,
        val actions: List<Action>
    )

    fun map(snapshot: TimerRecordSnapshot, now: TimerClockSnapshot): Model {
        val kind = snapshot.ref.kind
        val elapsed = TimerCalculations.totalDuration(snapshot.metadata, now)
        val anchor = snapshot.metadata.clockAnchor
        val phase = when {
            snapshot.metadata.requiresReview -> Phase.NEEDS_REVIEW
            snapshot.status == TimerStatus.STOPPED && kind == TimerRecordKind.FEEDING &&
                elapsed > QuickTimerCommands.MAX_QUICK_FEEDING_MS -> Phase.TOO_LONG
            snapshot.status == TimerStatus.STOPPED -> Phase.PENDING_SAVE
            snapshot.status == TimerStatus.PAUSED -> Phase.PAUSED
            // 重启后单调时钟断开，时长按墙钟差接着算（TimerClockSnapshot.elapsedSince），不替家长暂停。
            anchor != null && !now.sharesMonotonicClock(anchor) -> Phase.RUNNING_AFTER_REBOOT
            else -> Phase.RUNNING
        }
        val running = phase == Phase.RUNNING || phase == Phase.RUNNING_AFTER_REBOOT
        return Model(
            babyId = snapshot.ref.babyId,
            kind = kind,
            eventType = snapshot.event?.type?.takeIf { kind == TimerRecordKind.EVENT },
            sessionId = snapshot.ref.sessionId,
            phase = phase,
            elapsedMs = elapsed,
            startAt = snapshot.startAt,
            part = snapshot.part,
            chronometerBase = if (running) now.wallTimeMs - elapsed else null,
            actions = actions(kind, phase, snapshot.part)
        )
    }

    private fun actions(kind: TimerRecordKind, phase: Phase, part: TimerPart): List<Action> = when (phase) {
        Phase.NEEDS_REVIEW, Phase.TOO_LONG -> listOf(Action.GO_REVIEW)
        Phase.PENDING_SAVE -> listOf(Action.GO_SAVE)
        Phase.RUNNING_AFTER_REBOOT -> listOf(if (kind == TimerRecordKind.SLEEP) Action.WAKE else Action.END)
        Phase.PAUSED -> if (kind == TimerRecordKind.SLEEP) listOf(Action.SLEEP_AGAIN, Action.WAKE)
            else listOf(Action.RESUME, Action.END)
        Phase.RUNNING -> when {
            kind == TimerRecordKind.SLEEP -> listOf(Action.NIGHT_WAKE, Action.WAKE)
            kind == TimerRecordKind.FEEDING && (part == TimerPart.LEFT || part == TimerPart.RIGHT) ->
                listOf(Action.PAUSE, Action.SWITCH_SIDE, Action.END)
            else -> listOf(Action.PAUSE, Action.END)
        }
    }
}
