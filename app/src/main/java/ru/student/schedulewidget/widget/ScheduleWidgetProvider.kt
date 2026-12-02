package ru.student.schedulewidget.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.provider.CalendarContract
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.ColorUtils
import ru.student.schedulewidget.MainActivity
import ru.student.schedulewidget.R
import ru.student.schedulewidget.calendar.CalendarEvents
import ru.student.schedulewidget.data.ScheduleConfig
import ru.student.schedulewidget.data.ScheduleEngine
import ru.student.schedulewidget.data.ScheduleStore
import ru.student.schedulewidget.data.WidgetTheme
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
            R.id.widget_lesson_1,
            R.id.widget_lesson_2,
            R.id.widget_lesson_3,
            R.id.widget_lesson_4,
        )
        private val eventIds = listOf(
            R.id.widget_event_1,
            R.id.widget_event_2,
            R.id.widget_event_3,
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

            val locale = Locale.forLanguageTag("ru")
            val dayFormatter = DateTimeFormatter.ofPattern("EEEE", locale)
            val dayText = displayDate.format(dayFormatter).replaceFirstChar { it.titlecase(locale) }
            views.setTextViewText(R.id.widget_day, dayText)
            views.setTextViewText(R.id.widget_week, "НЕДЕЛЯ $week")
            views.setTextColor(R.id.widget_week, accent)
            views.setInt(R.id.widget_divider, "setBackgroundColor", ColorUtils.blendARGB(Color.WHITE, accent, 0.4f))

            bindDay(views, plan, lessonIds, R.id.widget_no_classes)

            if (includeClickIntents) {
                views.setOnClickPendingIntent(R.id.widget_schedule_panel, appPendingIntent(context))
                views.setOnClickPendingIntent(R.id.widget_root, appPendingIntent(context))
                views.setOnClickPendingIntent(R.id.widget_calendar_panel, calendarPendingIntent(context, now.toLocalDate()))
            }

            if (!CalendarEvents.hasPermission(context)) {
                views.setTextViewText(R.id.widget_calendar_title, "СОБЫТИЯ")
                views.setTextViewText(R.id.widget_event_1, "Разреши доступ в приложении")
                eventIds.forEachIndexed { index, viewId ->
                    views.setViewVisibility(viewId, if (index == 0) View.VISIBLE else View.GONE)
                }
                views.setViewVisibility(R.id.widget_event_more, View.GONE)
            } else {
                views.setTextViewText(R.id.widget_calendar_title, "СОБЫТИЯ")
                val events = CalendarEvents.upcoming(context, limit = 100)
                val visibleEventCount = if (events.size > eventIds.size) eventIds.size - 1 else eventIds.size
                eventIds.forEachIndexed { index, viewId ->
                    val event = events.getOrNull(index.takeIf { it < visibleEventCount } ?: -1)
                    if (event == null) {
                        val showEmptyMessage = events.isEmpty() && index == 0
                        if (showEmptyMessage) views.setTextViewText(viewId, "Ближайшие дни свободны")
                        views.setViewVisibility(viewId, if (showEmptyMessage) View.VISIBLE else View.GONE)
                    } else {
                        views.setTextViewText(viewId, styledEventLabel(event.widgetLabel(zone), accent))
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

        private fun bindDay(
            views: RemoteViews,
            plan: ru.student.schedulewidget.data.DayPlan,
            lessonIds: List<Int>,
            emptyMessageId: Int,
        ) {
            val hasClasses = !plan.noClasses && plan.lessons.isNotEmpty()
            views.setViewVisibility(emptyMessageId, if (hasClasses) View.GONE else View.VISIBLE)
            lessonIds.forEachIndexed { index, viewId ->
                val lesson = plan.lessons.getOrNull(index)
                if (!hasClasses || lesson == null) {
                    views.setViewVisibility(viewId, View.GONE)
                } else {
                    views.setTextViewText(viewId, styledLessonLabel(lesson.start, lesson.end, lesson.title, lesson.room))
                    views.setViewVisibility(viewId, View.VISIBLE)
                }
            }
        }

        private fun styledLessonLabel(start: String, end: String, title: String, room: String): CharSequence {
            val time = "$start–$end"
            val cleanTitle = title.trim()
            val cleanRoom = room.trim()
            val parts = listOf(time, cleanTitle, cleanRoom).filter(String::isNotBlank)
            val label = parts.joinToString(" · ")
            val styled = SpannableString(label)
            styled.setSpan(StyleSpan(Typeface.BOLD), 0, time.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (cleanTitle.isNotEmpty()) {
                val titleStart = label.indexOf(cleanTitle, time.length)
                if (titleStart >= 0) {
                    styled.setSpan(
                        StyleSpan(Typeface.BOLD),
                        titleStart,
                        titleStart + cleanTitle.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            }
            if (cleanRoom.isNotEmpty()) {
                val roomStart = label.lastIndexOf(cleanRoom)
                if (roomStart >= 0) {
                    styled.setSpan(
                        ForegroundColorSpan(Color.parseColor("#66705F")),
                        roomStart,
                        roomStart + cleanRoom.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            }
            return styled
        }

        private fun styledEventLabel(rawLabel: String, accent: Int): CharSequence {
            val separator = rawLabel.indexOf(" · ")
            if (separator < 0) return rawLabel
            val prefix = rawLabel.substring(0, separator).uppercase(Locale.forLanguageTag("ru"))
            val title = rawLabel.substring(separator + 3)
            val label = "$prefix · $title"
            val styled = SpannableString(label)
            styled.setSpan(ForegroundColorSpan(accent), 0, prefix.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (title.isNotEmpty()) {
                styled.setSpan(
                    StyleSpan(Typeface.BOLD),
                    prefix.length + 3,
                    label.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
            return styled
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
        val displayDate = ScheduleEngine.currentDisplayDate(java.time.LocalDateTime.now(zone), zone, config)
        val nextAt = ScheduleEngine.nextTransition(displayDate, config, zone).toEpochMilli().coerceAtLeast(System.currentTimeMillis() + 1_000L)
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
