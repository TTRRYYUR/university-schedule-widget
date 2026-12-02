package ru.student.schedulewidget.calendar

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class CalendarEvent(
    val id: Long,
    val title: String,
    val beginMillis: Long,
    val endMillis: Long,
    val location: String,
    val allDay: Boolean,
) {
    fun widgetLabel(zone: ZoneId): String {
        val start = Instant.ofEpochMilli(beginMillis).atZone(zone)
        val today = LocalDate.now(zone)
        val dayLabel = when (start.toLocalDate()) {
            today -> "Сегодня"
            today.plusDays(1) -> "Завтра"
            else -> start.format(DateTimeFormatter.ofPattern("d MMM", Locale.forLanguageTag("ru")))
        }
        val time = if (allDay) "" else start.format(DateTimeFormatter.ofPattern("HH:mm", Locale.forLanguageTag("ru")))
        val heading = listOf(dayLabel, time).filter(String::isNotBlank).joinToString(" ")
        return "$heading · ${title.ifBlank { "Без названия" }}"
    }
}

object CalendarEvents {
    fun hasPermission(context: Context): Boolean = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.READ_CALENDAR,
    ) == PackageManager.PERMISSION_GRANTED

    fun upcoming(context: Context, limit: Int = 20): List<CalendarEvent> {
        if (!hasPermission(context)) return emptyList()
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val todayStart = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
        val until = LocalDate.now(zone).plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
        val uri = ContentUris.appendId(
            ContentUris.appendId(CalendarContract.Instances.CONTENT_URI.buildUpon(), todayStart),
            until,
        ).build()
        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.ALL_DAY,
        )
        return runCatching {
            context.contentResolver.query(uri, projection, null, null, "${CalendarContract.Instances.BEGIN} ASC")
                ?.use { cursor ->
                    buildList {
                        val idCol = cursor.getColumnIndexOrThrow(CalendarContract.Instances.EVENT_ID)
                        val titleCol = cursor.getColumnIndexOrThrow(CalendarContract.Instances.TITLE)
                        val beginCol = cursor.getColumnIndexOrThrow(CalendarContract.Instances.BEGIN)
                        val endCol = cursor.getColumnIndexOrThrow(CalendarContract.Instances.END)
                        val locationCol = cursor.getColumnIndexOrThrow(CalendarContract.Instances.EVENT_LOCATION)
                        val allDayCol = cursor.getColumnIndexOrThrow(CalendarContract.Instances.ALL_DAY)
                        while (cursor.moveToNext()) {
                            val begin = cursor.getLong(beginCol)
                            val end = cursor.getLong(endCol)
                            val allDay = cursor.getInt(allDayCol) == 1
                            if (end < now && !(allDay && begin >= todayStart)) continue
                            add(
                                CalendarEvent(
                                    id = cursor.getLong(idCol),
                                    title = cursor.getString(titleCol).orEmpty(),
                                    beginMillis = begin,
                                    endMillis = end,
                                    location = cursor.getString(locationCol).orEmpty(),
                                    allDay = allDay,
                                ),
                            )
                        }
                    }.take(limit)
                }.orEmpty()
        }.getOrDefault(emptyList())
    }

    fun eventUri(eventId: Long): Uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
}
