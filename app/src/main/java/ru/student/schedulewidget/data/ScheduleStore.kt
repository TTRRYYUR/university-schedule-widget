package ru.student.schedulewidget.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.time.temporal.ChronoUnit
import java.util.Locale

object ScheduleStore {
    private const val PREFS = "schedule_widget"
    private const val CONFIG = "config"

    fun load(context: Context): ScheduleConfig {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(CONFIG, null)
            ?: return ScheduleConfig()
        return runCatching { decode(JSONObject(raw)) }.getOrElse { ScheduleConfig() }
    }

    fun save(context: Context, config: ScheduleConfig) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(CONFIG, encode(config).toString())
            .commit()
    }

    private fun encode(config: ScheduleConfig) = JSONObject().apply {
        put("cycleStart", config.cycleStart.toString())
        put("cycleStartWeek", config.cycleStartWeek)
        put("theme", config.theme.name)
        config.surfaceColorHex?.let { put("surfaceColorHex", it) }
        config.pillColorHex?.let { put("pillColorHex", it) }
        put("firstWeek", encodeWeek(config.firstWeek))
        put("secondWeek", encodeWeek(config.secondWeek))
    }

    private fun encodeWeek(week: Map<Int, DayPlan>) = JSONObject().apply {
        for ((day, plan) in week) {
            put(day.toString(), JSONObject().apply {
                put("noClasses", plan.noClasses)
                put("lessons", JSONArray().apply {
                    plan.lessons.forEach { lesson ->
                        put(JSONObject().apply {
                            put("title", lesson.title)
                            put("start", lesson.start)
                            put("end", lesson.end)
                            put("room", lesson.room)
                        })
                    }
                })
            })
        }
    }

    private fun decode(json: JSONObject): ScheduleConfig = ScheduleConfig(
        cycleStart = LocalDate.parse(json.optString("cycleStart", LocalDate.now().toString())),
        cycleStartWeek = json.optInt("cycleStartWeek", 1).coerceIn(1, 2),
        firstWeek = decodeWeek(json.optJSONObject("firstWeek")),
        secondWeek = decodeWeek(json.optJSONObject("secondWeek")),
        theme = runCatching { WidgetTheme.valueOf(json.optString("theme", "GREEN")) }
            .getOrDefault(WidgetTheme.GREEN),
        surfaceColorHex = validColorHex(json.optString("surfaceColorHex", "")),
        pillColorHex = validColorHex(json.optString("pillColorHex", "")),
    )

    private fun validColorHex(value: String): String? =
        value.takeIf { it.matches(Regex("#[0-9A-Fa-f]{6}")) }?.uppercase(Locale.ROOT)

    private fun decodeWeek(json: JSONObject?): Map<Int, DayPlan> {
        if (json == null) return (1..6).associateWith { DayPlan() }
        return (1..6).associateWith { day ->
            val item = json.optJSONObject(day.toString()) ?: return@associateWith DayPlan()
            val array = item.optJSONArray("lessons") ?: JSONArray()
            val lessons = (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let { lesson ->
                    Lesson(
                        title = lesson.optString("title"),
                        start = lesson.optString("start", "08:30"),
                        end = lesson.optString("end", "10:00"),
                        room = lesson.optString("room"),
                    )
                }
            }.take(4)
            DayPlan(noClasses = item.optBoolean("noClasses", lessons.isEmpty()), lessons = lessons)
        }
    }
}

object ScheduleEngine {
    fun weekFor(date: LocalDate, config: ScheduleConfig): Int {
        val firstMonday = config.cycleStart.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val daysFromStart = ChronoUnit.DAYS.between(firstMonday, date)
        val weekOffset = Math.floorDiv(daysFromStart, 7L).toInt()
        return Math.floorMod(config.cycleStartWeek - 1 + weekOffset, 2) + 1
    }

    fun currentDisplayDate(now: LocalDateTime, zone: ZoneId, config: ScheduleConfig): LocalDate {
        if (now.toLocalDate().isBefore(config.cycleStart)) return config.cycleStart
        var date = config.cycleStart
        val maxSteps = ChronoUnit.DAYS.between(config.cycleStart, now.toLocalDate()).coerceAtLeast(0) + 3
        var steps = 0L
        while (steps++ < maxSteps) {
            val week = weekFor(date, config)
            val plan = config.plan(week, date.dayOfWeek)
            val endTime = if (plan.noClasses || plan.lessons.isEmpty()) {
                LocalTime.NOON
            } else {
                plan.lessons.maxOfOrNull { parseTime(it.end) } ?: LocalTime.NOON
            }
            val transition = date.atTime(endTime).atZone(zone).toInstant()
            if (!now.atZone(zone).toInstant().isBefore(transition)) {
                date = date.plusDays(1)
            } else {
                return date
            }
        }
        return now.toLocalDate()
    }

    fun nextTransition(date: LocalDate, config: ScheduleConfig, zone: ZoneId): java.time.Instant {
        val plan = config.plan(weekFor(date, config), date.dayOfWeek)
        val endTime = if (plan.noClasses || plan.lessons.isEmpty()) {
            LocalTime.NOON
        } else {
            plan.lessons.maxOfOrNull { parseTime(it.end) } ?: LocalTime.NOON
        }
        return date.atTime(endTime).atZone(zone).toInstant()
    }

    fun parseTime(value: String): LocalTime = runCatching { LocalTime.parse(value) }.getOrDefault(LocalTime.NOON)
}
