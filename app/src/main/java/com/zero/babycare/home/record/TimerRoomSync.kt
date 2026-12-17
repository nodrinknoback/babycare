package com.zero.babycare.home.record

import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.domain.TimerRecordSnapshot
import com.zero.babydata.room.BabyRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 计时页跟随 Room（喂奶、睡眠、活动共用）：持续观察这个宝宝这一类未结束的计时，
 * 把通知、首页等别处的改动（暂停、结束、核对、放弃）同步给页面的 [PersistentTimerEditor]。
 * 页面自己的计时命令进行中或正在保存时不覆盖，等写入落库后再对齐，免得旧快照盖住新状态。
 *
 * @param matches 同一类里挑哪一条；活动可以几种同时计时，按事件类型挑。
 */
internal class TimerRoomSync(
    scope: CoroutineScope,
    repository: () -> BabyRepository,
    private val kind: TimerRecordKind,
    private val timer: PersistentTimerEditor,
    private val mutation: () -> RecordMutationController,
    private val matches: (TimerRecordSnapshot) -> Boolean = { true }
) {
    private val observedBaby = MutableStateFlow<Int?>(null)
    private val mutableLoaded = MutableStateFlow(false)

    /** 第一次从 Room 读到这个宝宝的计时状态之前为 false：页面先不画「未开始」，免得闪一下。 */
    val loaded: StateFlow<Boolean> = mutableLoaded.asStateFlow()

    init {
        scope.launch {
            @OptIn(ExperimentalCoroutinesApi::class)
            val room = observedBaby.flatMapLatest { babyId ->
                if (babyId == null) flowOf(null to null)
                else repository().timers.observeUnfinished(babyId)
                    .map { list -> babyId to list.firstOrNull { it.ref.kind == kind && matches(it) } }
            }
            combine(room, timer.state, mutation().state) { (babyId, snapshot), state, _ -> Triple(babyId, snapshot, state) }
                .collect { (babyId, snapshot, state) ->
                    if (babyId == null || state.busy || mutation().isPending) return@collect
                    if (state.babyId != babyId || !sameSnapshot(state.snapshot, snapshot)) timer.adopt(snapshot, babyId)
                    mutableLoaded.value = true
                }
        }
    }

    /** 页面打开时调用：开始跟随这个宝宝的计时；换了宝宝先回到「未读到」。 */
    fun observe(babyId: Int) {
        if (observedBaby.value != babyId) mutableLoaded.value = false
        observedBaby.value = babyId
    }

    private fun sameSnapshot(a: TimerRecordSnapshot?, b: TimerRecordSnapshot?): Boolean =
        a?.ref?.sessionId == b?.ref?.sessionId && a?.ref?.revision == b?.ref?.revision && a?.status == b?.status
}
