package com.zero.babydata.domain

import com.zero.babydata.entity.FeedingRecord
import com.zero.babydata.entity.FeedingType

/** 母乳 / 混合喂养最后在哪一侧：首页「上次左侧」和喂奶页未开始时的「上次」标记共用。 */
object BreastSide {
    /**
     * 优先看计时片段里最后一段的侧别；没有片段（补记、旧数据）时按只填了一侧的时长判断。
     * 两侧都填了又没有片段时说不准先后，返回 null；其他喂养方式也返回 null。
     */
    fun lastOf(record: FeedingRecord): TimerPart? {
        if (record.feedingType != FeedingType.BREAST.type && record.feedingType != FeedingType.MIXED.type) return null
        val part = runCatching { TimerMetadataCodec.decode(record.timerData) }.getOrNull()
            ?.segments?.lastOrNull { it.part == TimerPart.LEFT || it.part == TimerPart.RIGHT }?.part
        return when {
            part != null -> part
            record.feedingDurationBreastLeft > 0L && record.feedingDurationBreastRight == 0L -> TimerPart.LEFT
            record.feedingDurationBreastRight > 0L && record.feedingDurationBreastLeft == 0L -> TimerPart.RIGHT
            else -> null
        }
    }
}
