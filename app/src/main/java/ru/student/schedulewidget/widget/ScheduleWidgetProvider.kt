package ru.student.schedulewidget.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.res.ColorStateList
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.provider.CalendarContract
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.ColorUtils
import ru.student.schedulewidget.MainActivity
import ru.student.schedulewidget.R
import ru.student.schedulewidget.calendar.CalendarEvent
import ru.student.schedulewidget.calendar.CalendarEvents
import ru.student.schedulewidget.data.ScheduleConfig
import ru.student.schedulewidget.data.ScheduleEngine
import ru.student.schedulewidget.data.ScheduleStore
import ru.student.schedulewidget.data.WidgetTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class ScheduleWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        refresh(context, appWidgetIds)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            -> refreshAll(context)
        }
    }

    companion object {
        private val lessonIds = listOf(
            LessonViewIds(R.id.widget_lesson_1, R.id.widget_lesson_1_time, R.id.widget_lesson_1_title, R.id.widget_lesson_1_room),
            LessonViewIds(R.id.widget_lesson_2, R.id.widget_lesson_2_time, R.id.widget_lesson_2_title, R.id.widget_lesson_2_room),
            LessonViewIds(R.id.widget_lesson_3, R.id.widget_lesson_3_time, R.id.widget_lesson_3_title, R.id.widget_lesson_3_room),
            LessonViewIds(R.id.widget_lesson_4, R.id.widget_lesson_4_time, R.id.widget_lesson_4_title, R.id.widget_lesson_4_room),
        )
        private val eventIds = listOf(
            R.id.widget_event_1,
            R.id.widget_event_2,
            R.id.widget_event_3,
        )

        private data class LessonViewIds(
            val row: Int,
            val time: Int,
            val title: Int,
            val room: Int,
        )

        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, ScheduleWidgetProvider::class.java))
            if (ids.isNotEmpty()) refresh(context, ids)
        }

        fun buildPinPreview(context: Context): RemoteViews = buildViews(context, includeClickIntents = false)

        private fun refresh(context: Context, appWidgetIds: IntArray) {
            if (appWidgetIds.isEmpty()) return
            val manager = AppWidgetManager.getInstance(context)
            appWidgetIds.forEach { id -> manager.updateAppWidget(id, buildViews(context)) }
            WidgetUpdateScheduler.scheduleNext(context)
        }

        private fun buildViews(context: Context, includeClickIntents: Boolean = true): RemoteViews {
            val config = ScheduleStore.load(context)
            val zone = ZoneId.systemDefault()
            val now = java.time.LocalDateTime.now(zone)
            val displayDate = ScheduleEngine.currentDisplayDate(now, zone, config)
            val week = ScheduleEngine.weekFor(displayDate, config)
            val plan = config.plan(week, displayDate.dayOfWeek)
            val accent = accentColor(context, config.theme)
            val views = RemoteViews(context.packageName, R.layout.widget_schedule)
            val rowColor = ColorUtils.blendARGB(Color.WHITE, accent, 0.18f)
            val headingColor = ColorUtils.blendARGB(Color.WHITE, accent, 0.28f)
            val surfaceColor = ColorUtils.blendARGB(Color.parseColor("#F7F8F3"), accent, 0.04f)
            val locale = Locale.forLanguageTag("ru")
            val dayDate = displayDate.format(DateTimeFormatter.ofPattern("EEEE, d.MM", locale))
                .replaceFirstChar { it.titlecase(locale) }
            views.setTextViewText(R.id.widget_day_date, dayDate)
            views.setTextViewText(R.id.widget_week, "НЕДЕЛЯ $week")
            views.setTextColor(R.id.widget_week, accent)
            views.setTextColor(R.id.widget_calendar_title, accent)
            applyScheduleTextSizes(views, plan.lessons.size >= 4)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val rowTint = ColorStateList.valueOf(rowColor)
                val headingTint = ColorStateList.valueOf(headingColor)
                (lessonIds.map { it.row } + eventIds + R.id.widget_no_classes + R.id.widget_event_more).forEach { viewId ->
                    views.setColorStateList(viewId, "setBackgroundTintList", rowTint)
                }
                (listOf(R.id.widget_week, R.id.widget_calendar_title)).forEach { viewId ->
                    views.setColorStateList(viewId, "setBackgroundTintList", headingTint)
                }
                views.setColorStateList(R.id.widget_root, "setBackgroundTintList", ColorStateList.valueOf(surfaceColor))
            }
            views.setInt(R.id.widget_divider, "setBackgroundColor", ColorUtils.blendARGB(Color.WHITE, accent, 0.52f))
            views.setContentDescription(
                R.id.widget_schedule_panel,
                "Расписание на ${displayDate.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", locale))} · неделя $week",
            )

            bindDay(views, plan, lessonIds, R.id.widget_no_classes)

            if (includeClickIntents) {
                views.setOnClickPendingIntent(R.id.widget_schedule_panel, appPendingIntent(context))
                views.setOnClickPendingIntent(R.id.widget_root, appPendingIntent(context))
                views.setOnClickPendingIntent(R.id.widget_calendar_panel, calendarPendingIntent(context, now.toLocalDate()))
            }

            if (!CalendarEvents.hasPermission(context)) {
                views.setTextViewText(R.id.widget_event_1, "Разреши доступ в приложении")
                eventIds.forEachIndexed { index, viewId ->
                    views.setViewVisibility(viewId, if (index == 0) View.VISIBLE else View.GONE)
                }
                views.setViewVisibility(R.id.widget_event_more, View.GONE)
            } else {
                val events = CalendarEvents.upcoming(context, limit = 100)
                    .sortedWith(compareBy<CalendarEvent> { it.beginMillis }.thenBy { it.endMillis })
                val visibleEventCount = if (events.size > eventIds.size) eventIds.size - 1 else eventIds.size
                eventIds.forEachIndexed { index, viewId ->
                    val event = events.getOrNull(index.takeIf { it < visibleEventCount } ?: -1)
                    if (event == null) {
                        val showEmptyMessage = events.isEmpty() && index == 0
                        if (showEmptyMessage) views.setTextViewText(viewId, "Ближайшие дни свободны")
                        views.setViewVisibility(viewId, if (showEmptyMessage) View.VISIBLE else View.GONE)
                    } else {
                        views.setTextViewText(viewId, styledEventLabel(event, zone, accent))
                        views.setViewVisibility(viewId, View.VISIBLE)
                        if (includeClickIntents) {
                            views.setOnClickPendingIntent(
                                viewId,
                                eventPendingIntent(context, event.id, event.beginMillis, event.endMillis),
                            )
                        }
                    }
                }
                if (events.size > eventIds.size) {
                    val remaining = events.size - visibleEventCount
                    val noun = when {
                        remaining % 100 in 11..14 -> "СОБЫТИЙ"
                        remaining % 10 == 1 -> "СОБЫТИЕ"
                        remaining % 10 in 2..4 -> "СОБЫТИЯ"
                        else -> "СОБЫТИЙ"
                    }
                    views.setTextViewText(R.id.widget_event_more, "ЕЩЁ $remaining $noun")
                    views.setTextColor(R.id.widget_event_more, accent)
                    views.setViewVisibility(R.id.widget_event_more, View.VISIBLE)
                } else {
                    views.setViewVisibility(R.id.widget_event_more, View.GONE)
                }
            }
            return views
        }

        private fun applyScheduleTextSizes(views: RemoteViews, compact: Boolean) {
            val mainTextSize = if (compact) 10f else 12f
            val roomTextSize = if (compact) 9f else 11f
            views.setTextViewTextSize(
                R.id.widget_day_date,
                TypedValue.COMPLEX_UNIT_SP,
                if (compact) 10f else 11f,
            )
            views.setTextViewTextSize(
                R.id.widget_week,
                TypedValue.COMPLEX_UNIT_SP,
                if (compact) 8f else 9f,
            )
            lessonIds.forEach { row ->
                views.setTextViewTextSize(row.time, TypedValue.COMPLEX_UNIT_SP, mainTextSize)
                views.setTextViewTextSize(row.title, TypedValue.COMPLEX_UNIT_SP, mainTextSize)
                views.setTextViewTextSize(row.room, TypedValue.COMPLEX_UNIT_SP, roomTextSize)
            }
        }

        private fun bindDay(
            views: RemoteViews,
            plan: ru.student.schedulewidget.data.DayPlan,
            lessonIds: List<LessonViewIds>,
            emptyMessageId: Int,
        ) {
            val hasClasses = !plan.noClasses && plan.lessons.isNotEmpty()
            views.setViewVisibility(emptyMessageId, if (hasClasses) View.GONE else View.VISIBLE)
            lessonIds.forEachIndexed { index, viewId ->
                val lesson = plan.lessons.getOrNull(index)
                if (!hasClasses || lesson == null) {
                    views.setViewVisibility(viewId.row, View.GONE)
                } else {
                    val title = lesson.title.trim()
                    val room = lesson.room.trim()
                    views.setTextViewText(viewId.time, "${lesson.start}–${lesson.end}")
                    views.setTextViewText(viewId.title, title.takeIf(String::isNotEmpty)?.let { "· $it" }.orEmpty())
                    views.setViewVisibility(viewId.title, if (title.isEmpty()) View.GONE else View.VISIBLE)
                    views.setTextViewText(viewId.room, room.takeIf(String::isNotEmpty)?.let { "· $it" }.orEmpty())
                    views.setViewVisibility(viewId.room, if (room.isEmpty()) View.GONE else View.VISIBLE)
                    views.setViewVisibility(viewId.row, View.VISIBLE)
                }
            }
        }

        private fun styledEventLabel(event: CalendarEvent, zone: ZoneId, accent: Int): CharSequence {
            val start = Instant.ofEpochMilli(event.beginMillis).atZone(zone)
            val today = LocalDate.now(zone)
            val eventDate = if (event.beginMillis < System.currentTimeMillis() && event.endMillis > System.currentTimeMillis()) {
                today
            } else {
                start.toLocalDate()
            }
            val dateLabel = when (eventDate) {
                today -> "СЕГОДНЯ"
                today.plusDays(1) -> "ЗАВТРА"
                else -> eventDate.format(DateTimeFormatter.ofPattern("EEE, d MMM", Locale.forLanguageTag("ru")))
                    .uppercase(Locale.forLanguageTag("ru"))
            }
            val time = if (event.allDay) "" else start.format(DateTimeFormatter.ofPattern("HH:mm", Locale.forLanguageTag("ru")))
            val title = event.title.ifBlank { "Без названия" }
            val prefix = listOf(dateLabel, time).filter(String::isNotBlank).joinToString(" ")
            val label = "$prefix  ·  $title"
            val styled = SpannableString(label)
            styled.setSpan(ForegroundColorSpan(accent), 0, dateLabel.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            styled.setSpan(StyleSpan(Typeface.BOLD), 0, dateLabel.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            styled.setSpan(RelativeSizeSpan(0.9f), 0, dateLabel.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (time.isNotEmpty()) {
                val timeStart = dateLabel.length + 1
                styled.setSpan(
                    ForegroundColorSpan(Color.parseColor("#707070")),
                    timeStart,
                    timeStart + time.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
                styled.setSpan(RelativeSizeSpan(0.9f), timeStart, timeStart + time.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val titleStart = prefix.length + 5
            styled.setSpan(StyleSpan(Typeface.BOLD), titleStart, label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            styleSeparators(styled, label)
            return styled
        }

        private fun styleSeparators(styled: SpannableString, label: String) {
            var index = label.indexOf('·')
            while (index >= 0) {
                styled.setSpan(
                    ForegroundColorSpan(Color.parseColor("#707070")),
                    index,
                    index + 1,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
                index = label.indexOf('·', index + 1)
            }
        }

        private fun appPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return PendingIntent.getActivity(
                context,
                100,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun calendarPendingIntent(context: Context, date: LocalDate): PendingIntent {
            val zone = ZoneId.systemDefault()
            val millis = date.atStartOfDay(zone).toInstant().toEpochMilli()
            val uri = CalendarContract.CONTENT_URI.buildUpon().appendPath("time").appendPath(millis.toString()).build()
            val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val samsungIntent = Intent(intent).setPackage(SAMSUNG_CALENDAR_PACKAGE)
            val resolved = if (samsungIntent.resolveActivity(context.packageManager) != null) samsungIntent else intent
            return PendingIntent.getActivity(
                context,
                101,
                resolved,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun eventPendingIntent(context: Context, eventId: Long, begin: Long, end: Long): PendingIntent {
            val intent = Intent(Intent.ACTION_VIEW, CalendarEvents.eventUri(eventId)).apply {
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val samsungIntent = Intent(intent).setPackage(SAMSUNG_CALENDAR_PACKAGE)
            val resolved = if (samsungIntent.resolveActivity(context.packageManager) != null) samsungIntent else intent
            return PendingIntent.getActivity(
                context,
                (eventId xor (eventId ushr 32)).toInt(),
                resolved,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        private fun accentColor(context: Context, theme: WidgetTheme): Int {
            if (theme != WidgetTheme.AUTO) return Color.parseColor(theme.colorHex)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                val wallpaper = WallpaperManager.getInstance(context).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                wallpaper?.primaryColor?.toArgb()?.let { return ColorUtils.blendARGB(it, Color.BLACK, 0.25f) }
            }
            return Color.parseColor(WidgetTheme.GREEN.colorHex)
        }

        private const val SAMSUNG_CALENDAR_PACKAGE = "com.samsung.android.calendar"
    }
}

class WidgetAlarmReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ScheduleWidgetProvider.refreshAll(context)
    }
}

class WidgetBootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ScheduleWidgetProvider.refreshAll(context)
    }
}

object WidgetUpdateScheduler {
    private const val ACTION_REFRESH = "ru.student.schedulewidget.action.REFRESH_WIDGET"

    fun scheduleNext(context: Context) {
        val config: ScheduleConfig = ScheduleStore.load(context)
        val zone = ZoneId.systemDefault()
        val nowMillis = System.currentTimeMillis()
        val displayDate = ScheduleEngine.currentDisplayDate(java.time.LocalDateTime.now(zone), zone, config)
        val scheduleTransition = ScheduleEngine.nextTransition(displayDate, config, zone).toEpochMilli()
        val calendarTransition = CalendarEvents.nextTransitionAt(context)
        val nextAt = minOf(scheduleTransition, calendarTransition ?: Long.MAX_VALUE)
            .coerceAtLeast(nowMillis + 1_000L)
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, WidgetAlarmReceiver::class.java).setAction(ACTION_REFRESH)
        val pending = PendingIntent.getBroadcast(
            context,
            102,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextAt, pending)
            } else {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextAt, pending)
            }
        }.onFailure {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextAt, pending)
        }
    }
}
