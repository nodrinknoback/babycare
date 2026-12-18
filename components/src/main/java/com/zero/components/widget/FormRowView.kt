package com.zero.components.widget

import android.content.Context
import android.text.InputType
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.use
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.zero.common.ext.getThemeColor
import com.zero.common.ext.getThemeDrawable
import com.zero.components.R

/**
 * 表单行：左标签、右数值，替换「假输入框」EditText 和原生 Spinner。
 *
 * - [Mode.SELECT]：右侧显示当前值和箭头，整行可点，由调用方打开选项面板或日期面板。
 * - [Mode.INPUT]：右侧是无边框输入框，点整行任何位置都会聚焦并弹出键盘。
 * - 错误用 [setError] 写在行下（危险色），读屏会主动朗读；大字号放不下时标签和值上下排列。
 *
 * 行本身透明，放进 [GroupedInsetDecoration] 的分组卡片或普通卡片里使用。
 */
class FormRowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    enum class Mode { SELECT, INPUT }

    private val labelView: TextView
    private val valueView: TextView
    private val inputView: EditText
    private val chevronView: ImageView
    private val suffixView: TextView
    private val errorView: TextView

    var mode: Mode = Mode.SELECT
        private set

    /** 未填写时在值的位置显示的提示（选择行用三级文字色，输入行就是输入框的 hint）。 */
    var hint: CharSequence? = null
        set(value) {
            field = value
            inputView.hint = value
            renderValue()
        }

    /**
     * 输入行紧跟在数字后面的单位（如 kg、cm）：有值或正在输入时显示，空着时只显示占位文字，不出现「未填写 kg」。
     * 读屏不单独读它，页面把单位写进标签里。声明在 init 之前：init 里会给它赋值，放在后面会被初始值覆盖。
     */
    var suffix: CharSequence? = null
        set(value) {
            field = value
            renderSuffix()
        }

    private var selectValue: CharSequence? = null

    init {
        orientation = VERTICAL
        LayoutInflater.from(context).inflate(R.layout.view_form_row, this, true)
        labelView = findViewById(R.id.form_row_label)
        valueView = findViewById(R.id.form_row_value)
        inputView = findViewById(R.id.form_row_input)
        chevronView = findViewById(R.id.form_row_chevron)
        suffixView = findViewById(R.id.form_row_suffix)
        // 单位跟着内容和焦点显隐；用 addTextChangedListener 与焦点监听，不占用页面自己的监听。
        inputView.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) = renderSuffix()
        })
        inputView.onFocusChangeListener = OnFocusChangeListener { _, _ -> renderSuffix() }
        errorView = findViewById(R.id.form_row_error)
        val horizontalPadding = resources.getDimensionPixelSize(com.zero.common.R.dimen.page_horizontal_padding)
        setPaddingRelative(horizontalPadding, 0, horizontalPadding, 0)
        foreground = context.getThemeDrawable(android.R.attr.selectableItemBackground)
        inputView.id = View.generateViewId()
        labelView.labelFor = inputView.id
        ViewCompat.setAccessibilityLiveRegion(errorView, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)

        context.obtainStyledAttributes(attrs, R.styleable.FormRowView, defStyleAttr, 0).use { array ->
            labelView.text = array.getText(R.styleable.FormRowView_formLabel)
            hint = array.getText(R.styleable.FormRowView_formHint)
            val modeIndex = array.getInt(R.styleable.FormRowView_formMode, Mode.SELECT.ordinal)
            setMode(Mode.entries[modeIndex])
            inputView.inputType = array.getInt(
                R.styleable.FormRowView_android_inputType,
                InputType.TYPE_CLASS_TEXT
            )
            inputView.imeOptions = array.getInt(
                R.styleable.FormRowView_android_imeOptions,
                EditorInfo.IME_ACTION_DONE
            )
            val maxLength = array.getInt(R.styleable.FormRowView_android_maxLength, -1)
            if (maxLength > 0) inputView.filters = arrayOf(android.text.InputFilter.LengthFilter(maxLength))
            array.getText(R.styleable.FormRowView_formValue)?.let { value = it }
            suffix = array.getText(R.styleable.FormRowView_formSuffix)
        }

        ViewCompat.setAccessibilityDelegate(this, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                // 选择行读作按钮；输入行由输入框自己承担焦点，整行只负责把点击转给输入框。
                if (mode == Mode.SELECT) info.className = android.widget.Button::class.java.name
            }
        })
    }

    /** 标签文案。 */
    var label: CharSequence?
        get() = labelView.text
        set(value) {
            labelView.text = value
        }

    /** 当前值：选择行是显示文字，输入行是输入框内容。 */
    var value: CharSequence?
        get() = if (mode == Mode.INPUT) inputView.text else selectValue
        set(value) {
            if (mode == Mode.INPUT) {
                if (inputView.text?.toString() != value?.toString()) inputView.setText(value)
            } else {
                selectValue = value
                renderValue()
            }
        }

    /** 输入行的输入框；选择行也能拿到，但处于隐藏状态。 */
    val editText: EditText get() = inputView

    fun setMode(newMode: Mode) {
        mode = newMode
        val input = newMode == Mode.INPUT
        inputView.visibility = if (input) View.VISIBLE else View.GONE
        valueView.visibility = if (input) View.GONE else View.VISIBLE
        chevronView.visibility = if (input) View.GONE else View.VISIBLE
        isClickable = true
        isFocusable = !input
        if (input) {
            // 点到行的空白处也聚焦输入框，再弹键盘。
            super.setOnClickListener { focusInput() }
        } else {
            // 从 INPUT 切回 SELECT 时清掉内部聚焦监听，避免点击空选择行误弹键盘。
            super.setOnClickListener(null)
        }
        renderValue()
        renderSuffix()
    }

    private fun renderSuffix() {
        suffixView.text = suffix
        val active = !inputView.text.isNullOrEmpty() || inputView.hasFocus()
        suffixView.visibility = if (mode == Mode.INPUT && !suffix.isNullOrEmpty() && active) View.VISIBLE else View.GONE
    }

    /** 选择行的点击；输入行忽略，点击由行内部处理成聚焦输入框。 */
    override fun setOnClickListener(listener: OnClickListener?) {
        if (mode == Mode.INPUT) return
        super.setOnClickListener(listener)
    }

    /** 在行下显示错误（危险色）；传 null 清除。 */
    fun setError(message: CharSequence?) {
        errorView.text = message
        errorView.visibility = if (message.isNullOrEmpty()) View.GONE else View.VISIBLE
    }

    private fun renderValue() {
        if (mode == Mode.INPUT) return
        val current = selectValue
        if (current.isNullOrEmpty()) {
            valueView.text = hint
            valueView.setTextColor(context.getThemeColor(com.zero.common.R.attr.colorTextHint))
        } else {
            valueView.text = current
            valueView.setTextColor(context.getThemeColor(com.zero.common.R.attr.colorTextSecondary))
        }
    }

    private fun focusInput() {
        inputView.requestFocus()
        inputView.setSelection(inputView.text?.length ?: 0)
        context.getSystemService(InputMethodManager::class.java)
            ?.showSoftInput(inputView, InputMethodManager.SHOW_IMPLICIT)
    }
}
