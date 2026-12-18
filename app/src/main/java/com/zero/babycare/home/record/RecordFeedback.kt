package com.zero.babycare.home.record

import android.app.Activity
import android.content.Context
import android.view.View
import com.zero.babycare.outside.FeedingTileService
import com.zero.babycare.home.record.event.EventSubtype
import com.zero.babydata.domain.StoredRecord
import com.zero.babydata.domain.TimerRecordKind
import com.zero.babydata.entity.CustomEventData
import com.zero.babydata.entity.EventExtraData
import com.zero.babydata.entity.EventRecord
import com.zero.babydata.entity.EventType
import com.zero.babydata.entity.GrowthData
import com.zero.babydata.entity.MedicineData
import com.zero.babydata.entity.MilestoneData
import com.zero.babydata.entity.TemperatureData
import com.zero.babydata.entity.VaccineData
import com.zero.babydata.entity.FeedingRecord
import com.zero.babydata.entity.FeedingType
import com.zero.babydata.entity.SleepRecord
import com.zero.common.R
import com.zero.common.util.DurationText
import com.zero.common.util.UnitConfig
import com.zero.common.util.UnitConverter
import com.zero.components.motion.BabyCareHaptics
import com.zero.components.widget.BabyCareSnackbar
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Job
import java.lang.ref.WeakReference

/**
 * 记录写入后的胶囊反馈（docs/ui-guidelines.md「确认与撤销」）：
 * 新增「已记录 小便 · 撤销」、删除「已删除 配方奶 140 ml · 撤销」、编辑「已修改 … · 撤销」、
 * 计时保存「已保存 母乳 12分08秒 · 继续计时」。
 *
 * 提示挂在 Activity 的内容区上：记录页保存后立刻出栈，提示和动作仍留在回到的页面上。
 */
internal object RecordFeedback {

    fun showAdded(activity: Activity, record: StoredRecord) = showUndo(
        activity,
        activity.getString(R.string.record_added_format, RecordLabels.of(activity, record)),
        RecordUndo.RemoveInserted(record.kind, record.babyId, record.recordId),
        moment = BabyCareHaptics.Moment.CONFIRM
    )

    fun showDeleted(activity: Activity, undo: RecordUndo.RestoreDeleted) = showUndo(
        activity,
        activity.getString(R.string.record_deleted_format, RecordLabels.of(activity, undo.deleted.snapshot)),
        undo,
        moment = BabyCareHaptics.Moment.REJECT
    )

    /** 「已修改 睡眠 1小时1分 · 撤销」：按改后的内容称呼，撤销时按改前的快照写回。 */
    fun showEdited(activity: Activity, before: StoredRecord, after: StoredRecord) = showUndo(
        activity,
        activity.getString(R.string.record_updated_format, RecordLabels.of(activity, after)),
        RecordUndo.RevertEdit(before),
        moment = BabyCareHaptics.Moment.CONFIRM
    )

    /**
     * 计时「结束并保存」后：只给「继续计时」，不做删除式撤销（docs/ui-guidelines.md）。
     * 提示还在时同一槽位又开始了新的计时，提示立即关闭，不再提供「继续计时」。
     */
    fun showTimerSaved(activity: Activity, name: String, durationMs: Long, undo: RecordUndo.ContinueTimer) {
        var watch: Job? = null
        // 同一槽位又开始了计时（另开了新的计时），用户正在计时，不弹系统的添加磁贴窗口。
        var timingAgain = false
        val activityRef = WeakReference(activity)
        val snackbar = show(activity, activity.getString(R.string.timer_saved_format, name, DurationText.precise(activity, durationMs)),
            activity.getString(R.string.continue_timing), undo, moment = BabyCareHaptics.Moment.CONFIRM, onDismissed = { actionTaken ->
                watch?.cancel()
                // 等「继续计时」提示收起后再引导添加磁贴，避免系统弹窗立即盖住 5 秒继续计时入口；
                // 点了「继续计时」或又开始计时就不引导，留到下一次保存。
                if (undo.kind == TimerRecordKind.FEEDING && !actionTaken && !timingAgain) {
                    activityRef.get()?.takeIf { !it.isFinishing && !it.isDestroyed }?.let(FeedingTileService::promptAddOnce)
                }
            }) ?: return
        watch = RecordUndoRunner.watchSlot(undo) {
            timingAgain = true
            snackbar.dismiss()
        }
    }

    private fun showUndo(activity: Activity, message: String, undo: RecordUndo, moment: BabyCareHaptics.Moment) {
        show(activity, message, activity.getString(R.string.undo), undo, moment = moment)
    }

    private fun show(activity: Activity, message: String, actionText: String, undo: RecordUndo,
        moment: BabyCareHaptics.Moment, onDismissed: ((actionTaken: Boolean) -> Unit)? = null): Snackbar? {
        val anchor = activity.findViewById<View>(android.R.id.content) ?: return null
        BabyCareHaptics.perform(anchor, moment)
        return BabyCareSnackbar.show(anchor, message, actionText, onAction = {
            BabyCareHaptics.perform(anchor, BabyCareHaptics.Moment.REJECT)
            RecordUndoRunner.run(undo) { messageRes ->
                if (anchor.isAttachedToWindow) BabyCareSnackbar.show(anchor, anchor.context.getString(messageRes))
            }
        }, onDismissed = onDismissed)
    }
}

/** 胶囊提示、通知里对一条记录的简短称呼：「小便」「配方奶 140 ml」「母乳 12分08秒」。 */
internal object RecordLabels {

    fun of(context: Context, record: StoredRecord): String = when (record) {
        is StoredRecord.Feeding -> feeding(context, record.record)
        is StoredRecord.Sleep -> sleep(context, record.record)
        is StoredRecord.Event -> event(context, record.record)
    }

    fun feeding(context: Context, record: FeedingRecord): String {
        val type = FeedingType.fromType(record.feedingType)
        val name = context.getString(type.displayNameResId)
        val amount = record.feedingAmount
        val detail = when {
            amount != null && amount > 0 && (type == FeedingType.FORMULA || type == FeedingType.MIXED) ->
                feedingAmount(context, amount)
            record.feedingDuration > 0L -> DurationText.precise(context, record.feedingDuration)
            type == FeedingType.SOLID_FOOD || type == FeedingType.OTHER -> record.foodName?.takeIf { it.isNotBlank() }
            else -> null
        }
        return detail?.let { context.getString(R.string.record_label_detail_format, name, it) } ?: name
    }

    fun sleep(context: Context, record: SleepRecord): String {
        val name = context.getString(R.string.sleeping)
        return if (record.sleepDuration > 0L)
            context.getString(R.string.record_label_detail_format, name, DurationText.precise(context, record.sleepDuration))
        else name
    }

    /** 「体温 39.2℃」「体重 6.6 kg」「用药 布洛芬」「洗澡 12分」；没有可说的细节时只写类型名。 */
    fun event(context: Context, record: EventRecord): String {
        val name = EventSubtype.fromType(record.type)?.let { context.getString(it.nameResId) }
            ?: context.getString(R.string.event_category_other)
        val detail = eventDetail(context, record)
        return detail?.let { context.getString(R.string.record_label_detail_format, name, it) } ?: name
    }

    private fun eventDetail(context: Context, record: EventRecord): String? {
        if (record.endTime > record.time) {
            val duration = record.activeDurationMs ?: (record.endTime - record.time)
            return DurationText.precise(context, duration)
        }
        return when (val extra = EventExtraData.parse(record.type, record.extraData)) {
            // 「38.2℃」：摄氏度符号紧跟数字，与时间轴一致。
            is TemperatureData -> UnitConverter.formatDecimal(extra.value) + context.getString(R.string.temperature_unit)
            is GrowthData -> {
                val weight = record.type == EventType.GROWTH_WEIGHT
                val unit = if (weight) UnitConfig.getWeightUnit() else UnitConfig.getHeightUnit()
                val value = if (weight) UnitConverter.weightToDisplay(extra.value, extra.unit, unit)
                    else UnitConverter.heightToDisplay(extra.value, extra.unit, unit)
                context.getString(R.string.value_with_unit_format, UnitConverter.formatDecimal(value), context.getString(
                    if (weight) UnitConfig.getWeightUnitLabelResId() else UnitConfig.getHeightUnitLabelResId()))
            }
            is MedicineData -> extra.name.takeIf { it.isNotBlank() }
            is VaccineData -> extra.name.takeIf { it.isNotBlank() }
            is MilestoneData -> extra.name?.takeIf { it.isNotBlank() }
            is CustomEventData -> extra.name?.takeIf { it.isNotBlank() }
            else -> null
        }
    }

    /** 「140 ml」「4.5 oz」：按设置里的喂奶单位换算，数字和单位之间空一格。 */
    fun feedingAmount(context: Context, ml: Int): String {
        val unit = UnitConfig.getFeedingUnit()
        val value = UnitConverter.formatFeedingAmount(UnitConverter.feedingToDisplay(ml, unit), unit)
        val unitLabel = context.getString(if (unit == UnitConfig.FEEDING_UNIT_OZ) R.string.unit_oz_abbr else R.string.unit_ml_abbr)
        return context.getString(R.string.value_with_unit_format, value, unitLabel)
    }
}
