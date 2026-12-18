package com.zero.components.widget

import android.content.Context
import android.content.res.ColorStateList
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.res.use
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.google.android.material.materialswitch.MaterialSwitch
import com.zero.common.ext.getThemeColor
import com.zero.common.ext.getThemeDrawable
import com.zero.components.R
import com.zero.components.motion.BabyCareHaptics

/**
 * 分组列表的一行：图标 · 标题（副标题）· 值 · 行尾，用在抽屉、设置、备份这类导航和开关列表里。
 * 表单里「标签 · 值」的选择 / 输入行用 [FormRowView]。
 *
 * - 图标默认中性灰（二级文字色），只表示「这是什么」；主题色留给可点的强调和选中态。
 * - [Accessory.TOGGLE]：整行就是开关，点哪里都切换，读屏读作开关；里面的 MaterialSwitch 只负责显示。
 * - [isCurrent]：当前所在的入口（如抽屉里的「今天」）用选中底配强调字，不用描边。
 *
 * 行本身透明，按压水波纹画在前景，放进 [GroupedInsetDecoration] 的分组卡片里使用。
 */
class ListRowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    enum class Accessory { NONE, CHEVRON, CHECK, TOGGLE }

    private val iconView: ImageView
    private val titleView: TextView
    private val subtitleView: TextView
    private val valueView: TextView
    private val valueBelowView: TextView
    private val chevronView: ImageView
    private val checkView: ImageView
    private val switchView: MaterialSwitch

    var accessory: Accessory = Accessory.NONE
        set(value) {
            field = value
            chevronView.visibility = if (value == Accessory.CHEVRON) View.VISIBLE else View.GONE
            checkView.visibility = if (value == Accessory.CHECK) View.VISIBLE else View.GONE
            switchView.visibility = if (value == Accessory.TOGGLE) View.VISIBLE else View.GONE
        }

    /** 开关行的状态；改它不会触发 [onCheckedChange]。 */
    var isChecked: Boolean
        get() = switchView.isChecked
        set(value) {
            switchView.isChecked = value
        }

    /** 用户点开关行后回调新状态。 */
    var onCheckedChange: ((Boolean) -> Unit)? = null

    /** 只展示、不可点的行（如睡眠的分段明细）：不画水波纹，读屏把整行当一段文字读，不当按钮。 */
    var isStatic: Boolean = false
        set(value) {
            field = value
            isClickable = !value
            isFocusable = !value
            ViewCompat.setScreenReaderFocusable(this, value)
            foreground = if (value) null else context.getThemeDrawable(android.R.attr.selectableItemBackground)
        }

    /** 当前所在入口：选中底 + 强调字。 */
    var isCurrent: Boolean = false
        set(value) {
            field = value
            renderCurrent()
        }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = resources.getDimensionPixelSize(com.zero.common.R.dimen.list_row_min_height)
        LayoutInflater.from(context).inflate(R.layout.view_list_row, this, true)
        iconView = findViewById(R.id.list_row_icon)
        titleView = findViewById(R.id.list_row_title)
        subtitleView = findViewById(R.id.list_row_subtitle)
        valueView = findViewById(R.id.list_row_value)
        valueBelowView = findViewById(R.id.list_row_value_below)
        chevronView = findViewById(R.id.list_row_chevron)
        checkView = findViewById(R.id.list_row_check)
        switchView = findViewById(R.id.list_row_switch)
        val horizontalPadding = resources.getDimensionPixelSize(com.zero.common.R.dimen.page_horizontal_padding)
        setPaddingRelative(horizontalPadding, 0, horizontalPadding, 0)
        foreground = context.getThemeDrawable(android.R.attr.selectableItemBackground)
        isClickable = true
        isFocusable = true

        context.obtainStyledAttributes(attrs, R.styleable.ListRowView, defStyleAttr, 0).use { array ->
            array.getResourceId(R.styleable.ListRowView_rowIcon, 0).takeIf { it != 0 }?.let(::setIcon)
            title = array.getText(R.styleable.ListRowView_rowTitle)
            subtitle = array.getText(R.styleable.ListRowView_rowSubtitle)
            value = array.getText(R.styleable.ListRowView_rowValue)
            accessory = Accessory.entries[array.getInt(R.styleable.ListRowView_rowAccessory, 0)]
        }

        ViewCompat.setAccessibilityDelegate(this, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                when (accessory) {
                    Accessory.TOGGLE -> {
                        info.className = android.widget.Switch::class.java.name
                        info.isCheckable = true
                        info.isChecked = switchView.isChecked
                    }
                    Accessory.CHECK -> {
                        info.isCheckable = true
                        info.isChecked = true
                    }
                    else -> if (!isStatic) info.className = android.widget.Button::class.java.name
                }
                if (isCurrent) info.isSelected = true
            }
        })
    }

    var title: CharSequence?
        get() = titleView.text
        set(value) {
            titleView.text = value
        }

    var subtitle: CharSequence?
        get() = subtitleView.text
        set(value) {
            subtitleView.text = value
            subtitleView.visibility = if (value.isNullOrEmpty()) View.GONE else View.VISIBLE
        }

    /**
     * 行尾的值。行尾最宽 adaptive_trailing_content_min_width，一行放不下（大字号下的「20:00–07:00」）时
     * 改放在标题下面整行显示；行尾宽度是固定上限、和行宽无关，所以设值时量一次文字宽度就能决定。
     */
    var value: CharSequence?
        get() = valueView.text
        set(value) {
            valueView.text = value
            valueBelowView.text = value
            val fitsTrailing = value.isNullOrEmpty() ||
                valueView.paint.measureText(value, 0, value.length) <= valueView.maxWidth
            valueView.visibility = if (!value.isNullOrEmpty() && fitsTrailing) View.VISIBLE else View.GONE
            valueBelowView.visibility = if (!fitsTrailing) View.VISIBLE else View.GONE
        }

    /** 是否显示了行首图标，供 GroupLayout 自动对齐文本起始分隔线。 */
    val hasLeadingIcon: Boolean get() = iconView.visibility == View.VISIBLE

    fun setIcon(@DrawableRes iconRes: Int) {
        if (iconRes == 0) {
            iconView.visibility = View.GONE
        } else {
            iconView.setImageResource(iconRes)
            iconView.visibility = View.VISIBLE
        }
    }

    override fun performClick(): Boolean {
        if (accessory == Accessory.TOGGLE && isEnabled) {
            switchView.isChecked = !switchView.isChecked
            BabyCareHaptics.perform(
                this,
                if (switchView.isChecked) BabyCareHaptics.Moment.TOGGLE_ON else BabyCareHaptics.Moment.TOGGLE_OFF
            )
            onCheckedChange?.invoke(switchView.isChecked)
        }
        return super.performClick()
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        // 不可用时整行变淡，开关一起变灰，读屏读出「已停用」。
        alpha = if (enabled) 1f else DISABLED_ALPHA
        switchView.isEnabled = enabled
    }

    private fun renderCurrent() {
        if (isCurrent) {
            setBackgroundColor(context.getThemeColor(com.zero.common.R.attr.colorBrandContainer))
            val accent = context.getThemeColor(com.zero.common.R.attr.colorBrandForeground)
            titleView.setTextColor(accent)
            iconView.imageTintList = ColorStateList.valueOf(accent)
        } else {
            background = null
            titleView.setTextColor(context.getThemeColor(com.zero.common.R.attr.colorTextPrimary))
            iconView.imageTintList = ColorStateList.valueOf(context.getThemeColor(com.zero.common.R.attr.colorTextSecondary))
        }
    }

    private companion object {
        const val DISABLED_ALPHA = 0.38f
    }
}
