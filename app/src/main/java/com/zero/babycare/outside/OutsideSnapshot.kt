package com.zero.babycare.outside

import android.content.Context
import com.zero.babydata.domain.BabyDataHelper
import com.zero.babydata.domain.RecordReferenceTime
import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.entity.BabyInfo
import com.zero.babydata.entity.EventType
import com.zero.babydata.entity.FeedingRecord
import com.zero.common.mmkv.MMKVKeys
import com.zero.common.mmkv.MMKVStore
import com.zero.common.util.OutsideDisplaySetting
import com.zero.common.util.TimerClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/**
 * 小组件和快速设置磁贴共用的一份快照：当前宝宝、上次喂奶 / 睡醒 / 换尿布的时间，以及喂奶、睡眠计时的阶段。
 *
 * 和计时通知一样只从 Room 读（计时阶段复用 [TimerNotificationPolicy]），各入口不自己缓存状态；
 * 作用于 App 里的当前宝宝，在 App 里切换宝宝后一起刷新。
 */
internal data class OutsideSnapshot(
    /** 没有宝宝时为 null，小组件显示「打开 BabyCare 添加宝宝」 */
    val baby: BabyInfo?,
    /** 设置里「通知和小组件显示名字」打开且名字不空时的名字，默认 null */
    val namePrefix: String?,
    val nowWallMs: Long,
    /** 最近一次已完成的喂养（含辅食，与首页「距上次喂奶」同一口径） */
    val lastFeeding: FeedingRecord?,
    val lastFeedingEnd: Long?,
    val lastSleepEnd: Long?,
    val lastDiaperTime: Long?,
    val feeding: TimerNotificationPolicy.Model?,
    val sleep: TimerNotificationPolicy.Model?
) {
    /** 状态卡同一顺序：运行中的计时优先，其次开始得晚的。 */
    val primaryTimer: TimerNotificationPolicy.Model?
        get() = listOfNotNull(feeding, sleep).maxWithOrNull(
            compareBy<TimerNotificationPolicy.Model> { it.isRunning }.thenBy { it.startAt })

    companion object {
        suspend fun load(context: Context): OutsideSnapshot = withContext(Dispatchers.IO) {
            TimerClock.ensureInitialized(context)
            val repository = BabyDataHelper.repository
            val baby = currentBaby(repository.getAllBabyInfo())
            val now = TimerClock.snapshot()
            if (baby == null) {
                return@withContext OutsideSnapshot(null, null, now.wallTimeMs, null, null, null, null, null, null)
            }
            val babyId = baby.babyId
            val timers = repository.timers.observeUnfinished(babyId).first()
            val lastFeeding = repository.getLastFeedingRecord(babyId)
            OutsideSnapshot(
                baby = baby,
                namePrefix = baby.name.trim().takeIf { it.isNotEmpty() && OutsideDisplaySetting.isShowNameEnabled() },
                nowWallMs = now.wallTimeMs,
                lastFeeding = lastFeeding,
                lastFeedingEnd = lastFeeding?.let(RecordReferenceTime::feeding)?.takeIf { it > 0L },
                lastSleepEnd = repository.getLastSleepRecord(babyId)?.let(RecordReferenceTime::sleep)?.takeIf { it > 0L },
                lastDiaperTime = repository.getLatestEventTimeInCategory(babyId, EventType.CATEGORY_DIAPER),
                feeding = timers.firstOrNull { it.ref.kind == TimerRecordKind.FEEDING }
                    ?.let { TimerNotificationPolicy.map(it, now) },
                sleep = timers.firstOrNull { it.ref.kind == TimerRecordKind.SLEEP }
                    ?.let { TimerNotificationPolicy.map(it, now) }
            )
        }

        /** 与 App 里的当前宝宝一致：MMKV 只存 ID，以 Room 为准；存的宝宝已不在就用第一个（与 App 的选择规则相同）。 */
        private fun currentBaby(babies: List<BabyInfo>): BabyInfo? {
            val storedId = MMKVStore.getInt(MMKVKeys.CURRENT_BABY_ID)
            return babies.firstOrNull { it.babyId == storedId } ?: babies.firstOrNull()
        }
    }
}

/** 运行中（含重启后按墙钟接着走）才交给系统走秒；暂停、待保存、待核对显示静止的时长。 */
internal val TimerNotificationPolicy.Model.isRunning: Boolean
    get() = phase == TimerNotificationPolicy.Phase.RUNNING || phase == TimerNotificationPolicy.Phase.RUNNING_AFTER_REBOOT

/** 待保存、待核对要在 App 里处理，App 外的按钮只负责打开页面。 */
internal val TimerNotificationPolicy.Model.needsPage: Boolean
    get() = phase == TimerNotificationPolicy.Phase.PENDING_SAVE || phase == TimerNotificationPolicy.Phase.TOO_LONG ||
        phase == TimerNotificationPolicy.Phase.NEEDS_REVIEW
