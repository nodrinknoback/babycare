package com.zero.babycare.home.record.timer

import android.content.Context
import android.content.DialogInterface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.os.bundleOf
import androidx.core.view.ViewCompat
import com.zero.babycare.databinding.SheetTimerTimesBinding
import com.zero.babycare.home.record.RecordTimeText
import com.zero.babydata.domain.TimerRecordSnapshot
import com.zero.common.R as CommonR
import com.zero.common.ext.setOnGuardedClickListener
import com.zero.components.dialog.BabyCareDateTimeSheet
import com.zero.components.dialog.BabyCareDialogHandle
import com.zero.components.dialog.BabyCareSheet
import com.zero.components.dialog.DateTimeMode

/**
 * 计时的「调整时间」与「核对」面板：开始、结束两行，点行弹出日期时间面板。
 * 核对（[review]）时多一段说明（timer_review_required）和「时间没问题」，确认或改过结束时间后才能继续或保存。
 *
 * 只显示和转发、不写库：页面收到 [Callbacks] 后发 editStart / editEnd / acknowledgeReview，
 * 快照从 Room 回来再调用 [update] 刷新两行；核对标记清掉时面板自己收起。
 */
class TimerTimesSheet : BabyCareSheet() {

    class Callbacks(
        val onEditStart: (Long) -> Unit,
        val onEditEnd: (Long) -> Unit,
        val onConfirmReview: () -> Unit
    )

    private class Spec(val review: Boolean, var snapshot: TimerRecordSnapshot, val restored: Bundle?, val callbacks: Callbacks)

    private var spec: Spec? = null
    private var binding: SheetTimerTimesBinding? = null
    private var picker: BabyCareDialogHandle? = null
    private var picking: String? = null

    override fun hasContent(): Boolean = spec != null

    override fun onCreateSheetView(inflater: LayoutInflater, container: ViewGroup): View {
        val spec = requireNotNull(spec)
        val binding = SheetTimerTimesBinding.inflate(inflater, container, false)
        this.binding = binding
        val title = getString(if (spec.review) CommonR.string.timer_review_title else CommonR.string.timer_adjust_time)
        binding.tvTimesTitle.text = title
        ViewCompat.setAccessibilityHeading(binding.tvTimesTitle, true)
        ViewCompat.setAccessibilityPaneTitle(binding.root, title)
        binding.tvTimesBody.visibility = if (spec.review) View.VISIBLE else View.GONE
        binding.btnTimesConfirm.visibility = if (spec.review) View.VISIBLE else View.GONE
        binding.btnTimesConfirm.setOnGuardedClickListener {
            dismiss()
            spec.callbacks.onConfirmReview()
        }
        binding.rowTimesStart.setOnClickListener { openPicker(PICK_START) }
        binding.rowTimesEnd.setOnClickListener { openPicker(PICK_END) }
        render()
        spec.restored?.getString(ARG_PICKING)?.let { which -> binding.root.post { if (isOpen) openPicker(which) } }
        return binding.root
    }

    /** 快照从 Room 回来后刷新两行；核对时标记已清掉就收起。 */
    fun update(snapshot: TimerRecordSnapshot) {
        val spec = spec ?: return
        spec.snapshot = snapshot
        if (spec.review && !snapshot.metadata.requiresReview) {
            dismiss()
            return
        }
        render()
    }

    private fun render() {
        val binding = binding ?: return
        val snapshot = spec?.snapshot ?: return
        val context = binding.root.context
        binding.rowTimesStart.value = RecordTimeText.dayTime(context, snapshot.startAt)
        val end = snapshot.endAt
        binding.rowTimesEnd.visibility = if (end == null) View.GONE else View.VISIBLE
        end?.let { binding.rowTimesEnd.value = RecordTimeText.dayTime(context, it) }
    }

    private fun openPicker(which: String) {
        val spec = spec ?: return
        val snapshot = spec.snapshot
        val now = System.currentTimeMillis()
        val segments = snapshot.metadata.segments
        picker?.dismiss()
        picking = which
        picker = if (which == PICK_START) {
            BabyCareDateTimeSheet.show(
                context = requireContext(),
                title = getString(CommonR.string.start_time),
                initialTime = snapshot.startAt,
                mode = DateTimeMode.DAY_CHIP_TIME,
                // 开始时间不能晚于第一段的结束（或现在）：再晚就把已记下的片段吞掉了。
                maxTime = minOf(now, segments.firstOrNull()?.endAt ?: now),
                onConfirm = { spec.callbacks.onEditStart(it) }
            )
        } else {
            // 时钟回拨导致末段起点晚于现在时，下限退回到前一段结束时间（或无下限），避免区间倒置崩溃与死锁。
            val lastStart = segments.lastOrNull()?.startAt
            val safeMin = lastStart?.takeIf { it <= now }
                ?: segments.dropLast(1).lastOrNull()?.endAt?.takeIf { it <= now }
            BabyCareDateTimeSheet.show(
                context = requireContext(),
                title = getString(CommonR.string.endTime),
                initialTime = (snapshot.endAt ?: now).coerceAtMost(now),
                mode = DateTimeMode.DAY_CHIP_TIME,
                minTime = safeMin,
                maxTime = now,
                onConfirm = { spec.callbacks.onEditEnd(it) }
            )
        }.also { handle -> handle.setOnDismissListener { if (picker === handle) picking = null } }
    }

    /** 交给页面的 DialogRestorer：哪个时间滚轮开着。 */
    fun state(): Bundle = bundleOf(ARG_PICKING to picking?.takeIf { picker?.isOpen == true })

    override fun onDestroyView() {
        binding = null
        super.onDestroyView()
    }

    override fun onDismiss(dialog: DialogInterface) {
        picker?.dismiss()
        picker = null
        super.onDismiss(dialog)
    }

    companion object {
        private const val ARG_PICKING = "times_picking"
        private const val PICK_START = "start"
        private const val PICK_END = "end"

        /** 弹出面板；[review] 为 true 时是「核对计时时间」。 */
        fun show(context: Context, review: Boolean, snapshot: TimerRecordSnapshot, state: Bundle?,
            callbacks: Callbacks): TimerTimesSheet {
            val sheet = TimerTimesSheet()
            sheet.spec = Spec(review, snapshot, state, callbacks)
            sheet.showIn(context)
            return sheet
        }
    }
}
