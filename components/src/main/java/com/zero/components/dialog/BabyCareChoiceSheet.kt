package com.zero.components.dialog

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.widget.TextViewCompat
import com.zero.common.ext.getThemeColor
import com.zero.common.ext.getThemeDrawable
import com.zero.components.R
import com.zero.components.motion.BabyCareHaptics
import kotlin.math.max

/**
 * 单选面板的一个选项：value 交给业务层，label 是已本地化的展示文案。
 * @property swatchColor 可选色块圆点颜色（如主题色选项）
 * @property secondarySwatchColor 可选第二色，提供时画对半双色圆点（如「跟随性别」海蓝/玫瑰）
 */
data class ChoiceOption<T>(
    val value: T,
    val label: String,
    @param:ColorInt val swatchColor: Int? = null,
    @param:ColorInt val secondarySwatchColor: Int? = null
)

/**
 * 单选面板：分组列表式的选项，标签靠起始边，选中项加粗并在行尾打勾。
 *
 * - 默认模式点「确定」提交（用于性别、血型、单位、去重时间窗、导入方式等）。
 * - [instantSelect] 为 true 时隐藏「确定」，点选即刻生效并收起（如主题色、深色模式等即时预览设置）。
 * - 取消回调只在点「取消」时触发，返回键、点外部和下拉关闭只触发 [BabyCareDialogHandle.setOnDismissListener]。
 */
class BabyCareChoiceSheet<T> : BabyCareSheet() {

    private class Spec<T>(
        val title: String,
        val options: List<ChoiceOption<T>>,
        val onSelected: (T) -> Unit,
        val onCancel: (() -> Unit)?,
        val instantSelect: Boolean
    )

    private class OptionRowViews(
        val row: LinearLayout,
        val label: TextView,
        val check: ImageView
    )

    private var spec: Spec<T>? = null
    private var selectedIndex = 0
    private val rowViews = mutableListOf<OptionRowViews>()

    override fun hasContent(): Boolean = spec != null

    override fun onCreateSheetView(inflater: LayoutInflater, container: ViewGroup): View =
        inflater.inflate(R.layout.sheet_babycare_choice, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val spec = spec ?: return
        val container = view.findViewById<LinearLayout>(R.id.option_container)
        rowViews.clear()
        ViewCompat.setAccessibilityPaneTitle(container, spec.title)
        protectFromSheetDrag(view.findViewById(R.id.choice_scroll))
        bindHeader(view, spec.title, spec.onCancel) {
            spec.options.getOrNull(selectedIndex)?.value?.let(spec.onSelected)
        }
        if (spec.instantSelect) {
            view.findViewById<View>(R.id.tv_confirm).visibility = View.INVISIBLE
        }
        spec.options.forEachIndexed { index, item ->
            container.addView(createOptionRow(container.context, index, item, index == spec.options.lastIndex, spec))
        }
    }

    override fun onDestroyView() {
        rowViews.clear()
        super.onDestroyView()
    }

    private fun createOptionRow(
        context: Context,
        index: Int,
        item: ChoiceOption<T>,
        isLast: Boolean,
        spec: Spec<T>
    ): View {
        val isSelected = index == selectedIndex
        val resources = context.resources
        val horizontalPadding = resources.getDimensionPixelSize(com.zero.common.R.dimen.page_horizontal_padding)
        val verticalPadding = resources.getDimensionPixelSize(com.zero.common.R.dimen.content_gap_large)
        val gap = resources.getDimensionPixelSize(com.zero.common.R.dimen.icon_text_gap)
        val iconSize = resources.getDimensionPixelSize(com.zero.common.R.dimen.icon_size_standard)
        val swatchSize = resources.getDimensionPixelSize(com.zero.common.R.dimen.dp_20)
        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = resources.getDimensionPixelSize(com.zero.common.R.dimen.list_row_min_height)
            setPaddingRelative(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding)
            isClickable = true
            isFocusable = true
            this.isSelected = isSelected
            foreground = context.getThemeDrawable(android.R.attr.selectableItemBackground)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                if (spec.instantSelect) {
                    BabyCareHaptics.perform(this, BabyCareHaptics.Moment.SEGMENT_TICK)
                    selectedIndex = index
                    refreshSelection()
                    dismiss()
                    spec.onSelected(item.value)
                    return@setOnClickListener
                }
                if (selectedIndex == index) return@setOnClickListener
                BabyCareHaptics.perform(this, BabyCareHaptics.Moment.SEGMENT_TICK)
                selectedIndex = index
                // 保留原节点，读屏焦点不会因重建整张选项列表而跳回页首。
                refreshSelection()
            }
        }
        ViewCompat.setAccessibilityDelegate(row, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = android.widget.RadioButton::class.java.name
                info.text = item.label
                info.isCheckable = true
                info.isChecked = index == selectedIndex
            }
        })

        item.swatchColor?.let { primaryColor ->
            row.addView(ColorSwatchView(context, primaryColor, item.secondarySwatchColor).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                layoutParams = LinearLayout.LayoutParams(swatchSize, swatchSize).apply {
                    marginEnd = gap
                }
            })
        }

        val labelView = TextView(context).apply {
            text = item.label
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            TextViewCompat.setTextAppearance(this, com.zero.common.R.style.TextAppearance_BabyCare_Body1)
            typeface = optionTypeface(isSelected)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = gap
            }
        }
        row.addView(labelView)

        val checkView = AppCompatImageView(context).apply {
            visibility = if (isSelected) View.VISIBLE else View.INVISIBLE
            setImageResource(com.zero.common.R.drawable.ic_sym_check)
            imageTintList = ColorStateList.valueOf(context.getThemeColor(com.zero.common.R.attr.colorBrandForeground))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = null
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
        }
        row.addView(checkView)
        rowViews += OptionRowViews(row, labelView, checkView)

        wrapper.addView(row)
        if (!isLast) {
            // 分隔线从文字起始处开始，只作装饰。
            val dividerInset = if (item.swatchColor != null) horizontalPadding + swatchSize + gap else horizontalPadding
            wrapper.addView(View(context).apply {
                setBackgroundColor(context.getThemeColor(com.zero.common.R.attr.colorSeparator))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    max(1, resources.getDimensionPixelSize(com.zero.common.R.dimen.separator_width))
                ).apply {
                    marginStart = dividerInset
                }
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
        }
        return wrapper
    }

    /** 选中项用中等字重，和对勾一起表达选中，不只靠颜色。 */
    private fun optionTypeface(selected: Boolean): Typeface =
        Typeface.create(if (selected) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)

    private fun refreshSelection() {
        rowViews.forEachIndexed { index, views ->
            val selected = index == selectedIndex
            views.label.typeface = optionTypeface(selected)
            views.check.visibility = if (selected) View.VISIBLE else View.INVISIBLE
            views.row.isSelected = selected
        }
    }

    /** 单色或对半双色圆形色块，带 0.5dp 描边确保浅色/深色模式下边界都清晰。 */
    private class ColorSwatchView(
        context: Context,
        @ColorInt primaryColor: Int,
        @ColorInt private val secondaryColor: Int?
    ) : View(context) {
        private val primaryPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = primaryColor }
        private val secondaryPaint = secondaryColor?.let { Paint(Paint.ANTI_ALIAS_FLAG).apply { color = it } }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = max(1f, resources.getDimension(com.zero.common.R.dimen.separator_width))
            color = context.getThemeColor(com.zero.common.R.attr.colorSeparator)
        }
        private val arcBounds = RectF()

        override fun onDraw(canvas: Canvas) {
            val inset = borderPaint.strokeWidth / 2f
            arcBounds.set(inset, inset, width - inset, height - inset)
            if (secondaryPaint == null) {
                canvas.drawOval(arcBounds, primaryPaint)
            } else {
                // 对半斜切双色圆点（-135° 到 45° 为主色，其余为副色）
                canvas.drawArc(arcBounds, -135f, 180f, true, primaryPaint)
                canvas.drawArc(arcBounds, 45f, 180f, true, secondaryPaint)
            }
            canvas.drawOval(arcBounds, borderPaint)
        }
    }

    companion object {

        /**
         * 弹出单选面板。[selectedValue] 不在选项里时默认选中第一项。
         *
         * @param context 页面或 Activity 的 Context，面板挂在它所属 Activity 上
         * @param instantSelect 为 true 时点选项直接生效并关闭面板（无需二次点「确定」）
         */
        fun <T> show(
            context: Context,
            title: String,
            options: List<ChoiceOption<T>>,
            selectedValue: T? = null,
            onSelected: (T) -> Unit,
            onCancel: (() -> Unit)? = null,
            instantSelect: Boolean = false
        ): BabyCareDialogHandle {
            val sheet = BabyCareChoiceSheet<T>()
            sheet.spec = Spec(title, options, onSelected, onCancel, instantSelect)
            sheet.selectedIndex = options.indexOfFirst { it.value == selectedValue }.coerceAtLeast(0)
            sheet.showIn(context)
            return sheet
        }
    }
}
