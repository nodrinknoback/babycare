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
 * 活动可以几种同时计时（每种一个槽位），按 [observe] 传入的事件类型挑；喂奶、睡眠每个宝宝只有一条。
 */
internal class TimerRoomSync(
    scope: CoroutineScope,
    repository: () -> BabyRepository,
    private val kind: TimerRecordKind,
    private val timer: PersistentTimerEditor,
    private val mutation: () -> RecordMutationController
) {
    private data class Key(val babyId: Int, val eventType: Int?)

    private val observed = MutableStateFlow<Key?>(null)
    private val mutableLoaded = MutableStateFlow(false)

    /** 第一次从 Room 读到这个宝宝的计时状态之前为 false：页面先不画「未开始」，免得闪一下。 */
    val loaded: StateFlow<Boolean> = mutableLoaded.asStateFlow()

    init {
        scope.launch {
            @OptIn(ExperimentalCoroutinesApi::class)
            val room = observed.flatMapLatest { key ->
                if (key == null) flowOf(null to null)
                else repository().timers.observeUnfinished(key.babyId).map { list ->
                    key to list.firstOrNull {
                        it.ref.kind == kind && (key.eventType == null || it.event?.type == key.eventType)
                    }
                }
            }
            combine(room, timer.state, mutation().state) { (key, snapshot), state, _ -> Triple(key, snapshot, state) }
                .collect { (key, snapshot, state) ->
                    // 刚换了宝宝或活动、新的查询还没回来时，手里这份是上一个的结果，不能拿来对齐。
                    if (key == null || key != observed.value || state.busy || mutation().isPending) return@collect
                    if (state.babyId != key.babyId || !sameSnapshot(state.snapshot, snapshot)) timer.adopt(snapshot, key.babyId)
                    mutableLoaded.value = true
                }
        }
    }

    /**
     * 页面打开时调用：开始跟随这个宝宝的计时（活动传 [eventType]）。
     * 换了宝宝或活动先回到「未读到」：活动页共用一个 ViewModel，不能先画出上一种活动的计时。
     */
    fun observe(babyId: Int, eventType: Int? = null) {
        val key = Key(babyId, eventType)
        if (observed.value != key) mutableLoaded.value = false
        observed.value = key
    }

    private fun sameSnapshot(a: TimerRecordSnapshot?, b: TimerRecordSnapshot?): Boolean =
        a?.ref?.sessionId == b?.ref?.sessionId && a?.ref?.revision == b?.ref?.revision && a?.status == b?.status
}
