package com.zero.babycare.outside

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.zero.babycare.home.record.QuickTimerCommands
import com.zero.babydata.domain.TimerRecordKind
import com.zero.common.util.FailureLog
import com.zero.common.util.TimerClock
import kotlinx.coroutines.CancellationException

/**
 * 执行计时通知、小组件、磁贴上的操作，再按 Room 重画全部计时通知、小组件和磁贴。
 *
 * 写库规则和首页状态卡共用 [QuickTimerCommands]：喂奶超过 2 小时、跨了重启或待核对时只停在待保存，
 * 通知随后换成「去核对」，不在后台静默保存。按钮操作失败不重试，免得之后在家长没注意时改动计时。
 */
class TimerActionWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        // 进程可能刚被按钮拉起：先读好启动标识，否则同一次开机里的暂停会被误判成跨了重启。
        TimerClock.ensureInitialized(applicationContext)
        val request = TimerActionRequest.from(inputData) ?: return Result.failure()
        try {
            execute(request)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            FailureLog.warning(FailureLog.TIMER_NOTIFICATION) { "${request.command} ${failure.javaClass.simpleName}" }
        }
        TimerNotifications.syncNow(applicationContext)
        // 进程可能是被按钮拉起的、随后就被回收：等小组件和磁贴也画完再返回（开机、改时间的补发也顺带刷新走秒基准）
        OutsideSurfaces.renderNow(applicationContext)
        return Result.success()
    }

    /** Android 12 以下加急任务以前台服务运行，系统要求先给一条通知。 */
    override suspend fun getForegroundInfo(): ForegroundInfo =
        ForegroundInfo(TimerNotifier.WORKING_NOTIFICATION_ID, TimerNotifier.workingNotification(applicationContext))

    private suspend fun execute(request: TimerActionRequest) {
        val kind = request.kind
        val sessionId = request.sessionId
        when (request.command) {
            TimerActionRequest.Command.SYNC -> Unit
            TimerActionRequest.Command.DISMISSED ->
                TimerNotifications.markDismissed(request.babyId, requireNotNull(sessionId))
            TimerActionRequest.Command.PAUSE ->
                commands.pause(request.babyId, requireNotNull(kind), request.eventType, requireNotNull(sessionId))
            TimerActionRequest.Command.RESUME ->
                commands.resume(request.babyId, requireNotNull(kind), request.eventType, requireNotNull(sessionId))
            TimerActionRequest.Command.SWITCH_SIDE -> {
                if (kind == TimerRecordKind.FEEDING) commands.switchSide(request.babyId, requireNotNull(sessionId))
            }
            TimerActionRequest.Command.END ->
                commands.finish(request.babyId, requireNotNull(kind), request.eventType, sessionId)
            // 已经在睡时什么都不做（返回 NeedsPage）：后台不能打开页面，小组件随后按 Room 显示「醒了」
            TimerActionRequest.Command.START_SLEEP -> commands.startSleep(request.babyId)
        }
    }

    private companion object {
        val commands = QuickTimerCommands()
    }
}
