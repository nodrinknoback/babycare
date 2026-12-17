package com.zero.babycare.statistics.widget

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import androidx.annotation.ColorInt
import androidx.annotation.StyleRes
import androidx.core.content.res.use

/**
 * 自绘图表的文字画笔：字号和字体取自 TextAppearance.BabyCare.*，跟随系统字号设置；数字用等宽数字，
 * 刻度和气泡里的数字不会因为位数变化左右跳。
 */
internal fun Context.chartTextPaint(@StyleRes style: Int, @ColorInt color: Int): TextPaint {
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    obtainStyledAttributes(style, androidx.appcompat.R.styleable.TextAppearance).use { appearance ->
        paint.textSize = appearance.getDimension(
            androidx.appcompat.R.styleable.TextAppearance_android_textSize, paint.textSize
        )
        paint.typeface = Typeface.create(
            appearance.getString(androidx.appcompat.R.styleable.TextAppearance_android_fontFamily),
            appearance.getInt(androidx.appcompat.R.styleable.TextAppearance_android_textStyle, Typeface.NORMAL)
        )
    }
    paint.color = color
    paint.fontFeatureSettings = "tnum"
    return paint
}

internal fun fillPaint(@ColorInt color: Int): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

/** 文字基线：让一行文字在 [top] 到 [top] + 字高 之间垂直居中。 */
internal fun TextPaint.baselineBelow(top: Float): Float = top - fontMetrics.ascent

internal fun TextPaint.lineHeight(): Float = fontMetrics.descent - fontMetrics.ascent
