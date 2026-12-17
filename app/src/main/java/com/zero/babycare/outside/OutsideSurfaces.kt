package com.zero.babycare.outside

import android.content.Context
import com.zero.babycare.home.BabyRecordChangeBus
import com.zero.babydata.domain.BabyDataHelper
import com.zero.common.util.FailureLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 桌面小组件的刷新入口（计时通知另由 [TimerNotifications] 负责；快速设置磁贴只在面板展开时自己读库，
 * 见 [FeedingTileService]）。
 *
 * - App 进程在时（[start] 在 App.onCreate 里调用）跟着 Room 的计时、宝宝列表和 [BabyRecordChangeBus] 刷新，
 *   任何入口写库后小组件都会跟上；切换当前宝宝、改「显示名字」、换语言时调用 [refresh]。
 * - 进程不在时由后台任务调用 [renderNow]：通知 / 小组件按钮写库后、开机和改时间的补发、小组件周期刷新。
 */
object OutsideSurfaces {
    private const val DEBOUNCE_MS = 300L
    private const val MAX_RETRY = 3

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private val refreshes = MutableStateFlow(0)
    @Volatile private var started = false

    @OptIn(FlowPreview::class)
    fun start(context: Context) {
        if (started) return
        started = true
        val appContext = context.applicationContext
        val repository = BabyDataHelper.repository
        scope.launch {
            combine(
                repository.timers.observeAllUnfinished().distinctUntilChanged(),
                repository.observeAllBabyInfo().distinctUntilChanged(),
                BabyRecordChangeBus.changes.onStart { emit(BabyRecordChangeBus.ALL_BABIES_CHANGED) },
                refreshes
            ) { _, _, _, _ -> Unit }
                // 一次保存会同时改计时行和发变更事件，合并成一次重画
                .debounce(DEBOUNCE_MS)
                .retryWhen { cause, attempt ->
                    if (cause is CancellationException) return@retryWhen false
                    FailureLog.warning(FailureLog.OUTSIDE_SURFACE) { "observe ${cause.javaClass.simpleName}" }
                    delay(1_000L * (attempt + 1))
                    attempt < MAX_RETRY
                }
                .collect { renderSafely(appContext) }
        }
    }

    /** 当前宝宝、「显示名字」或应用语言变了：重画一遍。 */
    fun refresh() = refreshes.update { it + 1 }

    /** 后台任务里立即重画，画完再返回（进程随后可能被回收）。 */
    suspend fun renderNow(context: Context) = renderSafely(context.applicationContext)

    private suspend fun renderSafely(context: Context) = mutex.withLock {
        try {
            // 没有小组件时不查库
            if (OutsideWidgets.hasWidgets(context)) OutsideWidgets.render(context, OutsideSnapshot.load(context))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            FailureLog.warning(FailureLog.OUTSIDE_SURFACE) { "render ${failure.javaClass.simpleName}" }
        }
    }
}
