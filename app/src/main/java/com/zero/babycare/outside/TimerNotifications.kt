package com.zero.babycare.outside

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import com.zero.babydata.domain.BabyDataHelper
import com.zero.babydata.domain.TimerRecordSnapshot
import com.zero.babydata.domain.TimerStatus
import com.zero.babydata.entity.BabyInfo
import com.zero.common.mmkv.MMKVKeys
import com.zero.common.mmkv.MMKVStore
import com.zero.common.util.FailureLog
import com.zero.common.util.OutsideDisplaySetting
import com.zero.common.util.TimerClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 计时通知的总入口：把 Room 里所有宝宝的未完成计时投影成常驻通知（计时状态只在 Room 里存一份）。
 *
 * - App 进程在时跟着 Room 刷新（[start] 在 App.onCreate 里调用），页面、首页和通知按钮的写库都会自动反映到通知上；
 *   进程不在时由通知按钮、开机和改时间的 WorkManager 任务调用 [syncNow]。
 * - 用户划掉的会话记下来，不自动重发；首页状态卡的「在通知栏显示」调用 [restore] 恢复。
 * - 「锁屏实时计时」关掉或没有通知权限时撤掉全部计时通知。
 */
object TimerNotifications {
    private const val COMMAND_WORK = "timer_notification_commands"
    private const val SYNC_WORK = "timer_notification_sync"
    private const val MAX_RETRY = 3

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    // 保护已划掉会话集合的读改写原子性，避免 restore / markDismissed 与 render 并发覆盖。
    private val dismissedLock = Any()
    private val refreshes = MutableStateFlow(0)
    @Volatile private var started = false

    private val mutableHiddenBabyIds = MutableStateFlow<Set<Int>>(emptySet())
    /** 有计时通知被划掉的宝宝：首页状态卡据此显示「在通知栏显示」。 */
    val hiddenBabyIds: StateFlow<Set<Int>> = mutableHiddenBabyIds.asStateFlow()

    private val mutableMultiBabyHint = MutableStateFlow(false)
    /**
     * 两个宝宝同时在计时、通知又不显示名字时为 true（两条通知都叫「喂奶计时」，锁屏上可能按错）。
     * 只提醒一次：界面显示后调用 [consumeMultiBabyHint]。
     */
    val multiBabyHint: StateFlow<Boolean> = mutableMultiBabyHint.asStateFlow()

    fun start(context: Context) {
        if (started) return
        started = true
        val appContext = context.applicationContext
        val repository = BabyDataHelper.repository
        scope.launch {
            combine(
                repository.timers.observeAllUnfinished().distinctUntilChanged(),
                repository.observeAllBabyInfo().distinctUntilChanged(),
                refreshes
            ) { timers, babies, _ -> timers to babies }
                .retryWhen { cause, attempt ->
                    if (cause is CancellationException) return@retryWhen false
                    FailureLog.warning(FailureLog.TIMER_NOTIFICATION) { "observe ${cause.javaClass.simpleName}" }
                    delay(1_000L * (attempt + 1))
                    attempt < MAX_RETRY
                }
                .collectLatest { (timers, babies) -> render(appContext, timers, babies) }
        }
    }

    /** 设置、语言或通知权限变了：按 Room 重画一遍。 */
    fun refresh() = refreshes.update { it + 1 }

    /** 后台任务里立即按 Room 重画，等画完再返回（进程随后可能被回收）。 */
    suspend fun syncNow(context: Context) {
        val repository = BabyDataHelper.repository
        render(context.applicationContext, repository.timers.observeAllUnfinished().first(),
            repository.observeAllBabyInfo().first())
    }

    /** 首页「在通知栏显示」：恢复这个宝宝被划掉的计时通知。 */
    fun restore(babyId: Int) {
        val prefix = "$babyId/"
        val changed = synchronized(dismissedLock) {
            val dismissed = loadDismissed()
            if (dismissed.none { it.startsWith(prefix) }) return@synchronized false
            saveDismissed(dismissed.filterNotTo(mutableSetOf()) { it.startsWith(prefix) })
            true
        }
        if (changed) refresh()
    }

    fun consumeMultiBabyHint() {
        MMKVStore.put(MMKVKeys.TIMER_MULTI_BABY_HINT_SHOWN, true)
        mutableMultiBabyHint.value = false
    }

    internal fun markDismissed(babyId: Int, sessionId: String) {
        synchronized(dismissedLock) {
            saveDismissed(loadDismissed() + entry(babyId, sessionId))
        }
        refresh()
    }

    /**
     * 按钮和划掉排进同一条加急任务链，按先后执行，免得连按时互相覆盖；
     * 开机、改时间的补发单独一条，只留最新一次，不会因为排在前面而拖慢按钮。
     */
    internal fun enqueue(context: Context, request: TimerActionRequest) {
        val work = OneTimeWorkRequestBuilder<TimerActionWorker>()
            .setInputData(request.toData())
            .apply { if (request.expedited) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST) }
            .build()
        val workManager = WorkManager.getInstance(context)
        if (request.command == TimerActionRequest.Command.SYNC) {
            workManager.enqueueUniqueWork(SYNC_WORK, ExistingWorkPolicy.REPLACE, work)
        } else {
            workManager.enqueueUniqueWork(COMMAND_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, work)
        }
    }

    private suspend fun render(context: Context, timers: List<TimerRecordSnapshot>, babies: List<BabyInfo>) = mutex.withLock {
        TimerClock.ensureInitialized(context)
        // 会话结束（保存、放弃、宝宝被删）后清掉划掉记录，下次计时照常显示。
        val live = timers.mapTo(mutableSetOf()) { entry(it.ref.babyId, it.ref.sessionId) }
        val dismissed = synchronized(dismissedLock) {
            val stored = loadDismissed()
            val active = stored.filterTo(mutableSetOf()) { it in live }
            if (active != stored) saveDismissed(active)
            active
        }

        val canShow = OutsideDisplaySetting.isLiveTimerEnabled() && TimerNotifier.canPost(context)
        val showName = OutsideDisplaySetting.isShowNameEnabled()
        val posted = mutableSetOf<String>()
        if (canShow) {
            TimerNotifier.ensureChannel(context)
            val now = TimerClock.snapshot()
            timers.filterNot { entry(it.ref.babyId, it.ref.sessionId) in dismissed }.forEach { snapshot ->
                try {
                    val model = TimerNotificationPolicy.map(snapshot, now)
                    val baby = babies.firstOrNull { it.babyId == model.babyId }
                    if (TimerNotifier.post(context, model, baby, showName)) {
                        posted += TimerNotifier.tag(model.babyId, model.kind, model.eventType)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    FailureLog.warning(FailureLog.TIMER_NOTIFICATION) { "render ${failure.javaClass.simpleName}" }
                }
            }
        }
        TimerNotifier.cancelExcept(context, posted)

        mutableHiddenBabyIds.value = if (canShow) {
            timers.filter { entry(it.ref.babyId, it.ref.sessionId) in dismissed }.mapTo(mutableSetOf()) { it.ref.babyId }
        } else emptySet()
        val timingBabies = timers.filter { it.status == TimerStatus.RUNNING || it.status == TimerStatus.PAUSED }
            .mapTo(mutableSetOf()) { it.ref.babyId }
        mutableMultiBabyHint.value = canShow && !showName && timingBabies.size >= 2 &&
            !MMKVStore.getBoolean(MMKVKeys.TIMER_MULTI_BABY_HINT_SHOWN, false)
    }

    private fun entry(babyId: Int, sessionId: String) = "$babyId/$sessionId"

    private fun loadDismissed(): Set<String> = MMKVStore.getString(MMKVKeys.TIMER_NOTIFICATION_DISMISSED)
        ?.lineSequence()?.filter { it.isNotBlank() }?.toSet().orEmpty()

    private fun saveDismissed(entries: Set<String>) {
        if (entries.isEmpty()) MMKVStore.remove(MMKVKeys.TIMER_NOTIFICATION_DISMISSED)
        else MMKVStore.put(MMKVKeys.TIMER_NOTIFICATION_DISMISSED, entries.joinToString("\n"))
    }
}
