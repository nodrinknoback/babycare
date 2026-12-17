package com.zero.babycare.drawer

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.zero.babycare.R
import com.zero.babycare.babies.BabyAge
import com.zero.babycare.babies.BabyCardUiModel
import com.zero.babycare.navigation.NavStack
import com.zero.babycare.navigation.NavTarget
import com.zero.common.theme.ThemeManager

/** 抽屉里的固定入口；图标是中性灰的线条图标，选中靠行底色表达。 */
enum class DrawerDestination(@DrawableRes val iconRes: Int, @StringRes val titleRes: Int, val group: DrawerGroup) {
    TODAY(com.zero.common.R.drawable.ic_sym_house, com.zero.common.R.string.today, DrawerGroup.RECORDS),
    STATISTICS(com.zero.common.R.drawable.ic_sym_chart_column, com.zero.common.R.string.statistics, DrawerGroup.RECORDS),
    GROWTH(com.zero.common.R.drawable.ic_cat_growth, com.zero.common.R.string.event_category_growth, DrawerGroup.RECORDS),
    BACKUP(com.zero.common.R.drawable.ic_sym_archive, com.zero.common.R.string.settings_backup, DrawerGroup.MANAGE),
    SETTINGS(com.zero.common.R.drawable.ic_sym_settings, com.zero.common.R.string.settings, DrawerGroup.MANAGE);

    /** 栈顶页面是否就是这个入口（决定选中底）。 */
    fun matches(top: NavTarget): Boolean = when (this) {
        TODAY -> top is NavTarget.Dashboard
        STATISTICS -> top is NavTarget.Statistics
        GROWTH -> top is NavTarget.Growth
        BACKUP -> top is NavTarget.Backup
        SETTINGS -> top is NavTarget.Settings
    }
}

/** 抽屉的三组：同组的行画在同一张圆角卡片上。 */
enum class DrawerGroup(@StringRes val titleRes: Int) {
    BABIES(R.string.drawer_group_babies),
    RECORDS(R.string.drawer_group_records),
    MANAGE(R.string.drawer_group_manage)
}

/** 抽屉的一行；[group] 为 null 的行（组标题、底部说明）不画卡片。 */
sealed class DrawerItem(val group: DrawerGroup?) {
    data class GroupTitle(@StringRes val textRes: Int) : DrawerItem(null)

    /**
     * 一个宝宝：当前宝宝行尾打勾；其他宝宝有计时在进行时显示「计时中」，
     * 行尾都有铅笔直达资料页（抽屉里不再单列「宝宝资料」）。
     */
    data class Baby(
        val babyId: Int,
        val name: String,
        val age: BabyAge,
        val avatarColor: ThemeManager.ThemeColor,
        val isCurrent: Boolean,
        val isTiming: Boolean
    ) : DrawerItem(DrawerGroup.BABIES)

    data object AddBaby : DrawerItem(DrawerGroup.BABIES)

    data class Destination(val destination: DrawerDestination, val isCurrent: Boolean) : DrawerItem(destination.group)

    data object Footer : DrawerItem(null)
}

/** 由宝宝列表、正在计时的宝宝和页面栈组装抽屉行。 */
internal object DrawerItemsMapper {
    fun map(cards: List<BabyCardUiModel>, timingBabyIds: Set<Int>, stack: NavStack): List<DrawerItem> = buildList {
        val section = sectionOf(stack)
        add(DrawerItem.GroupTitle(DrawerGroup.BABIES.titleRes))
        cards.forEach { card ->
            add(
                DrawerItem.Baby(
                    babyId = card.baby.babyId,
                    name = card.baby.name,
                    age = card.age,
                    avatarColor = ThemeManager.colorFor(card.baby.gender),
                    isCurrent = card.selected,
                    // 当前宝宝的计时在首页状态卡上，抽屉只提示其他宝宝的。
                    isTiming = !card.selected && card.baby.babyId in timingBabyIds
                )
            )
        }
        add(DrawerItem.AddBaby)
        DrawerGroup.entries.filter { it != DrawerGroup.BABIES }.forEach { group ->
            add(DrawerItem.GroupTitle(group.titleRes))
            DrawerDestination.entries.filter { it.group == group }.forEach { destination ->
                add(DrawerItem.Destination(destination, destination.matches(section)))
            }
        }
        add(DrawerItem.Footer)
    }

    /**
     * 当前所在的顶层视图：栈里第一层是顶层视图就是它（从它打开的二级页面也算在它下面），否则是根页面「今天」。
     * 常驻侧栏一直看得见，按栈顶算的话进了二级页面就没有选中项了。
     */
    private fun sectionOf(stack: NavStack): NavTarget =
        stack.entries.firstOrNull()?.takeIf { entry -> DrawerDestination.entries.any { it.matches(entry) } } ?: stack.root
}
