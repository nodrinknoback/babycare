package com.zero.components.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.SystemClock
import android.text.TextPaint
import android.text.format.DateUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import com.zero.common.ext.getThemeColor
import com.zero.components.motion.BabyCareMotion
import kotlin.math.max
import kotlin.math.min

/**
 * 计时环：60 秒一圈的「呼吸」圆环 + 大号等宽数字，替换 RecordTimerPanelView 里的计时显示。
 *
 * - 圆环只表达「秒针在走」，不画没有上限的总进度：第 1 分钟从顶部顺时针长满，第 2 分钟尾部顺时针收回，交替进行。
 * - 圆环按图表处理，用 [tone] 的类别色；已暂停改为中性灰并停在当前位置，待保存画满一整圈。
 * - 只需告诉它状态和此刻的时长，进行中时自己按 [SystemClock.elapsedRealtime] 往前走：
 *   开着动画时每 100ms 重画一次让圆环连续移动，系统关闭动画时每秒跳一格。
 * - 读屏读作「左侧，8分20秒，进行中」：描述在读屏取节点时现算，不会每秒触发无障碍事件。
 */
class TimerRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    /** 计时的四种外观。 */
    enum class State { NOT_STARTED, RUNNING, PAUSED, PENDING_SAVE }

    var state: State = State.NOT_STARTED
        private set

    /** 圆环颜色取哪个类别（喂养、睡眠……）。 */
    var tone: CategoryIconView.Tone = CategoryIconView.Tone.FEEDING
        set(value) {
            if (field == value) return
            field = value
            categoryColor = ContextCompat.getColor(context, value.foreground)
            categoryTrackColor = ContextCompat.getColor(context, value.background)
            invalidate()
        }

    /** 存在跨重启或时钟漂移待核对时为 true，供读屏一并朗读待核对状态。 */
    var requiresReview: Boolean = false

    /** 按状态换掉圆环里的状态词（睡眠把「进行中」「已暂停」叫「睡着」「醒着」）；没给的状态用默认文字。 */
    var stateLabels: Map<State, CharSequence> = emptyMap()
        set(value) {
            field = value
            invalidate()
        }

    /** 数字上方的小标签，如母乳的「左侧」「右侧」；为空时不显示。 */
    var sideLabel: CharSequence? = null
        set(value) {
            field = value
            invalidate()
        }

    private var baseElapsedMillis = 0L
    private var anchorRealtime = 0L

    private val defaultSize = resources.getDimensionPixelSize(com.zero.common.R.dimen.timer_ring_size)
    private val strokeWidth = resources.getDimension(com.zero.common.R.dimen.timer_ring_stroke)
    private val ringRect = RectF()

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = this@TimerRingView.strokeWidth
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = this@TimerRingView.strokeWidth
        strokeCap = Paint.Cap.ROUND
    }
    private val digitsPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        fontFeatureSettings = "tnum"
        typeface = weightedTypeface(DIGITS_WEIGHT, "sans-serif-light")
    }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    private val digitsTextSize = spToPx(DIGITS_SP)
    private val labelTextSize = spToPx(LABEL_SP)
    private val labelGap = resources.getDimension(com.zero.common.R.dimen.content_gap_small)

    // 缓存主题色与类别色，避免 100ms 逐帧绘制时反复解析 TypedValue。
    private var categoryColor = ContextCompat.getColor(context, tone.foreground)
    private var categoryTrackColor = ContextCompat.getColor(context, tone.background)
    private val neutralTrackColor = context.getThemeColor(com.zero.common.R.attr.colorFill)
    private val textHintColor = context.getThemeColor(com.zero.common.R.attr.colorTextHint)
    private val textPrimaryColor = context.getThemeColor(com.zero.common.R.attr.colorTextPrimary)
    private val textSecondaryColor = context.getThemeColor(com.zero.common.R.attr.colorTextSecondary)
    private val nextFrameRunnable = Runnable { invalidate() }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        isFocusable = false
    }

    /**
     * 切换状态并给出此刻的时长；进行中时之后的走秒由本控件自己推算。
     * 页面回到前台或计时快照更新时再调用一次即可校准。
     */
    fun setState(state: State, elapsedMillis: Long) {
        this.state = state
        baseElapsedMillis = elapsedMillis.coerceAtLeast(0L)
        anchorRealtime = SystemClock.elapsedRealtime()
        invalidate()
    }

    /** 当前显示的时长（毫秒）。 */
    fun currentElapsedMillis(): Long = when (state) {
        State.NOT_STARTED -> 0L
        State.RUNNING -> baseElapsedMillis + (SystemClock.elapsedRealtime() - anchorRealtime).coerceAtLeast(0L)
        State.PAUSED, State.PENDING_SAVE -> baseElapsedMillis
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = resolveSize(defaultSize, widthMeasureSpec)
        val height = resolveSize(defaultSize, heightMeasureSpec)
        val size = min(width, height)
        setMeasuredDimension(
            if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) width else size,
            if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) height else size
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val elapsed = currentElapsedMillis()
        val diameter = min(width - paddingLeft - paddingRight, height - paddingTop - paddingBottom).toFloat()
        if (diameter <= strokeWidth * 2) return
        val cx = paddingLeft + (width - paddingLeft - paddingRight) / 2f
        val cy = paddingTop + (height - paddingTop - paddingBottom) / 2f
        val radius = (diameter - strokeWidth) / 2f
        ringRect.set(cx - radius, cy - radius, cx + radius, cy + radius)

        drawRing(canvas, elapsed)
        drawTexts(canvas, cx, cy, radius, elapsed)

        if (state == State.RUNNING) scheduleNextFrame(elapsed)
    }

    private fun drawRing(canvas: Canvas, elapsed: Long) {
        trackPaint.color = if (state == State.RUNNING || state == State.PENDING_SAVE) categoryTrackColor else neutralTrackColor
        canvas.drawOval(ringRect, trackPaint)
        when (state) {
            State.NOT_STARTED -> Unit
            State.PENDING_SAVE -> {
                arcPaint.color = categoryColor
                canvas.drawOval(ringRect, arcPaint)
            }
            State.RUNNING, State.PAUSED -> {
                arcPaint.color = if (state == State.RUNNING) categoryColor else textHintColor
                // 偶数分钟从顶部长满，奇数分钟尾部收回，圆环在分钟交界处连续。
                val minuteIndex = elapsed / MINUTE_MS
                val fraction = (elapsed % MINUTE_MS) / MINUTE_MS.toFloat()
                if (minuteIndex % 2 == 0L) {
                    if (fraction > 0f) canvas.drawArc(ringRect, START_ANGLE, fraction * FULL_CIRCLE, false, arcPaint)
                } else {
                    val sweep = (1f - fraction) * FULL_CIRCLE
                    if (sweep > 0f) canvas.drawArc(ringRect, START_ANGLE + fraction * FULL_CIRCLE, sweep, false, arcPaint)
                }
            }
        }
    }

    private fun drawTexts(canvas: Canvas, cx: Float, cy: Float, radius: Float, elapsed: Long) {
        val innerWidth = (radius - strokeWidth) * 2f * INNER_TEXT_RATIO
        val digits = DateUtils.formatElapsedTime(elapsed / 1000L)
        digitsPaint.color = if (state == State.NOT_STARTED) textHintColor else textPrimaryColor
        // 大字号或超过 1 小时时数字变宽，按圆内可用宽度等比缩小，不截断。
        digitsPaint.textSize = digitsTextSize
        val measured = digitsPaint.measureText(digits)
        if (measured > innerWidth) digitsPaint.textSize = digitsTextSize * innerWidth / measured

        labelPaint.textSize = labelTextSize
        labelPaint.color = textSecondaryColor
        val status = stateText()
        fitLabel(status, innerWidth)

        val digitsMetrics = digitsPaint.fontMetrics
        val labelMetrics = labelPaint.fontMetrics
        val digitsHeight = digitsMetrics.descent - digitsMetrics.ascent
        val labelHeight = labelMetrics.descent - labelMetrics.ascent
        val side = sideLabel?.toString().orEmpty()
        val sideHeight = if (side.isEmpty()) 0f else labelHeight + labelGap
        // 侧别、数字、状态三行整体垂直居中，数字始终压在圆心附近。
        val blockHeight = sideHeight + digitsHeight + labelGap + labelHeight
        var top = cy - blockHeight / 2f
        if (side.isNotEmpty()) {
            canvas.drawText(ellipsize(side, innerWidth), cx, top - labelMetrics.ascent, labelPaint)
            top += sideHeight
        }
        canvas.drawText(digits, cx, top - digitsMetrics.ascent, digitsPaint)
        top += digitsHeight + labelGap
        canvas.drawText(ellipsize(status, innerWidth), cx, top - labelMetrics.ascent, labelPaint)
    }

    private fun fitLabel(text: String, maxWidth: Float) {
        val measured = labelPaint.measureText(text)
        if (measured > maxWidth) labelPaint.textSize = max(labelTextSize * MIN_LABEL_SCALE, labelTextSize * maxWidth / measured)
    }

    private fun ellipsize(text: String, maxWidth: Float): String =
        android.text.TextUtils.ellipsize(text, labelPaint, maxWidth, android.text.TextUtils.TruncateAt.END).toString()

    /** 进行中时安排下一次重画：有动画时 100ms 一帧，关闭动画时对齐到下一秒。 */
    private fun scheduleNextFrame(elapsed: Long) {
        removeCallbacks(nextFrameRunnable)
        if (!isAttachedToWindow) return
        val delay = if (BabyCareMotion.areAnimationsEnabled(context)) {
            FRAME_MS
        } else {
            SECOND_MS - (elapsed % SECOND_MS)
        }
        postDelayed(nextFrameRunnable, delay)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(nextFrameRunnable)
        super.onDetachedFromWindow()
    }

    private fun stateText(): String = stateLabels[state]?.toString() ?: context.getString(
        when (state) {
            State.NOT_STARTED -> com.zero.common.R.string.timer_state_not_started
            State.RUNNING -> com.zero.common.R.string.timer_state_running
            State.PAUSED -> com.zero.common.R.string.timer_state_paused
            State.PENDING_SAVE -> com.zero.common.R.string.timer_state_pending_save
        }
    )

    /** 读屏用的时长：1 小时以上读「时分秒」，否则「分秒」或「秒」。 */
    private fun spokenDuration(elapsed: Long): String {
        val totalSeconds = elapsed / 1000L
        val hours = (totalSeconds / 3600).toInt()
        val minutes = ((totalSeconds % 3600) / 60).toInt()
        val seconds = (totalSeconds % 60).toInt()
        return when {
            hours > 0 -> context.getString(com.zero.common.R.string.duration_hour_min_sec_format, hours, minutes, seconds)
            minutes > 0 -> context.getString(com.zero.common.R.string.duration_min_sec_format, minutes, seconds)
            else -> context.getString(com.zero.common.R.string.duration_sec_format, seconds)
        }
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        val pairFormat = com.zero.common.R.string.accessibility_pair_format
        val stateDesc = if (requiresReview) context.getString(com.zero.common.R.string.timer_state_needs_review) else stateText()
        var description = context.getString(pairFormat, spokenDuration(currentElapsedMillis()), stateDesc)
        sideLabel?.takeIf { it.isNotEmpty() }?.let { description = context.getString(pairFormat, it, description) }
        info.contentDescription = description
    }

    private fun spToPx(sp: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, resources.displayMetrics)

    private fun weightedTypeface(weight: Int, fallbackFamily: String): Typeface =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(Typeface.DEFAULT, weight, false)
        } else {
            Typeface.create(fallbackFamily, Typeface.NORMAL)
        }

    private companion object {
        const val MINUTE_MS = 60_000L
        const val SECOND_MS = 1_000L
        const val FRAME_MS = 100L
        const val START_ANGLE = -90f
        const val FULL_CIRCLE = 360f
        /** 文字最多占圆内直径的比例，留出和圆环之间的呼吸空间。 */
        const val INNER_TEXT_RATIO = 0.82f
        const val MIN_LABEL_SCALE = 0.8f
        /** 与 TextAppearance.BabyCare.Timer 一致：56sp、300 字重；标签与 Body2 一致：15sp。 */
        const val DIGITS_SP = 56f
        const val DIGITS_WEIGHT = 300
        const val LABEL_SP = 15f
    }
}
