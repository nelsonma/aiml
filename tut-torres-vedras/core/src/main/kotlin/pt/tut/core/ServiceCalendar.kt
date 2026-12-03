package pt.tut.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.MonthDay

/** Calendário de serviço: feriados nacionais + feriado municipal de Torres Vedras (11 de novembro). */
object ServiceCalendar {
    private val fixedHolidays = setOf(
        MonthDay.of(1, 1), MonthDay.of(4, 25), MonthDay.of(5, 1), MonthDay.of(6, 10),
        MonthDay.of(8, 15), MonthDay.of(10, 5), MonthDay.of(11, 1), MonthDay.of(12, 1),
        MonthDay.of(12, 8), MonthDay.of(12, 25),
        MonthDay.of(11, 11), // São Martinho – feriado municipal de Torres Vedras
    )

    /** Domingo de Páscoa (algoritmo de Meeus/Jones/Butcher). */
    fun easter(year: Int): LocalDate {
        val a = year % 19; val b = year / 100; val c = year % 100
        val d = b / 4; val e = b % 4; val f = (b + 8) / 25; val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4; val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = (h + l - 7 * m + 114) % 31 + 1
        return LocalDate.of(year, month, day)
    }

    fun isHoliday(date: LocalDate): Boolean {
        if (MonthDay.from(date) in fixedHolidays) return true
        val easter = easter(date.year)
        return date == easter.minusDays(2) || // Sexta-feira Santa
            date == easter ||
            date == easter.plusDays(60)       // Corpo de Deus
    }

    fun dayType(date: LocalDate): DayType = when {
        isHoliday(date) || date.dayOfWeek == DayOfWeek.SUNDAY -> DayType.SUNDAY_HOLIDAY
        date.dayOfWeek == DayOfWeek.SATURDAY -> DayType.SATURDAY
        else -> DayType.WEEKDAY
    }
}
