package com.zero.components.widget

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.content.ContextCompat
import androidx.core.content.res.use
import com.zero.components.R

/**
 * 类别图标：浅底圆形里画类别色的线条图形（喂养、睡眠、尿布……）。
 *
 * - 9 个类别色只用在这里和图表上，不随主题色变化；类别同时靠图形和文字区分，颜色只是辅助。
 * - 圆的大小由布局决定：列表用 `@dimen/category_icon_list`（32dp），面板用 `@dimen/category_icon_panel`（44dp）；
 *   线条图形分别是 18dp / 22dp，小于 40dp 的圆按列表规格处理。
 * - 默认是装饰图：所在行已有类别文字，读屏不单独读图标；单独出现时由调用方设置 contentDescription。
 */
class CategoryIconView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : AppCompatImageView(context, attrs, defStyleAttr) {

    /** 类别色调：前景是线条色，背景是浅底圆形色，深色模式各有一套值。 */
    enum class Tone(@ColorRes val foreground: Int, @ColorRes val background: Int) {
        FEEDING(com.zero.common.R.color.category_feeding, com.zero.common.R.color.category_feeding_bg),
        SLEEP(com.zero.common.R.color.category_sleep, com.zero.common.R.color.category_sleep_bg),
        DIAPER(com.zero.common.R.color.category_diaper, com.zero.common.R.color.category_diaper_bg),
        CARE(com.zero.common.R.color.category_care, com.zero.common.R.color.category_care_bg),
        ACTIVITY(com.zero.common.R.color.category_activity, com.zero.common.R.color.category_activity_bg),
        HEALTH(com.zero.common.R.color.category_health, com.zero.common.R.color.category_health_bg),
        GROWTH(com.zero.common.R.color.category_growth, com.zero.common.R.color.category_growth_bg),
        MILESTONE(com.zero.common.R.color.category_milestone, com.zero.common.R.color.category_milestone_bg),
        OTHER(com.zero.common.R.color.category_other, com.zero.common.R.color.category_other_bg)
    }

    private val circle = GradientDrawable().apply { shape = GradientDrawable.OVAL }
    private val listGlyph = resources.getDimensionPixelSize(com.zero.common.R.dimen.category_glyph_list)
    private val panelGlyph = resources.getDimensionPixelSize(com.zero.common.R.dimen.category_glyph_panel)
    private val panelThreshold = resources.getDimensionPixelSize(com.zero.common.R.dimen.category_icon_list) +
        (resources.getDimensionPixelSize(com.zero.common.R.dimen.category_icon_panel) -
            resources.getDimensionPixelSize(com.zero.common.R.dimen.category_icon_list)) / 2

    var tone: Tone = Tone.OTHER
        set(value) {
            field = value
            applyTone()
        }

    init {
        scaleType = ScaleType.FIT_CENTER
        background = circle
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        context.obtainStyledAttributes(attrs, R.styleable.CategoryIconView, defStyleAttr, 0).use { array ->
            val index = array.getInt(R.styleable.CategoryIconView_categoryTone, Tone.OTHER.ordinal)
            tone = Tone.entries[index.coerceIn(0, Tone.entries.size - 1)]
        }
        applyTone()
    }

    /** 同时设置类别色调与线条图形。 */
    fun bind(tone: Tone, @DrawableRes glyph: Int) {
        this.tone = tone
        setImageResource(glyph)
    }

    override fun setContentDescription(contentDescription: CharSequence?) {
        super.setContentDescription(contentDescription)
        importantForAccessibility = if (contentDescription.isNullOrEmpty()) {
            IMPORTANT_FOR_ACCESSIBILITY_NO
        } else {
            IMPORTANT_FOR_ACCESSIBILITY_YES
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // 线条图形固定两档大小，用内边距把它放在圆心。
        val glyph = if (minOf(w, h) >= panelThreshold) panelGlyph else listGlyph
        val horizontal = ((w - glyph) / 2).coerceAtLeast(0)
        val vertical = ((h - glyph) / 2).coerceAtLeast(0)
        setPadding(horizontal, vertical, horizontal, vertical)
    }

    private fun applyTone() {
        circle.setColor(ContextCompat.getColor(context, tone.background))
        imageTintList = ColorStateList.valueOf(ContextCompat.getColor(context, tone.foreground))
    }
}
