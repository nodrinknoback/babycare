package com.zero.babycare.reminder

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.zero.common.mmkv.MMKVStore
import com.zero.common.util.FailureLog
import kotlinx.coroutines.CancellationException
import java.util.concurrent.TimeUnit

/**
 * 提醒通知上的「30分钟后再提醒」：收起这条提醒，30 分钟后按最新记录再判断一次要不要提醒。
 *
 * 收起通知只是一次系统调用、不读库，在广播里直接做（不然要等 30 分钟后的任务才消失）；
 * 判断和重发都在 [ReminderSnoozeWorker] 里，任务带 [ReminderScheduler.TAG_REMINDER]，关掉提醒时一起取消。
 */
class ReminderActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_SNOOZE) return
        val babyId = intent.getIntExtra(EXTRA_BABY_ID, -1)
        val type = intent.getStringExtra(EXTRA_TYPE)?.let { runCatching { ReminderType.valueOf(it) }.getOrNull() }
        if (babyId <= 0 || type == null) return
        val appContext = context.applicationContext
        ReminderNotifier.clearForBaby(appContext, babyId, type)
        // 记下这次提醒依据的记录：30 分钟后若已有新记录（喂过、睡过），就不再提醒
        val source = MMKVStore.getLong(ReminderPolicy.notifiedSourceKey(type, babyId), 0L)
        val work = OneTimeWorkRequestBuilder<ReminderSnoozeWorker>()
            .setInitialDelay(SNOOZE_MINUTES, TimeUnit.MINUTES)
            .setInputData(Data.Builder()
                .putInt(ReminderScheduler.KEY_BABY_ID, babyId)
                .putString(ReminderScheduler.KEY_REMINDER_TYPE, type.name)
                .putLong(KEY_SOURCE, source)
                .build())
            .addTag(ReminderScheduler.TAG_REMINDER)
            .build()
        WorkManager.getInstance(appContext)
            .enqueueUniqueWork(snoozeWorkName(babyId, type), ExistingWorkPolicy.REPLACE, work)
    }

    internal companion object {
        const val ACTION_SNOOZE = "com.zero.babycare.action.REMINDER_SNOOZE"
        private const val EXTRA_BABY_ID = "snooze_baby_id"
        private const val EXTRA_TYPE = "snooze_type"
        const val KEY_SOURCE = "snooze_source"
        const val SNOOZE_MINUTES = 30L

        fun snoozeIntent(context: Context, babyId: Int, type: ReminderType): PendingIntent {
            val intent = Intent(context, ReminderActionReceiver::class.java).apply {
                action = ACTION_SNOOZE
                // extras 不参与 PendingIntent 身份匹配；URI 让每个宝宝、每种提醒各占一个
                data = Uri.Builder().scheme("babycare").authority("reminder-snooze")
                    .appendPath(babyId.toString()).appendPath(type.name).build()
                putExtra(EXTRA_BABY_ID, babyId)
                putExtra(EXTRA_TYPE, type.name)
            }
            return PendingIntent.getBroadcast(context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        private fun snoozeWorkName(babyId: Int, type: ReminderType) =
            "babycare_reminder_snooze_${babyId}_${type.name.lowercase()}"
    }
}

/** 稍后提醒到点：开关、权限、宝宝、进行中的计时和「期间有没有新记录」都复核过才重发。 */
class ReminderSnoozeWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val babyId = inputData.getInt(ReminderScheduler.KEY_BABY_ID, -1)
        val type = inputData.getString(ReminderScheduler.KEY_REMINDER_TYPE)
            ?.let { runCatching { ReminderType.valueOf(it) }.getOrNull() } ?: return Result.failure()
        if (babyId <= 0) return Result.failure()
        val source = inputData.getLong(ReminderActionReceiver.KEY_SOURCE, 0L)
        return try {
            ReminderNotifier.notifySnoozed(applicationContext, babyId, type, source)
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            FailureLog.warning(FailureLog.REMINDER_ACTION) { "snooze ${failure.javaClass.simpleName}" }
            Result.success()
        }
    }
}
