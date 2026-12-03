package ru.student.schedulewidget.widget

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import ru.student.schedulewidget.R
import ru.student.schedulewidget.calendar.CalendarEvent
import ru.student.schedulewidget.calendar.CalendarEvents
import ru.student.schedulewidget.data.ScheduleStore
import ru.student.schedulewidget.data.WidgetColors
import ru.student.schedulewidget.data.WidgetPalette
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class CalendarEventWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        CalendarEventWidgetFactory(applicationContext)
}

private class CalendarEventWidgetFactory(
    private val context: Context,
) : RemoteViewsService.RemoteViewsFactory {
    private var events: List<CalendarEvent> = emptyList()
    private var emptyMessage: String? = null
    private var palette: WidgetPalette = WidgetColors.resolve(context, ScheduleStore.load(context))

    override fun onCreate() = loadData()

    override fun onDataSetChanged() = loadData()

    private fun loadData() {
        val config = ScheduleStore.load(context)
        palette = WidgetColors.resolve(context, config)
        if (!CalendarEvents.hasPermission(context)) {
            events = emptyList()
            emptyMessage = "Разреши доступ к календарю в приложении"
        } else {
            events = ScheduleWidgetProvider.upcomingCalendarEvents(context)
            emptyMessage = "На ближайшие 7 дней событий нет"
        }
    }

    override fun onDestroy() {
        events = emptyList()
    }

    override fun getCount(): Int = if (events.isEmpty()) 1 else events.size

    override fun getViewAt(position: Int): RemoteViews =
        eventRowRemoteViews(context, events.getOrNull(position), emptyMessage, palette)

    override fun getLoadingView(): RemoteViews =
        eventRowRemoteViews(context, null, "Загрузка событий…", palette)

    override fun getViewTypeCount(): Int = 1

    override fun getItemId(position: Int): Long {
        val event = events.getOrNull(position) ?: return Long.MIN_VALUE + position
        return event.id xor event.beginMillis
    }

    override fun hasStableIds(): Boolean = true
}

internal fun eventRowRemoteViews(
    context: Context,
    event: CalendarEvent?,
    emptyMessage: String?,
    palette: WidgetPalette,
): RemoteViews {
    val views = RemoteViews(context.packageName, R.layout.widget_event_row)
    views.setInt(R.id.widget_event_row_surface, "setColorFilter", palette.pill)
    views.setInt(R.id.widget_event_date_surface, "setColorFilter", palette.heading)
    views.setTextColor(R.id.widget_event_date, palette.eventDateText)
    views.setTextColor(R.id.widget_event_time, palette.eventDateText)
    views.setTextColor(R.id.widget_event_title, palette.pillText)

    if (event == null) {
        views.setViewVisibility(R.id.widget_event_date_chip, android.view.View.GONE)
        views.setTextViewText(R.id.widget_event_title, emptyMessage ?: "Нет событий за неделю")
        return views
    }

    val zone = ZoneId.systemDefault()
    val start = Instant.ofEpochMilli(event.beginMillis).atZone(zone)
    views.setTextViewText(
        R.id.widget_event_date,
        start.format(DateTimeFormatter.ofPattern("d MMMM", Locale.forLanguageTag("ru"))),
    )
    if (event.allDay) {
        views.setViewVisibility(R.id.widget_event_time, android.view.View.GONE)
    } else {
        views.setTextViewText(R.id.widget_event_time, start.format(DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)))
        views.setViewVisibility(R.id.widget_event_time, android.view.View.VISIBLE)
    }
    views.setViewVisibility(R.id.widget_event_date_time, android.view.View.VISIBLE)
    views.setTextViewText(R.id.widget_event_title, event.title.ifBlank { "Без названия" })

    val intent = Intent(Intent.ACTION_VIEW, CalendarEvents.eventUri(event.id)).apply {
        putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.beginMillis)
        putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.endMillis)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val samsungIntent = Intent(intent).setPackage(SAMSUNG_CALENDAR_PACKAGE)
    val clickIntent = if (samsungIntent.resolveActivity(context.packageManager) != null) samsungIntent else intent
    views.setOnClickFillInIntent(R.id.widget_event_row, clickIntent)
    return views
}

class CalendarEventClickActivity : Activity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val eventUri = intent.data
        if (eventUri != null) {
            val eventIntent = Intent(Intent.ACTION_VIEW, eventUri).apply {
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, intent.getLongExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, 0L))
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, intent.getLongExtra(CalendarContract.EXTRA_EVENT_END_TIME, 0L))
            }
            val samsungIntent = Intent(eventIntent).setPackage(SAMSUNG_CALENDAR_PACKAGE)
            val resolved = if (samsungIntent.resolveActivity(packageManager) != null) samsungIntent else eventIntent
            runCatching { startActivity(resolved) }
        }
        finish()
    }

    private companion object {
        const val SAMSUNG_CALENDAR_PACKAGE = "com.samsung.android.calendar"
    }
}

private const val SAMSUNG_CALENDAR_PACKAGE = "com.samsung.android.calendar"
