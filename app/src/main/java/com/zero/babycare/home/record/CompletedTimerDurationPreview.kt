package com.zero.babycare.home.record

import com.zero.babydata.domain.DurationBasis
import com.zero.babydata.domain.TimerCalculations
import com.zero.babydata.domain.TimerMetadata
import com.zero.babydata.domain.TimerMetadataCodec
import com.zero.babydata.domain.TimerOperationException
import com.zero.babydata.domain.TimerPart
import com.zero.babydata.domain.TimerTransitions
import com.zero.common.util.TimerClock
import com.zero.common.util.TimerClockSnapshot

/** 编辑预览复用正式保存的首末片段规则，不把中间暂停重新计入有效时长。 */
internal object CompletedTimerDurationPreview {
    data class Value(val durationMs: Long, val leftMs: Long, val rightMs: Long)
    class InvalidRange(val startField: Boolean, cause: Throwable) : IllegalArgumentException(cause)

    /** null 表示普通手工区间；分段调整失败必须显式反馈，不能回退成首尾跨度。 */
    fun calculate(json: String?, startAt: Long, endAt: Long,
        now: TimerClockSnapshot = TimerClock.snapshot()): Result<Value>? =
        adjust(json, startAt, endAt, now)?.map { adjusted ->
            Value(TimerCalculations.totalDuration(adjusted),
                TimerCalculations.partDuration(adjusted, TimerPart.LEFT),
                TimerCalculations.partDuration(adjusted, TimerPart.RIGHT))
        }

    /** 按新的起止时间调整首末片段后的明细（睡眠页的分段明细用它）；null 表示普通手工区间。 */
    fun adjust(json: String?, startAt: Long, endAt: Long,
        now: TimerClockSnapshot = TimerClock.snapshot()): Result<TimerMetadata>? {
        if (json == null) return null
        val metadata = TimerMetadataCodec.decode(json)
            ?: return Result.failure(IllegalArgumentException("计时明细无效"))
        if (metadata.basis != DurationBasis.SEGMENTED) return null
        return runCatching {
            val firstEnd = metadata.segments.firstOrNull()?.endAt
            if (metadata.segments.size == 1 && firstEnd != null && startAt > firstEnd) {
                // 单段计时整体向后平移时，先调整结束时间再调整开始时间，与 TimerRecordNormalizer 保持一致。
                val adjustedEnd = try { TimerTransitions.editEnd(metadata, endAt, now) }
                    catch (error: TimerOperationException) { throw InvalidRange(false, error) }
                try { TimerTransitions.editStart(adjustedEnd, startAt, now) }
                    catch (error: TimerOperationException) { throw InvalidRange(true, error) }
            } else {
                val adjustedStart = try { TimerTransitions.editStart(metadata, startAt, now) }
                    catch (error: TimerOperationException) { throw InvalidRange(true, error) }
                try { TimerTransitions.editEnd(adjustedStart, endAt, now) }
                    catch (error: TimerOperationException) { throw InvalidRange(false, error) }
            }
        }
    }
}
