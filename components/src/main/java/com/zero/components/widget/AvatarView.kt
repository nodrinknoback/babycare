package com.zero.components.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import androidx.annotation.ColorInt
import androidx.appcompat.content.res.AppCompatResources
import com.zero.common.ext.getThemeColor

/**
 * 宝宝头像：主题色圆底上一个白字（名字里的一个字，规则见 [letterOf]），不碰相册，保持离线。
 * 还没有名字时（资料页新建）画中性灰圆底和宝宝线条图标，不出现一块没有内容的主题色圆。
 *
 * 字号按圆的直径算，不跟系统字号走：头像是图形，放大字号只会把字撑出圆外；名字本身在旁边的文字里照常放大。
 * 默认是装饰图，所在行已有名字，读屏不单独读。
 */
class AvatarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val circlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getThemeColor(com.zero.common.R.attr.colorBrand)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getThemeColor(com.zero.common.R.attr.colorOnBrand)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }
    private val textBounds = Rect()
    private var letter: String = ""
    private val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getThemeColor(com.zero.common.R.attr.colorFill)
    }
    private val placeholderIcon = AppCompatResources.getDrawable(context, com.zero.common.R.drawable.ic_sym_baby)?.mutate()?.apply {
        setTint(context.getThemeColor(com.zero.common.R.attr.colorTextSecondary))
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** 设置名字，自动取头像字。 */
    fun setName(name: String?) {
        letter = letterOf(name)
        invalidate()
    }

    /** 圆底颜色：跟随性别时是各自性别的主题色，选了固定主题色时都用该色。 */
    fun setCircleColor(@ColorInt color: Int) {
        circlePaint.color = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val diameter = minOf(width - paddingLeft - paddingRight, height - paddingTop - paddingBottom).toFloat()
        if (diameter <= 0f) return
        val cx = paddingLeft + (width - paddingLeft - paddingRight) / 2f
        val cy = paddingTop + (height - paddingTop - paddingBottom) / 2f
        if (letter.isEmpty()) {
            canvas.drawCircle(cx, cy, diameter / 2f, placeholderPaint)
            placeholderIcon?.let { icon ->
                val half = (diameter * PLACEHOLDER_ICON_RATIO / 2f).toInt()
                icon.setBounds(cx.toInt() - half, cy.toInt() - half, cx.toInt() + half, cy.toInt() + half)
                icon.draw(canvas)
            }
            return
        }
        canvas.drawCircle(cx, cy, diameter / 2f, circlePaint)
        textPaint.textSize = diameter * TEXT_RATIO
        // 按字形实际边界垂直居中，中日韩字和拉丁字母都不会偏上或偏下。
        textPaint.getTextBounds(letter, 0, letter.length, textBounds)
        canvas.drawText(letter, cx, cy - textBounds.exactCenterY(), textPaint)
    }

    companion object {
        /** 字高占直径的比例：32dp 头像约 14dp 字。 */
        private const val TEXT_RATIO = 0.44f

        /** 占位图标占直径的比例。 */
        private const val PLACEHOLDER_ICON_RATIO = 0.5f

        /**
         * 头像字：中文、日文、韩文名取最后一个字（「王小明」→「明」，免得同姓的兄弟姐妹头像一样），
         * 其他名字取第一个字母或数字并大写（「Momo」→「M」）；取不到时为空，画占位图标。
         */
        fun letterOf(name: String?): String {
            val text = name?.trim().orEmpty()
            if (text.isEmpty()) return ""
            val codePoints = text.codePoints().toArray()
            codePoints.lastOrNull(::isCjk)?.let { return String(Character.toChars(it)) }
            val first = codePoints.firstOrNull(Character::isLetterOrDigit) ?: return ""
            return String(Character.toChars(first)).uppercase()
        }

        private fun isCjk(codePoint: Int): Boolean = when (Character.UnicodeScript.of(codePoint)) {
            Character.UnicodeScript.HAN,
            Character.UnicodeScript.HIRAGANA,
            Character.UnicodeScript.KATAKANA,
            Character.UnicodeScript.HANGUL -> true
            else -> false
        }
    }
}
