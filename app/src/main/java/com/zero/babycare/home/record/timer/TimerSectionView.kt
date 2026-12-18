package com.zero.babycare.home.record.timer

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.zero.babycare.databinding.ItemTimerSideBinding
import com.zero.babycare.databinding.ViewTimerSectionBinding
import com.zero.babycare.home.record.RecordTimeText
import com.zero.babydata.domain.TimerCalculations
import com.zero.babydata.domain.TimerPart
import com.zero.babydata.domain.TimerRecordSnapshot
import com.zero.babydata.domain.TimerStatus
import com.zero.common.R as CommonR
import com.zero.common.ext.getThemeColor
import com.zero.common.util.DurationText
import com.zero.common.util.TimerClock
import com.zero.components.motion.BabyCareHaptics
import com.zero.components.motion.BabyCareMotion
import com.zero.components.widget.CategoryIconView
import com.zero.components.widget.TimerRingView

/**
 * 计时区：把 Room 里的计时快照画成「待核对提示条 + 60 秒周期环 + 开始于 02:59 › + 左右两侧 + 超时提示」。
 * 喂奶、睡眠和 6 种活动计时页共用，底部按钮由页面自己放（docs/ui-guidelines.md「记录与计时」）。
 *
 * - 只读快照、不写库：点击都交给 [listener]，页面决定发什么计时命令。
 * - 进行中时每秒刷新两侧时长和超时提示（圆环自己走秒），离开窗口就停。
 * - 待核对不是单独的状态：环和按钮照「已暂停 / 待保存」画，上方多一条提示条。
 */
class TimerSectionView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    interface Listener {
        /** 点「开始于 02:59 ›」（待保存时是起止时间）。 */
        fun onStartAtClick()
        /** 点左侧或右侧：未开始时从这侧开始，计时中换到这侧，暂停时从这侧继续。 */
        fun onSideClick(part: TimerPart)
        /** 点待核对提示条。 */
        fun onReviewClick()
        /** 点超时提示里的「调整结束时间」。 */
        fun onAdjustEndClick()
    }

    private val binding = ViewTimerSectionBinding.inflate(LayoutInflater.from(context), this)
    private val left = ItemTimerSideBinding.bind(binding.sideLeft.root)
    private val right = ItemTimerSideBinding.bind(binding.sideRight.root)

    var listener: Listener? = null

    /** 圆环用哪个类别色。 */
    var tone: CategoryIconView.Tone
        get() = binding.timerRing.tone
        set(value) { binding.timerRing.tone = value }

    /** 圆环里的状态词按状态替换，见 [TimerRingView.stateLabels]。 */
    var ringStateLabels: Map<TimerRingView.State, CharSequence>
        get() = binding.timerRing.stateLabels
        set(value) { binding.timerRing.stateLabels = value }

    /** 有左右两侧（母乳、混合）；睡眠、活动和旧版的配方奶等计时只有一个环。 */
    var showSides: Boolean = false
        set(value) {
            field = value
            render(snapshot, interactive)
        }

    /** 超过这个时长提示「时间对吗？」；为 null 时不提示（只有喂奶有 2 小时这条）。 */
    var longThresholdMs: Long? = null

    /** 未开始时标「上次」的一侧。 */
    var lastUsedSide: TimerPart? = null

    private var snapshot: TimerRecordSnapshot? = null
    private var interactive = true
    private val ticker = object : Runnable {
        override fun run() {
            renderLive()
            if (snapshot?.status == TimerStatus.RUNNING) postDelayed(this, TICK_MS)
        }
    }

    init {
        orientation = VERTICAL
        binding.timerReviewBanner.setAction(context.getString(CommonR.string.timer_review_action)) { click { onReviewClick() } }
        binding.timerReviewBanner.setOnClickListener { click { onReviewClick() } }
        binding.btnTimerStartAt.setOnClickListener { click { onStartAtClick() } }
        binding.btnTimerAdjustEnd.setOnClickListener { click { onAdjustEndClick() } }
        left.root.setOnClickListener {
            click {
                BabyCareHaptics.perform(left.root, if (snapshot == null) BabyCareHaptics.Moment.CONFIRM else BabyCareHaptics.Moment.SEGMENT_TICK)
                onSideClick(TimerPart.LEFT)
            }
        }
        right.root.setOnClickListener {
            click {
                BabyCareHaptics.perform(right.root, if (snapshot == null) BabyCareHaptics.Moment.CONFIRM else BabyCareHaptics.Moment.SEGMENT_TICK)
                onSideClick(TimerPart.RIGHT)
            }
        }
        listOf(left.root, right.root).forEach { side ->
            BabyCareMotion.attachPressFeedback(side)
            ViewCompat.setAccessibilityDelegate(side, object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = android.widget.Button::class.java.name
                }
            })
        }
        render(null, true)
    }

    /**
     * 画出这份快照；[snapshot] 为空表示还没开始。
     * [interactive] 为 false（命令写库中、正在保存）时点击不响应，但不变灰，免得毫秒级的写入让界面闪一下。
     */
    fun render(snapshot: TimerRecordSnapshot?, interactive: Boolean) {
        this.snapshot = snapshot
        this.interactive = interactive
        val state = ringState(snapshot)
        binding.timerRing.requiresReview = snapshot?.metadata?.requiresReview == true
        binding.timerRing.setState(state, elapsed(snapshot))
        binding.timerReviewBanner.visibility = if (snapshot?.metadata?.requiresReview == true) View.VISIBLE else View.GONE

        val start = snapshot?.startAt
        binding.btnTimerStartAt.visibility = if (start == null) View.GONE else View.VISIBLE
        if (start != null) {
            val end = snapshot.endAt
            binding.btnTimerStartAt.text = if (snapshot.status == TimerStatus.STOPPED && end != null) {
                context.getString(CommonR.string.time_range_format, RecordTimeText.short(context, start),
                    RecordTimeText.short(context, end))
            } else {
                context.getString(CommonR.string.timer_started_at_format, RecordTimeText.short(context, start))
            }
        }
        binding.timerSides.visibility = if (showSides) View.VISIBLE else View.GONE
        renderLive()
        removeCallbacks(ticker)
        if (snapshot?.status == TimerStatus.RUNNING && isAttachedToWindow) postDelayed(ticker, TICK_MS)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (snapshot?.status == TimerStatus.RUNNING) {
            // 回到前台时按当前时钟校准一次圆环（暂停期间 elapsedRealtime 仍在走，不会偏，但要补上漏掉的刷新）。
            binding.timerRing.setState(ringState(snapshot), elapsed(snapshot))
            post(ticker)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(ticker)
        super.onDetachedFromWindow()
    }

    /** 每秒要变的部分：两侧时长和超时提示。 */
    private fun renderLive() {
        val current = snapshot
        val now = TimerClock.snapshot()
        if (showSides) {
            renderSide(left, TimerPart.LEFT, current, now)
            renderSide(right, TimerPart.RIGHT, current, now)
        }
        val threshold = longThresholdMs
        val total = current?.let { TimerCalculations.totalDuration(it.metadata, now) } ?: 0L
        val showLong = threshold != null && current != null && total > threshold
        binding.timerLongHint.visibility = if (showLong) View.VISIBLE else View.GONE
        if (showLong) {
            binding.tvTimerLongHint.text = context.getString(CommonR.string.timer_long_check_format,
                DurationText.compact(context, total))
        }
    }

    private fun renderSide(side: ItemTimerSideBinding, part: TimerPart, current: TimerRecordSnapshot?,
        now: com.zero.common.util.TimerClockSnapshot) {
        val name = context.getString(if (part == TimerPart.LEFT) CommonR.string.left_side else CommonR.string.right_side)
        val duration = current?.let { TimerCalculations.partDuration(it.metadata, part, now) } ?: 0L
        val status = current?.status
        val active = current != null && current.part == part
        val running = status == TimerStatus.RUNNING
        side.tvSideLabel.text = if (current == null && lastUsedSide == part) {
            context.getString(CommonR.string.timer_side_last_format, name)
        } else name
        side.tvSideDuration.text = android.text.format.DateUtils.formatElapsedTime(duration / 1000L)
        val caption = when {
            current == null -> context.getString(CommonR.string.timer_side_tap_start)
            status == TimerStatus.STOPPED -> null
            running && active -> context.getString(CommonR.string.timer_side_active)
            status == TimerStatus.PAUSED && active -> context.getString(CommonR.string.timer_side_resume)
            else -> context.getString(CommonR.string.timer_side_switch_format, name)
        }
        side.tvSideCaption.text = caption
        // 没有说明时占住位置，两侧高度一致、不跳动。
        side.tvSideCaption.visibility = if (caption == null) View.INVISIBLE else View.VISIBLE
        val selected = running && active
        side.root.isSelected = selected
        side.root.isClickable = status != TimerStatus.STOPPED && !selected
        val accent = context.getThemeColor(CommonR.attr.colorBrandForeground)
        val secondary = context.getThemeColor(CommonR.attr.colorTextSecondary)
        side.tvSideLabel.setTextColor(if (selected) accent else secondary)
        side.tvSideCaption.setTextColor(if (selected) accent else secondary)
        val pair = CommonR.string.accessibility_pair_format
        var description = context.getString(pair, side.tvSideLabel.text, DurationText.precise(context, duration))
        caption?.let { description = context.getString(pair, description, it) }
        side.root.contentDescription = description
    }

    private inline fun click(action: Listener.() -> Unit) {
        if (!interactive) return
        listener?.action()
    }

    private fun ringState(snapshot: TimerRecordSnapshot?): TimerRingView.State = when (snapshot?.status) {
        null -> TimerRingView.State.NOT_STARTED
        TimerStatus.RUNNING -> TimerRingView.State.RUNNING
        TimerStatus.PAUSED -> TimerRingView.State.PAUSED
        TimerStatus.STOPPED, TimerStatus.COMPLETED -> TimerRingView.State.PENDING_SAVE
    }

    private fun elapsed(snapshot: TimerRecordSnapshot?): Long =
        snapshot?.let { TimerCalculations.totalDuration(it.metadata, TimerClock.snapshot()) } ?: 0L

    private companion object {
        const val TICK_MS = 1_000L
    }
}
