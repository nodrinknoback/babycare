package com.zero.babycare.outside

import android.annotation.SuppressLint
import android.app.Activity
import android.app.StatusBarManager
import android.content.ComponentName
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.content.ContextCompat
import com.zero.babycare.R
import com.zero.babycare.home.BabyRecordChangeBus
import com.zero.babycare.home.record.RecordTimeText
import com.zero.babydata.domain.BabyDataHelper
import com.zero.babydata.domain.TimerRecordKind
import com.zero.common.R as CommonR
import com.zero.common.mmkv.MMKVKeys
import com.zero.common.mmkv.MMKVStore
import com.zero.common.util.FailureLog
import com.zero.common.util.LanguageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch

/**
 * 快速设置磁贴「喂奶计时」：在计时时点按就后台结束（锁屏下也不用解锁），没在计时时按「开始喂奶」的分发规则打开 App；
 * 待保存、待核对时打开喂奶页。
 *
 * 磁贴没有内置走秒，只能在面板展开期间（onStartListening 到 onStopListening）由 App 主动刷新，
 * 所以副标题写开始时间「开始于 02:59」：面板开着时每分钟刷新一次，计时或记录有变化时立即刷新
 * （普通磁贴收不到 requestListeningState，面板开着时靠自己监听 Room 和记录变更）。
 */
class FeedingTileService : TileService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var ticker: Job? = null
    /** 最近一次读到的快照，点按时按它决定做什么 */
    private var snapshot: OutsideSnapshot? = null

    override fun onStartListening() {
        super.onStartListening()
        ticker?.cancel()
        ticker = scope.launch {
            merge(
                flow { while (true) { emit(Unit); delay(TICK_MS) } },
                BabyDataHelper.repository.timers.observeAllUnfinished().map { },
                BabyRecordChangeBus.changes.map { }
            ).collectLatest { refreshTile() }
        }
    }

    override fun onStopListening() {
        ticker?.cancel()
        ticker = null
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        scope.launch {
            val current = snapshot ?: loadSafely() ?: return@launch
            val baby = current.baby
            val feeding = current.feeding
            when {
                baby == null -> openApp(QuickEntry.OPEN_HOME, null, null)
                // 计时中（含暂停）：后台结束并保存，规则与首页、通知共用；超过 2 小时等情况会停在待核对，不静默保存
                feeding != null && !feeding.needsPage -> {
                    TimerNotifications.enqueue(applicationContext, TimerActionRequest(TimerActionRequest.Command.END,
                        baby.babyId, TimerRecordKind.FEEDING, sessionId = feeding.sessionId))
                    showWorking()
                }
                feeding != null -> openApp(QuickEntry.OPEN_FEEDING, baby.babyId, baby.stableId)
                else -> openApp(QuickEntry.START_FEEDING, baby.babyId, baby.stableId)
            }
        }
    }

    private suspend fun refreshTile() {
        val loaded = loadSafely() ?: return
        snapshot = loaded
        val tile = qsTile ?: return
        val text = LanguageManager.localizedContext(this)
        val feeding = loaded.feeding
        tile.label = text.getString(R.string.tile_feeding_label)
        tile.icon = Icon.createWithResource(this, CommonR.drawable.ic_qs_babycare)
        tile.state = if (feeding != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        val subtitle = when {
            loaded.baby == null -> null
            feeding == null -> loaded.lastFeedingEnd?.let {
                text.getString(CommonR.string.last_value_format, RecordTimeText.clock(text, it))
            }
            feeding.isRunning -> text.getString(CommonR.string.timer_started_at_format, RecordTimeText.clock(text, feeding.startAt))
            else -> text.getString(stateWord(feeding))
        }
        val named = subtitle?.let { value ->
            loaded.namePrefix?.let { text.getString(CommonR.string.dot_pair_format, it, value) } ?: value
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = named
        tile.contentDescription = listOfNotNull(tile.label, named).joinToString(" · ")
        tile.updateTile()
    }

    private fun showWorking() {
        val tile = qsTile ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = LanguageManager.localizedContext(this).getString(R.string.widget_working)
        }
        tile.updateTile()
    }

    /** 打开 App：锁屏时先解锁；Android 14 起只能用 PendingIntent 版的 startActivityAndCollapse。 */
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openApp(entry: QuickEntry, babyId: Int?, stableId: String?) {
        val open = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startActivityAndCollapse(OutsideEntry.pendingIntent(this, entry, babyId, stableId))
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(OutsideEntry.intent(this, entry, babyId, stableId))
            }
        }
        if (isLocked) unlockAndRun { open() } else open()
    }

    private suspend fun loadSafely(): OutsideSnapshot? = try {
        OutsideSnapshot.load(applicationContext)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        FailureLog.warning(FailureLog.OUTSIDE_SURFACE) { "tile ${failure.javaClass.simpleName}" }
        null
    }

    private fun stateWord(timer: TimerNotificationPolicy.Model): Int = when (timer.phase) {
        TimerNotificationPolicy.Phase.PAUSED -> CommonR.string.timer_state_paused
        TimerNotificationPolicy.Phase.PENDING_SAVE -> CommonR.string.timer_state_pending_save
        TimerNotificationPolicy.Phase.TOO_LONG, TimerNotificationPolicy.Phase.NEEDS_REVIEW -> CommonR.string.timer_state_needs_review
        TimerNotificationPolicy.Phase.RUNNING, TimerNotificationPolicy.Phase.RUNNING_AFTER_REBOOT -> CommonR.string.timer_state_running
    }

    companion object {
        private const val TICK_MS = 60_000L

        /**
         * 第一次保存喂奶计时后提示一次把磁贴加到快速设置（Android 13+）；不在开始计时时弹，那多半是半夜。
         * 系统弹窗由用户自己决定加不加，这里只记一次已经问过。
         */
        fun promptAddOnce(activity: Activity) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
            if (MMKVStore.getBoolean(MMKVKeys.TILE_ADD_PROMPTED, false)) return
            MMKVStore.put(MMKVKeys.TILE_ADD_PROMPTED, true)
            val manager = activity.getSystemService(StatusBarManager::class.java) ?: return
            val text = LanguageManager.localizedContext(activity)
            runCatching {
                manager.requestAddTileService(
                    ComponentName(activity, FeedingTileService::class.java),
                    text.getString(R.string.tile_feeding_label),
                    Icon.createWithResource(activity, CommonR.drawable.ic_qs_babycare),
                    ContextCompat.getMainExecutor(activity)
                ) { }
            }.onFailure { failure ->
                FailureLog.warning(FailureLog.OUTSIDE_SURFACE) { "tile_prompt ${failure.javaClass.simpleName}" }
            }
        }
    }
}
