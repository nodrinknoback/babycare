package com.zero.babycare.babies

import android.content.Context
import com.zero.babydata.entity.BabyInfo
import com.zero.common.R
import com.zero.common.util.BabyGender
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** 年龄按本地日历日期计算，与统计页一致；一天不总是 24 小时。 */
internal object BabyAgePolicy {
    fun days(birthDateMillis: Long, today: LocalDate, zone: ZoneId): Long? =
        birthDateMillis.takeIf { it > 0 }?.let {
            ChronoUnit.DAYS.between(Instant.ofEpochMilli(it).atZone(zone).toLocalDate(), today)
        }

    /** 月龄：不满 1 个月按天，不满 1 岁按「月 + 天」，1 岁起按「岁 + 月」。 */
    fun age(birthDateMillis: Long, today: LocalDate, zone: ZoneId): BabyAge {
        if (birthDateMillis <= 0) return BabyAge.BirthdateMissing
        val birth = Instant.ofEpochMilli(birthDateMillis).atZone(zone).toLocalDate()
        if (birth.isAfter(today)) return BabyAge.NotBornYet
        val period = Period.between(birth, today)
        return when {
            period.years > 0 -> BabyAge.YearsMonths(period.years, period.months)
            period.months > 0 -> BabyAge.MonthsDays(period.months, period.days)
            else -> BabyAge.Days(period.days)
        }
    }
}

/** 年龄的展示形态；文案在渲染时按当前语言取。 */
sealed interface BabyAge {
    data object BirthdateMissing : BabyAge
    data object NotBornYet : BabyAge
    data class Days(val days: Int) : BabyAge
    data class MonthsDays(val months: Int, val days: Int) : BabyAge
    data class YearsMonths(val years: Int, val months: Int) : BabyAge

    fun format(context: Context): String = when (this) {
        BirthdateMissing -> context.getString(R.string.baby_age_birthdate_missing)
        NotBornYet -> context.getString(R.string.baby_age_not_born_yet)
        is Days -> context.getString(R.string.baby_age_days_format, days)
        is MonthsDays -> if (days == 0) context.getString(R.string.baby_age_months_format, months)
            else context.getString(R.string.baby_age_months_days_format, months, days)
        is YearsMonths -> if (months == 0) context.getString(R.string.baby_age_years_format, years)
            else context.getString(R.string.baby_age_years_months_format, years, months)
    }
}

/** 仅携带渲染参数；列表和侧栏不再自行计算年龄或把缺少生日解释为零天。 */
data class BabyCardUiModel(
    val baby: BabyInfo,
    val gender: String,
    val age: BabyAge,
    val birthDateText: String?,
    val selected: Boolean
)

internal data class BabyAgeReference(val date: LocalDate, val zone: ZoneId) {
    companion object {
        fun now(): BabyAgeReference = ZoneId.systemDefault().let { BabyAgeReference(LocalDate.now(it), it) }
    }
}

internal object BabyCardUiMapper {
    fun map(baby: BabyInfo, selectedBabyId: Int?, reference: BabyAgeReference): BabyCardUiModel =
        BabyCardUiModel(
            baby = baby,
            gender = BabyGender.normalize(baby.gender),
            age = BabyAgePolicy.age(baby.birthDate, reference.date, reference.zone),
            birthDateText = baby.birthDate.takeIf { it > 0 }?.let {
                Instant.ofEpochMilli(it).atZone(reference.zone).toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
            },
            selected = baby.babyId == selectedBabyId
        )
}
