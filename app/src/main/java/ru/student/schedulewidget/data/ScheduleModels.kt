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

enum class WidgetTheme(
    val colorHex: String,
    val label: String,
    val surfaceHex: String? = null,
    val pillHex: String? = null,
) {
    AUTO("#3E963F", "Авто по обоям"),
    GREEN("#3E963F", "Зелёный", "#F4F8F1", "#E1F0DA"),
    BLUE("#2F6FB4", "Синий", "#F1F6FC", "#DDEBFA"),
    PURPLE("#754BA6", "Фиолетовый", "#F6F2FA", "#E8DDF3"),
    ORANGE("#B85D22", "Оранжевый", "#FCF5EE", "#F7E5D2"),
    PINK("#B84972", "Розовый", "#FBF3F6", "#F3DFE8"),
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
