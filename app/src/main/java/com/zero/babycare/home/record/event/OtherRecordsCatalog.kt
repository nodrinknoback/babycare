package com.zero.babycare.home.record.event

import com.zero.babydata.entity.EventType

/**
 * 「其他记录」面板的 30 项与「常用」4 项规则（方案「尿布与其他事件」）。
 *
 * 常用：冷启动是体温、体重、洗澡、趴卧练习；有记录后按近 30 天次数从多到少排，
 * 次数相同按默认顺序（先默认 4 项，再按面板里的分组顺序）。只在打开面板时算一次，面板开着时图标不跳位。
 */
internal object OtherRecordsCatalog {

    /** 面板里的 6 组，依次是健康 5、成长 3、里程碑 8、护理 6、活动 4、其他 4。尿布有自己的一键面板，不在这里。 */
    val GROUPS: List<EventCategory> = listOf(
        EventCategory.HEALTH, EventCategory.GROWTH, EventCategory.MILESTONE,
        EventCategory.CARE, EventCategory.ACTIVITY, EventCategory.OTHER
    )

    val DEFAULT_FREQUENT: List<Int> = listOf(
        EventType.HEALTH_TEMPERATURE, EventType.GROWTH_WEIGHT, EventType.CARE_BATH, EventType.ACTIVITY_TUMMY_TIME
    )

    const val FREQUENT_SIZE = 4

    /** 「常用」按近 30 天的使用次数排。 */
    const val FREQUENT_WINDOW_MS = 30L * 24 * 60 * 60 * 1000

    val ALL_TYPES: List<Int> by lazy { GROUPS.flatMap { category -> EventSubtype.getSubtypes(category).map { it.type } } }

    /** 按次数从多到少取 4 项；没有记录时就是默认 4 项。 */
    fun frequent(counts: Map<Int, Int>): List<Int> {
        val order = DEFAULT_FREQUENT + ALL_TYPES.filterNot { it in DEFAULT_FREQUENT }
        return order.withIndex()
            .sortedWith(compareByDescending<IndexedValue<Int>> { counts[it.value] ?: 0 }.thenBy { it.index })
            .take(FREQUENT_SIZE)
            .map { it.value }
    }

    /** 6 种带持久计时的活动 / 护理进完整计时页，其余打开小表单。 */
    fun isTimed(type: Int): Boolean = EventType.hasDuration(type)
}
