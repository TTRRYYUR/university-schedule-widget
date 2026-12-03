package ru.student.schedulewidget.data

import java.time.DayOfWeek
import java.time.LocalDate

data class Lesson(
    val title: String,
    val start: String,
    val end: String,
    val room: String,
)

data class DayPlan(
    val noClasses: Boolean = true,
    val lessons: List<Lesson> = emptyList(),
)

enum class WidgetTheme(val colorHex: String, val label: String) {
    AUTO("#4E9D48", "Как обои"),
    GREEN("#3E963F", "Зелёный"),
    BLUE("#3977C5", "Синий"),
    PURPLE("#8555B8", "Фиолетовый"),
    ORANGE("#D58032", "Оранжевый"),
}

data class ScheduleConfig(
    val cycleStart: LocalDate = LocalDate.now(),
    val cycleStartWeek: Int = 1,
    val firstWeek: Map<Int, DayPlan> = emptyWeek(),
    val secondWeek: Map<Int, DayPlan> = emptyWeek(),
    val theme: WidgetTheme = WidgetTheme.AUTO,
    val surfaceColorHex: String? = null,
    val pillColorHex: String? = null,
) {
    fun plan(week: Int, day: DayOfWeek): DayPlan =
        (if (week == 1) firstWeek else secondWeek)[day.value] ?: DayPlan()

    fun withPlan(week: Int, day: DayOfWeek, plan: DayPlan): ScheduleConfig {
        val source = if (week == 1) firstWeek else secondWeek
        val updated = source.toMutableMap().apply { put(day.value, plan) }.toMap()
        return if (week == 1) copy(firstWeek = updated) else copy(secondWeek = updated)
    }

    companion object {
        private fun emptyWeek(): Map<Int, DayPlan> =
            (DayOfWeek.MONDAY.value..DayOfWeek.SATURDAY.value).associateWith { DayPlan() }
    }
}
