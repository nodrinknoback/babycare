package com.zero.components.widget

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.res.use
import androidx.core.view.ViewCompat
import com.zero.common.ext.getThemeColor
import com.zero.components.R

/**
 * 状态提示条：卡片底 + 状态色图标与文字 + 可选的一个动作，用于「计时待核对」这类需要用户处理但不打断的提醒。
 *
 * - 只有提醒、危险两种语气，颜色来自 `?attr/colorWarning` / `?attr/colorDanger`；图标形状和文字一起表达含义，不只靠颜色。
 * - 出现时读屏会主动朗读（polite 实时区域）。
 */
class StatusBannerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    enum class Tone { WARNING, DANGER }

    private val iconView: ImageView
    private val textView: TextView
    private val actionButton: Button

    var tone: Tone = Tone.WARNING
        set(value) {
            field = value
            applyTone()
        }

    var text: CharSequence?
        get() = textView.text
        set(value) {
            textView.text = value
        }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        LayoutInflater.from(context).inflate(R.layout.view_status_banner, this, true)
        iconView = findViewById(R.id.status_banner_icon)
        textView = findViewById(R.id.status_banner_text)
        actionButton = findViewById(R.id.status_banner_action)

        val horizontal = resources.getDimensionPixelSize(com.zero.common.R.dimen.card_padding)
        val vertical = resources.getDimensionPixelSize(com.zero.common.R.dimen.content_gap_large)
        setPaddingRelative(horizontal, vertical, resources.getDimensionPixelSize(com.zero.common.R.dimen.content_gap_medium), vertical)
        minimumHeight = resources.getDimensionPixelSize(com.zero.common.R.dimen.list_row_min_height)
        background = GradientDrawable().apply {
            setColor(context.getThemeColor(com.zero.common.R.attr.colorSurface))
            cornerRadius = resources.getDimension(com.zero.common.R.dimen.radius_group)
        }
        ViewCompat.setAccessibilityLiveRegion(textView, ViewCompat.ACCESSIBILITY_LIVE_REGION_POLITE)

        context.obtainStyledAttributes(attrs, R.styleable.StatusBannerView, defStyleAttr, 0).use { array ->
            tone = Tone.entries[array.getInt(R.styleable.StatusBannerView_bannerTone, 0).coerceIn(0, Tone.entries.size - 1)]
            textView.text = array.getText(R.styleable.StatusBannerView_bannerText)
            array.getText(R.styleable.StatusBannerView_bannerActionText)?.let { setAction(it, null) }
        }
        applyTone()
    }

    /** 设置唯一的动作；actionText 为空时隐藏按钮。 */
    fun setAction(actionText: CharSequence?, onAction: (() -> Unit)?) {
        actionButton.text = actionText
        actionButton.visibility = if (actionText.isNullOrEmpty()) View.GONE else View.VISIBLE
        actionButton.setOnClickListener(onAction?.let { action -> OnClickListener { action() } })
    }

    fun setIcon(@DrawableRes iconRes: Int) {
        iconView.setImageResource(iconRes)
    }

    private fun applyTone() {
        val color = context.getThemeColor(
            if (tone == Tone.DANGER) com.zero.common.R.attr.colorDanger else com.zero.common.R.attr.colorWarning
        )
        iconView.imageTintList = ColorStateList.valueOf(color)
        textView.setTextColor(color)
    }
}
