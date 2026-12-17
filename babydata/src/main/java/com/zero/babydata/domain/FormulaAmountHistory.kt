package com.zero.babydata.domain

/**
 * 配方奶表单用到的历史奶量（ml）。
 *
 * @param recentMl 近 30 天每次填的奶量，新的在前；挑常用量时出现次数相同的按最近用过的优先
 * @param lastMl 最近一次配方奶的奶量，步进从它开始；从没填过为 null
 */
data class FormulaAmountHistory(val recentMl: List<Int>, val lastMl: Int?)
