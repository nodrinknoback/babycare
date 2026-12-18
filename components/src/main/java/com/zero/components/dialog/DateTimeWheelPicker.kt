package com.zero.components.dialog

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatTextView
import androidx.core.view.doOnLayout
import androidx.core.widget.TextViewCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.chad.library.adapter4.BaseQuickAdapter
import com.zero.common.ext.getThemeColor
import com.zero.components.R
import com.zero.components.motion.BabyCareHaptics
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/**
 * 日期时间滚轮：按 [DateTimeMode] 显示年 / 月 / 日 / 时 / 分 / 秒列，限制在 [minTime, maxTime] 内并产出所选时间。
 *
 * 由 [BabyCareDateTimeSheet] 持有，只负责产出时间值；跨天、未来时间等业务约束仍由调用方或 ViewModel 处理。
 * 每列是一个吸附到中心线的 RecyclerView，列宽和行高按最长文案测量，放不下时日期与时钟上下分组。
 */
internal class DateTimeWheelPicker(
    private val root: View,
    private val mode: DateTimeMode,
    initialTime: Long,
    private val minTime: Long?,
    private val maxTime: Long?,
    private val yearRange: IntRange?
) {

    private val context: Context = root.context
    private val resources = root.resources
    // 时钟回拨或导入快钟记录可能出现 minTime > maxTime，放宽下限避免区间倒置崩溃。
    private val effectiveMinTime: Long? = if (minTime != null && maxTime != null && minTime > maxTime) null else minTime
    private val effectiveMaxTime: Long? = maxTime

    /** 打开时的原始时间（含秒和毫秒）；用户没动到分钟时原样返回，计时片段的起止不会被截成整分。 */
    private val originalTime = clamp(initialTime)
    private val initialCalendar = calendarOf(originalTime)
    private var selectedYear = initialCalendar.get(Calendar.YEAR)
    private var selectedMonth = initialCalendar.get(Calendar.MONTH) + 1
    private var selectedDay = initialCalendar.get(Calendar.DAY_OF_MONTH)
    private var selectedHour = initialCalendar.get(Calendar.HOUR_OF_DAY)
    private var selectedMinute = initialCalendar.get(Calendar.MINUTE)
    private var selectedSecond = initialCalendar.get(Calendar.SECOND)
    private var isBindingColumns = false

    private val dateGroup: View = findViewById(R.id.picker_date_group)
    private val timeGroup: View = findViewById(R.id.picker_time_group)
    private val groupGap: View = findViewById(R.id.picker_date_time_group_gap)
    private val contentTouchArea: View = findViewById(R.id.picker_frame)
    private val yearColumn = createColumn(findViewById(R.id.list_year))
    private val monthColumn = createColumn(findViewById(R.id.list_month))
    private val dayColumn = createColumn(findViewById(R.id.list_day))
    private val hourColumn = createColumn(findViewById(R.id.list_hour))
    private val minuteColumn = createColumn(findViewById(R.id.list_minute))
    private val secondColumn = createColumn(findViewById(R.id.list_second))

    init {
        applyModeVisibility()
        bindAllColumns()
        applyColumnGroupLayout()
        // 以实际面板内容宽度决定分组方向，分屏窗口不能使用整个显示屏宽度。
        contentTouchArea.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) applyColumnGroupLayout()
        }
    }

    /**
     * 滚轮当前停留的时间，已按 [minTime, maxTime] 收紧。
     * 停在打开时的同一分钟（没有秒列，或秒也没变）时返回原始时间，保留秒和毫秒。
     */
    fun selectedTime(): Long {
        // 用户在滚轮惯性滑行中直接点「确定」时，先停住滚动并同步中心吸附项，避免保存旧时间。
        commitPendingScrolls()
        val selected = clamp(buildSelectedCalendar().timeInMillis)
        val sameMinute = selected / MINUTE_MS == originalTime / MINUTE_MS
        val secondsUntouched = !showSecondColumn() || selectedSecond == initialCalendar.get(Calendar.SECOND)
        return if (showTimeColumns() && sameMinute && secondsUntouched) originalTime else selected
    }

    private fun commitPendingScrolls() {
        listOf(yearColumn, monthColumn, dayColumn, hourColumn, minuteColumn, secondColumn)
            .filter { it.recyclerView.visibility == View.VISIBLE }
            .forEach { column ->
                if (column.recyclerView.scrollState != RecyclerView.SCROLL_STATE_IDLE) {
                    column.recyclerView.stopScroll()
                }
                selectSnappedValue(column)
            }
    }

    /**
     * 日期由外部 chip 选择时换一天：时、分保留，并按新的一天重新收紧到 [minTime, maxTime]。
     * 只在不显示年月日列的模式下使用。
     */
    fun changeDay(dayMillis: Long) {
        val day = calendarOf(dayMillis)
        selectedYear = day.get(Calendar.YEAR)
        selectedMonth = day.get(Calendar.MONTH) + 1
        selectedDay = day.get(Calendar.DAY_OF_MONTH)
        normalizeDateTime()
        bindAllColumns()
    }

    private fun <V : View> findViewById(id: Int): V = root.findViewById(id)

    private fun createColumn(recyclerView: RecyclerView): PickerColumn {
        val layoutManager = LinearLayoutManager(context, RecyclerView.VERTICAL, false)
        val adapter = PickerColumnAdapter(context)
        val snapHelper = LinearSnapHelper()
        val column = PickerColumn(
            recyclerView = recyclerView,
            layoutManager = layoutManager,
            adapter = adapter,
            snapHelper = snapHelper
        )

        adapter.setOnItemClickListener { _, _, position ->
            // 点击与读屏 ACTION_CLICK 走同一选择路径，不要求用户用拖动猜测中心值。
            column.isSelecting = true
            try {
                recyclerView.stopScroll()
                selectColumnValue(column, position)
                scrollColumnToSelected(column)
            } finally {
                column.isSelecting = false
            }
        }
        recyclerView.layoutManager = layoutManager
        recyclerView.adapter = adapter
        recyclerView.itemAnimator = null
        // 保留嵌套滚动：外层 NestedScrollView 只在没有子级嵌套滚动时才拦截纵向拖动，
        // 关掉后滚轮拖不动。面板本身在手指落在滚轮上时已暂停拖动（BabyCareSheet），不会跟着下拉。
        recyclerView.setHasFixedSize(true)
        snapHelper.attachToRecyclerView(recyclerView)

        // 通过上下 padding 把首尾 item 也放到中心选择线内，避免第一项/最后一项无法被选中。
        recyclerView.doOnLayout {
            syncColumnPadding(column)
            scrollColumnToSelected(column)
        }
        recyclerView.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            syncColumnPadding(column)
            if (bottom - top != oldBottom - oldTop) scrollColumnToSelected(column)
        }
        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy == 0 || column.isSelecting || isBindingColumns) return
                // 滚轮经过每一格时给时钟刻度触感，与系统滚轮手感一致。
                val snapView = column.snapHelper.findSnapView(column.layoutManager) ?: return
                val position = column.layoutManager.getPosition(snapView)
                if (position in column.values.indices && position != column.lastHapticIndex) {
                    column.lastHapticIndex = position
                    BabyCareHaptics.perform(recyclerView, BabyCareHaptics.Moment.CLOCK_TICK)
                }
            }

            override fun onScrollStateChanged(recyclerView: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE && !column.isSelecting) {
                    selectSnappedValue(column)
                }
            }
        })
        return column
    }

    private fun applyModeVisibility() {
        val showYear = showYearColumn()
        val showMonthDay = showMonthDayColumns()
        val showTime = showTimeColumns()
        val showSecond = showSecondColumn()
        val showDateGroup = showYear || showMonthDay
        val showTimeGroup = showTime

        dateGroup.visibility = if (showDateGroup) View.VISIBLE else View.GONE
        timeGroup.visibility = if (showTimeGroup) View.VISIBLE else View.GONE
        yearColumn.recyclerView.visibility = if (showYear) View.VISIBLE else View.GONE
        monthColumn.recyclerView.visibility = if (showMonthDay) View.VISIBLE else View.GONE
        dayColumn.recyclerView.visibility = if (showMonthDay) View.VISIBLE else View.GONE
        groupGap.visibility = if (showDateGroup && showTimeGroup) View.VISIBLE else View.GONE
        hourColumn.recyclerView.visibility = if (showTime) View.VISIBLE else View.GONE
        minuteColumn.recyclerView.visibility = if (showTime) View.VISIBLE else View.GONE
        secondColumn.recyclerView.visibility = if (showSecond) View.VISIBLE else View.GONE
        applyColumnGroupLayout()
    }

    private fun showYearColumn(): Boolean {
        return mode == DateTimeMode.DATE ||
            mode == DateTimeMode.DATE_TIME ||
            mode == DateTimeMode.DATE_TIME_SECOND
    }

    private fun showMonthDayColumns(): Boolean {
        return mode == DateTimeMode.DATE ||
            mode == DateTimeMode.DATE_TIME ||
            mode == DateTimeMode.DATE_TIME_SECOND ||
            mode == DateTimeMode.MONTH_DAY_TIME ||
            mode == DateTimeMode.MONTH_DAY_TIME_SECOND
    }

    private fun showTimeColumns(): Boolean {
        return mode == DateTimeMode.TIME ||
            mode == DateTimeMode.DAY_CHIP_TIME ||
            mode == DateTimeMode.TIME_SECOND ||
            mode == DateTimeMode.DATE_TIME ||
            mode == DateTimeMode.DATE_TIME_SECOND ||
            mode == DateTimeMode.MONTH_DAY_TIME ||
            mode == DateTimeMode.MONTH_DAY_TIME_SECOND
    }

    private fun showSecondColumn(): Boolean {
        return mode == DateTimeMode.TIME_SECOND ||
            mode == DateTimeMode.DATE_TIME_SECOND ||
            mode == DateTimeMode.MONTH_DAY_TIME_SECOND
    }

    /** 完整文字和至少 48dp 热区优先；放不下整行时将日期与时钟上下分组。 */
    private fun applyColumnGroupLayout() {
        val dateColumns = listOf(yearColumn, monthColumn, dayColumn)
            .filter { it.recyclerView.visibility == View.VISIBLE }
        val timeColumns = listOf(hourColumn, minuteColumn, secondColumn)
            .filter { it.recyclerView.visibility == View.VISIBLE }
        val gap = resources.getDimensionPixelSize(com.zero.common.R.dimen.content_gap_medium)
        val availableWidth = contentTouchArea.width - contentTouchArea.paddingLeft - contentTouchArea.paddingRight
        val visibleColumns = dateColumns + timeColumns
        // 单列也按可用宽度测量多行文字；极大字号不能再把年份裁成不可识别的残片。
        val widths = visibleColumns.associateWith { column ->
            column.adapter.preferredWidthPx().let { if (availableWidth > 0) minOf(it, availableWidth) else it }
        }
        val itemHeight = visibleColumns.maxOfOrNull { it.adapter.requiredHeightPx(widths.getValue(it)) }
            ?: resources.getDimensionPixelSize(com.zero.common.R.dimen.min_touch_target)
        visibleColumns.forEach { column ->
            column.adapter.updateItemHeight(column.recyclerView, itemHeight)
            setViewSize(column.recyclerView, widths.getValue(column), itemHeight * VISIBLE_ITEM_COUNT)
        }
        fun configureGroup(group: View, columns: List<PickerColumn>, selectionId: Int, fadeTopId: Int, fadeBottomId: Int): Int {
            val totalWidth = columns.sumOf { widths.getValue(it) }
            val wrapColumns = availableWidth > 0 && totalWidth > availableWidth
            val row = (group as ViewGroup).getChildAt(0) as LinearLayout
            row.orientation = if (wrapColumns) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            row.gravity = Gravity.CENTER
            columns.forEachIndexed { index, column ->
                val params = column.recyclerView.layoutParams as LinearLayout.LayoutParams
                val margin = if (wrapColumns && index < columns.lastIndex) gap else 0
                if (params.bottomMargin != margin) {
                    params.bottomMargin = margin
                    column.recyclerView.layoutParams = params
                }
            }
            val width = if (wrapColumns) columns.maxOfOrNull { widths.getValue(it) } ?: 0 else totalWidth
            val height = itemHeight * VISIBLE_ITEM_COUNT * (if (wrapColumns) columns.size else 1) +
                if (wrapColumns) gap * (columns.size - 1).coerceAtLeast(0) else 0
            setViewSize(group, width, height)
            // 逐列纵排时中心位置各自独立，不能用一条跨组选择线误指中间那列。
            listOf(selectionId, fadeTopId, fadeBottomId).forEach { id ->
                findViewById<View>(id).apply {
                    visibility = if (wrapColumns) View.GONE else View.VISIBLE
                    setViewSize(this, ViewGroup.LayoutParams.MATCH_PARENT, itemHeight)
                }
            }
            return width
        }
        val dateWidth = configureGroup(dateGroup, dateColumns, R.id.picker_date_selection,
            R.id.picker_date_fade_top, R.id.picker_date_fade_bottom)
        val timeWidth = configureGroup(timeGroup, timeColumns, R.id.picker_time_selection,
            R.id.picker_time_fade_top, R.id.picker_time_fade_bottom)
        val hasBothGroups = dateColumns.isNotEmpty() && timeColumns.isNotEmpty()
        val stacked = hasBothGroups && (availableWidth <= 0 || dateWidth + timeWidth + gap > availableWidth)
        findViewById<LinearLayout>(R.id.picker_column_container).orientation =
            if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        setViewSize(groupGap, if (stacked) 0 else gap, if (stacked) gap else 0)
    }

    private fun setViewSize(view: View, width: Int, height: Int) {
        val params = view.layoutParams
        if (params.width != width || params.height != height) {
            params.width = width
            params.height = height
            view.layoutParams = params
        }
    }

    private fun bindAllColumns() {
        isBindingColumns = true
        bindYearColumn()
        bindMonthColumn()
        bindDayColumn()
        bindHourColumn()
        bindMinuteColumn()
        bindSecondColumn()
        isBindingColumns = false
    }

    private fun bindYearColumn() {
        val values = yearValues()
        selectedYear = selectedYear.coerceIn(values.first(), values.last())
        bindColumn(
            column = yearColumn,
            values = values,
            selectedValue = selectedYear,
            label = { context.getString(com.zero.common.R.string.picker_year_format, it) },
            onSelected = {
                selectedYear = it
                normalizeDateTime()
                bindMonthColumn()
                bindDayColumn()
                bindHourColumn()
                bindMinuteColumn()
                bindSecondColumn()
            }
        )
    }

    private fun bindMonthColumn() {
        val values = monthValues()
        selectedMonth = selectedMonth.coerceIn(values.first(), values.last())
        bindColumn(
            column = monthColumn,
            values = values,
            selectedValue = selectedMonth,
            label = { context.getString(com.zero.common.R.string.picker_month_format, it) },
            onSelected = {
                selectedMonth = it
                normalizeDateTime()
                bindDayColumn()
                bindHourColumn()
                bindMinuteColumn()
                bindSecondColumn()
            }
        )
    }

    private fun bindDayColumn() {
        val values = dayValues()
        selectedDay = selectedDay.coerceIn(values.first(), values.last())
        bindColumn(
            column = dayColumn,
            values = values,
            selectedValue = selectedDay,
            label = { context.getString(com.zero.common.R.string.picker_day_format, it) },
            onSelected = {
                selectedDay = it
                normalizeDateTime()
                bindHourColumn()
                bindMinuteColumn()
                bindSecondColumn()
            }
        )
    }

    private fun bindHourColumn() {
        val values = hourValues()
        selectedHour = selectedHour.coerceIn(values.first(), values.last())
        bindColumn(
            column = hourColumn,
            values = values,
            selectedValue = selectedHour,
            label = { context.getString(com.zero.common.R.string.picker_hour_format, it) },
            onSelected = {
                selectedHour = it
                normalizeDateTime()
                bindMinuteColumn()
                bindSecondColumn()
            }
        )
    }

    private fun bindMinuteColumn() {
        val values = minuteValues()
        selectedMinute = selectedMinute.coerceIn(values.first(), values.last())
        bindColumn(
            column = minuteColumn,
            values = values,
            selectedValue = selectedMinute,
            label = { context.getString(com.zero.common.R.string.picker_minute_format, it) },
            onSelected = {
                selectedMinute = it
                normalizeDateTime()
                bindSecondColumn()
            }
        )
    }

    private fun bindSecondColumn() {
        val values = secondValues()
        selectedSecond = selectedSecond.coerceIn(values.first(), values.last())
        bindColumn(
            column = secondColumn,
            values = values,
            selectedValue = selectedSecond,
            label = { context.getString(com.zero.common.R.string.picker_second_format, it) },
            onSelected = {
                selectedSecond = it
                normalizeDateTime()
            }
        )
    }

    private fun bindColumn(
        column: PickerColumn,
        values: List<Int>,
        selectedValue: Int,
        label: (Int) -> String,
        onSelected: (Int) -> Unit
    ) {
        val selectedIndex = values.indexOf(selectedValue).coerceAtLeast(0)
        column.values = values
        column.selectedIndex = selectedIndex
        column.lastHapticIndex = selectedIndex
        column.onSelected = onSelected
        val accessibilityFormat = when (column.recyclerView.id) {
            R.id.list_year -> com.zero.common.R.string.picker_year_accessibility_format
            R.id.list_month -> com.zero.common.R.string.picker_month_accessibility_format
            R.id.list_day -> com.zero.common.R.string.picker_day_accessibility_format
            R.id.list_hour -> com.zero.common.R.string.picker_hour_accessibility_format
            R.id.list_minute -> com.zero.common.R.string.picker_minute_accessibility_format
            else -> com.zero.common.R.string.picker_second_accessibility_format
        }
        column.adapter.submitValues(values.map { value ->
            PickerColumnItem(label(value), context.getString(accessibilityFormat, value))
        }, selectedIndex)
        scrollColumnToSelected(column)
    }

    private fun syncColumnPadding(column: PickerColumn) {
        val verticalPadding = ((column.recyclerView.height - column.adapter.itemHeightPx) / 2).coerceAtLeast(0)
        if (column.recyclerView.paddingTop != verticalPadding) {
            column.recyclerView.setPadding(0, verticalPadding, 0, verticalPadding)
        }
    }

    private fun scrollColumnToSelected(column: PickerColumn) {
        column.scrollRequest?.let(column.recyclerView::removeCallbacks)
        val request = Runnable {
            if (!column.recyclerView.isAttachedToWindow) return@Runnable
            syncColumnPadding(column)
            column.layoutManager.scrollToPositionWithOffset(column.selectedIndex, 0)
        }
        column.scrollRequest = request
        column.recyclerView.post(request)
    }

    private fun selectSnappedValue(column: PickerColumn) {
        val snapView = column.snapHelper.findSnapView(column.layoutManager) ?: return
        val position = column.layoutManager.getPosition(snapView)
        selectColumnValue(column, position)
    }

    private fun selectColumnValue(column: PickerColumn, position: Int) {
        if (position !in column.values.indices || position == column.selectedIndex) return
        column.selectedIndex = position
        column.adapter.setSelectedIndex(position)
        if (isBindingColumns) return

        // 只有用户滚动产生的新值才回写状态；联动刷新列时只更新展示，避免递归触发。
        val callback = column.onSelected ?: return
        column.values.getOrNull(position)?.let(callback)
        applyColumnGroupLayout()
    }

    private fun normalizeDateTime() {
        selectedMonth = selectedMonth.coerceIn(monthValues().first(), monthValues().last())
        selectedDay = selectedDay.coerceIn(dayValues().first(), dayValues().last())
        selectedHour = selectedHour.coerceIn(hourValues().first(), hourValues().last())
        selectedMinute = selectedMinute.coerceIn(minuteValues().first(), minuteValues().last())
        selectedSecond = selectedSecond.coerceIn(secondValues().first(), secondValues().last())
    }

    private fun yearValues(): List<Int> {
        val minYear = minCalendar()?.get(Calendar.YEAR)
        val maxYear = maxCalendar()?.get(Calendar.YEAR)
        val start = yearRange?.first ?: minYear ?: (selectedYear - DEFAULT_YEAR_LOOKBACK)
        val end = yearRange?.last ?: maxYear ?: selectedYear
        val normalizedStart = minOf(start, selectedYear)
        val normalizedEnd = maxOf(end, selectedYear)
        return (normalizedStart..normalizedEnd).toList()
    }

    private fun monthValues(): List<Int> {
        if (!showMonthDayColumns()) return (1..12).toList()
        val start = if (selectedYear == minCalendar()?.get(Calendar.YEAR)) {
            minCalendar()?.get(Calendar.MONTH)?.plus(1) ?: 1
        } else {
            1
        }
        val end = if (selectedYear == maxCalendar()?.get(Calendar.YEAR)) {
            maxCalendar()?.get(Calendar.MONTH)?.plus(1) ?: 12
        } else {
            12
        }
        return safeRange(start, end)
    }

    private fun dayValues(): List<Int> {
        if (!showMonthDayColumns()) return (1..31).toList()
        val maxDay = Calendar.getInstance().apply {
            set(Calendar.YEAR, selectedYear)
            set(Calendar.MONTH, selectedMonth - 1)
            set(Calendar.DAY_OF_MONTH, 1)
        }.getActualMaximum(Calendar.DAY_OF_MONTH)

        val start = if (sameYearMonth(minCalendar())) {
            minCalendar()?.get(Calendar.DAY_OF_MONTH) ?: 1
        } else {
            1
        }
        val end = if (sameYearMonth(maxCalendar())) {
            maxCalendar()?.get(Calendar.DAY_OF_MONTH) ?: maxDay
        } else {
            maxDay
        }
        return safeRange(start, end)
    }

    private fun hourValues(): List<Int> {
        if (!showTimeColumns()) return listOf(selectedHour)
        val start = if (sameYearMonthDay(minCalendar())) minCalendar()?.get(Calendar.HOUR_OF_DAY) ?: 0 else 0
        val end = if (sameYearMonthDay(maxCalendar())) maxCalendar()?.get(Calendar.HOUR_OF_DAY) ?: 23 else 23
        return safeRange(start, end)
    }

    private fun minuteValues(): List<Int> {
        if (!showTimeColumns()) return listOf(selectedMinute)
        val start = if (sameYearMonthDayHour(minCalendar())) minCalendar()?.get(Calendar.MINUTE) ?: 0 else 0
        val end = if (sameYearMonthDayHour(maxCalendar())) maxCalendar()?.get(Calendar.MINUTE) ?: 59 else 59
        return safeRange(start, end)
    }

    private fun secondValues(): List<Int> {
        if (!showSecondColumn()) return listOf(selectedSecond)
        val start = if (sameYearMonthDayHourMinute(minCalendar())) minCalendar()?.get(Calendar.SECOND) ?: 0 else 0
        val end = if (sameYearMonthDayHourMinute(maxCalendar())) maxCalendar()?.get(Calendar.SECOND) ?: 59 else 59
        return safeRange(start, end)
    }

    /** 兜底区间有序，杜绝时钟边界倒挂时产出空列表导致 first()/last() 崩溃。 */
    private fun safeRange(start: Int, end: Int): List<Int> = if (start <= end) (start..end).toList() else listOf(end)

    private fun sameYearMonth(calendar: Calendar?): Boolean {
        return calendar != null &&
            selectedYear == calendar.get(Calendar.YEAR) &&
            selectedMonth == calendar.get(Calendar.MONTH) + 1
    }

    private fun sameYearMonthDay(calendar: Calendar?): Boolean {
        return calendar != null && sameYearMonth(calendar) && selectedDay == calendar.get(Calendar.DAY_OF_MONTH)
    }

    private fun sameYearMonthDayHour(calendar: Calendar?): Boolean {
        return calendar != null && sameYearMonthDay(calendar) && selectedHour == calendar.get(Calendar.HOUR_OF_DAY)
    }

    private fun sameYearMonthDayHourMinute(calendar: Calendar?): Boolean {
        return calendar != null && sameYearMonthDayHour(calendar) && selectedMinute == calendar.get(Calendar.MINUTE)
    }

    private fun buildSelectedCalendar(): Calendar {
        return Calendar.getInstance().apply {
            timeInMillis = initialCalendar.timeInMillis
            // 不显示日期列时这三个值就是初始日期，或日期 chip 换过的那一天。
            set(Calendar.YEAR, selectedYear)
            set(Calendar.MONTH, selectedMonth - 1)
            set(Calendar.DAY_OF_MONTH, selectedDay)
            if (showTimeColumns()) {
                set(Calendar.HOUR_OF_DAY, selectedHour)
                set(Calendar.MINUTE, selectedMinute)
                set(Calendar.SECOND, if (showSecondColumn()) selectedSecond else 0)
            } else {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
            }
            set(Calendar.MILLISECOND, 0)
        }
    }

    private fun minCalendar(): Calendar? = effectiveMinTime?.let(::calendarOf)

    private fun maxCalendar(): Calendar? = effectiveMaxTime?.let(::calendarOf)

    private fun calendarOf(time: Long): Calendar {
        return Calendar.getInstance().apply {
            timeInMillis = time
            set(Calendar.MILLISECOND, 0)
        }
    }

    private fun clamp(time: Long): Long {
        val min = effectiveMinTime
        val max = effectiveMaxTime
        return when {
            min != null && time < min -> min
            max != null && time > max -> max
            else -> time
        }
    }

    /** 面板视图销毁时撤掉尚未执行的滚动请求。 */
    fun release() {
        listOf(yearColumn, monthColumn, dayColumn, hourColumn, minuteColumn, secondColumn).forEach { column ->
            column.scrollRequest?.let(column.recyclerView::removeCallbacks)
            column.scrollRequest = null
        }
    }

    private data class PickerColumn(
        val recyclerView: RecyclerView,
        val layoutManager: LinearLayoutManager,
        val adapter: PickerColumnAdapter,
        val snapHelper: LinearSnapHelper,
        var values: List<Int> = emptyList(),
        var selectedIndex: Int = 0,
        var lastHapticIndex: Int = 0,
        var isSelecting: Boolean = false,
        var scrollRequest: Runnable? = null,
        var onSelected: ((Int) -> Unit)? = null
    )

    private data class PickerColumnItem(val label: String, val accessibilityLabel: String)

    private class PickerColumnAdapter(
        viewContext: Context
    ) : BaseQuickAdapter<PickerColumnItem, PickerColumnAdapter.ViewHolder>() {

        private var selectedIndex: Int = 0
        private val measurementLabel = TextView(viewContext).apply {
            // 离屏测量也要提供布局参数；首次 measure 后再次 setText 会由 TextView 读取宽高策略。
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            TextViewCompat.setTextAppearance(this, com.zero.common.R.style.TextAppearance_BabyCare_Body1)
            includeFontPadding = false
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        private val minimumTouch = viewContext.resources.getDimensionPixelSize(com.zero.common.R.dimen.min_touch_target)
        private val textPadding = viewContext.resources.getDimensionPixelSize(com.zero.common.R.dimen.content_gap_small)
        var itemHeightPx = max(minimumTouch, measurementLabel.lineHeight + textPadding * 2)
            private set
        private var labels: List<String> = emptyList()

        fun preferredWidthPx(): Int = max(minimumTouch,
            ceil(labels.maxOfOrNull { measurementLabel.paint.measureText(it) } ?: 0f).toInt() + textPadding * 2)

        fun requiredHeightPx(width: Int): Int {
            measurementLabel.text = labels.maxByOrNull { measurementLabel.paint.measureText(it) }.orEmpty()
            measurementLabel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            return max(minimumTouch, measurementLabel.measuredHeight + textPadding * 2)
        }

        fun updateItemHeight(recyclerView: RecyclerView, height: Int) {
            if (itemHeightPx == height) return
            itemHeightPx = height
            if (itemCount <= 0) return
            // 避免在 RecyclerView 布局阶段同步 notifyItemRangeChanged 触发 IllegalStateException。
            if (recyclerView.isComputingLayout) {
                recyclerView.post { if (itemCount > 0) notifyItemRangeChanged(0, itemCount) }
            } else {
                notifyItemRangeChanged(0, itemCount)
            }
        }

        private val primaryColor = viewContext.getThemeColor(com.zero.common.R.attr.colorTextPrimary)
        private val secondaryColor = viewContext.getThemeColor(com.zero.common.R.attr.colorTextSecondary)
        private val hintColor = viewContext.getThemeColor(com.zero.common.R.attr.colorTextHint)

        fun submitValues(values: List<PickerColumnItem>, selectedIndex: Int) {
            this.selectedIndex = selectedIndex
            this.labels = values.map { it.label }
            submitList(values)
        }

        fun setSelectedIndex(index: Int) {
            val oldIndex = selectedIndex
            selectedIndex = index
            if (oldIndex in items.indices) notifyItemChanged(oldIndex)
            if (index in items.indices) notifyItemChanged(index)
        }

        override fun onCreateViewHolder(context: Context, parent: ViewGroup, viewType: Int): ViewHolder {
            val textView = object : AppCompatTextView(context) {
                override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(info)
                    // RecyclerView 有待处理更新时会跳过原 delegate；数值自身必须始终保留单选语义。
                    info.className = android.widget.RadioButton::class.java.name
                    info.isCheckable = true
                    info.isChecked = isSelected
                }
            }.apply {
                gravity = Gravity.CENTER
                includeFontPadding = false
                TextViewCompat.setTextAppearance(this, com.zero.common.R.style.TextAppearance_BabyCare_Body1)
                isFocusable = true
                layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    itemHeightPx
                )
            }
            return ViewHolder(textView)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int, item: PickerColumnItem?) {
            val distance = abs(position - selectedIndex)
            val isSelected = distance == 0
            if (holder.textView.layoutParams.height != itemHeightPx) {
                holder.textView.layoutParams = holder.textView.layoutParams.apply { height = itemHeightPx }
            }
            holder.textView.isSelected = isSelected
            holder.textView.text = item?.label.orEmpty()
            holder.textView.contentDescription = item?.accessibilityLabel
            holder.textView.setTextColor(
                when {
                    isSelected -> primaryColor
                    distance == 1 -> secondaryColor
                    else -> hintColor
                }
            )
            holder.textView.typeface = Typeface.create(
                if (isSelected) "sans-serif-medium" else "sans-serif",
                Typeface.NORMAL
            )
        }

        class ViewHolder(val textView: TextView) : RecyclerView.ViewHolder(textView)
    }

    private companion object {
        const val DEFAULT_YEAR_LOOKBACK = 20
        const val VISIBLE_ITEM_COUNT = 3
        const val MINUTE_MS = 60_000L
    }
}
