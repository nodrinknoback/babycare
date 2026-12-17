package com.zero.babycare.settings.backup

import android.content.Context
import android.text.format.DateUtils

/** 备份相关时间（上次导出、导入报告）的显示：系统语言的日期 + 时分，不是今年才带年份。设置页和备份页共用。 */
internal object BackupTimeText {

    fun format(context: Context, millis: Long): String = DateUtils.formatDateTime(
        context, millis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH
    )

    /** 「上次导出：12月17日 20:38」或「还没有导出过」。 */
    fun lastExport(context: Context, millis: Long?): String = millis?.let {
        context.getString(com.zero.common.R.string.backup_last_export_format, format(context, it))
    } ?: context.getString(com.zero.common.R.string.backup_never_exported)
}
