package ru.student.schedulewidget.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.res.ColorStateList
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.CalendarContract
import android.util.TypedValue
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.ColorUtils
import androidx.core.os.BundleCompat
import ru.student.schedulewidget.MainActivity
import ru.student.schedulewidget.R
import ru.student.schedulewidget.calendar.CalendarEvent
import ru.student.schedulewidget.calendar.CalendarEvents
import ru.student.schedulewidget.data.ScheduleConfig
import ru.student.schedulewidget.data.ScheduleEngine
import ru.student.schedulewidget.data.ScheduleStore
import ru.student.schedulewidget.data.WidgetColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

class ScheduleWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        refresh(context, appWidgetIds)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        refresh(context, intArrayOf(appWidgetId))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            Intent.ACTION_DATE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            "android.intent.action.WALLPAPER_CHANGED",
            -> refreshAll(context)
        }
    }

    companion object {
        private val lessonIds = listOf(
            LessonViewIds(R.id.widget_lesson_1, R.id.widget_lesson_1_surface, R.id.widget_lesson_1_content, R.id.widget_lesson_1_time_surface, R.id.widget_lesson_1_time, R.id.widget_lesson_1_title, R.id.widget_lesson_1_room_chip, R.id.widget_lesson_1_room_surface, R.id.widget_lesson_1_room),
            LessonViewIds(R.id.widget_lesson_2, R.id.widget_lesson_2_surface, R.id.widget_lesson_2_content, R.id.widget_lesson_2_time_surface, R.id.widget_lesson_2_time, R.id.widget_lesson_2_title, R.id.widget_lesson_2_room_chip, R.id.widget_lesson_2_room_surface, R.id.widget_lesson_2_room),
            LessonViewIds(R.id.widget_lesson_3, R.id.widget_lesson_3_surface, R.id.widget_lesson_3_content, R.id.widget_lesson_3_time_surface, R.id.widget_lesson_3_time, R.id.widget_lesson_3_title, R.id.widget_lesson_3_room_chip, R.id.widget_lesson_3_room_surface, R.id.widget_lesson_3_room),
            LessonViewIds(R.id.widget_lesson_4, R.id.widget_lesson_4_surface, R.id.widget_lesson_4_content, R.id.widget_lesson_4_time_surface, R.id.widget_lesson_4_time, R.id.widget_lesson_4_title, R.id.widget_lesson_4_room_chip, R.id.widget_lesson_4_room_surface, R.id.widget_lesson_4_room),
        )

        private const val EXPANDED_HEIGHT_DP = 110f
        private const val LARGE_HEIGHT_DP = 160f
        private const val CLASS_START_TOLERANCE_MS = 5 * 60 * 1000L
        private const val CLASS_END_TOLERANCE_MS = 15 * 60 * 1000L
        private val nonWordCharacters = Regex("[^\\p{L}\\p{N}]+")
        private val repeatedWhitespace = Regex("\\s+")

        private data class LessonViewIds(
            val row: Int,
            val surface: Int,
            val content: Int,
            val timeSurface: Int,
            val time: Int,
            val title: Int,
            val roomChip: Int,
            val roomSurface: Int,
            val room: Int,
        )

        private enum class WidgetSizeMode(
            val isExpanded: Boolean,
            val lessonCapacity: Int,
        ) {
            COMPACT(isExpanded = false, lessonCapacity = 4),
            EXPANDED(isExpanded = true, lessonCapacity = 4),
            LARGE(isExpanded = true, lessonCapacity = 4),
        }

        fun refreshAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, ScheduleWidgetProvider::class.java))
            if (ids.isNotEmpty()) refresh(context, ids)
        }

        fun buildPinPreview(context: Context): RemoteViews =
            buildViews(context, WidgetSizeMode.COMPACT, includeClickIntents = false)

        private fun refresh(context: Context, appWidgetIds: IntArray) {
            if (appWidgetIds.isEmpty()) return
            val manager = AppWidgetManager.getInstance(context)
            appWidgetIds.forEach { id ->
                manager.updateAppWidget(id, responsiveViews(context, manager, id))
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) notifyLegacyCollection(manager, id)
            }
            WidgetUpdateScheduler.scheduleNext(context)
        }

        private fun responsiveViews(context: Context, manager: AppWidgetManager, appWidgetId: Int): RemoteViews {
            val options = manager.getAppWidgetOptions(appWidgetId)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val sizes = BundleCompat.getParcelableArrayList(
                    options,
                    AppWidgetManager.OPTION_APPWIDGET_SIZES,
                    SizeF::class.java,
                )
                if (!sizes.isNullOrEmpty()) {
                    val viewsBySize = sizes.distinct().associateWith { size ->
                        buildViews(context, modeForHeight(size.height), appWidgetId = appWidgetId)
                    }
                    return RemoteViews(viewsBySize)
                }
            }
            val height = maxOf(
                options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0),
                options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0),
            )
            return buildViews(context, modeForHeight(height.toFloat()), appWidgetId = appWidgetId)
        }

        private fun modeForHeight(heightDp: Float): WidgetSizeMode = when {
            heightDp >= LARGE_HEIGHT_DP -> WidgetSizeMode.LARGE
            heightDp >= EXPANDED_HEIGHT_DP -> WidgetSizeMode.EXPANDED
            else -> WidgetSizeMode.COMPACT
        }

        private fun buildViews(
            context: Context,
            sizeMode: WidgetSizeMode,
            includeClickIntents: Boolean = true,
            appWidgetId: Int? = null,
        ): RemoteViews {
            val config = ScheduleStore.load(context)
            val zone = ZoneId.systemDefault()
            val now = java.time.LocalDateTime.now(zone)
            val displayDate = ScheduleEngine.currentDisplayDate(now, zone, config)
            val week = ScheduleEngine.weekFor(displayDate, config)
            val plan = config.plan(week, displayDate.dayOfWeek)
            val palette = WidgetColors.resolve(context, config)
            val views = RemoteViews(context.packageName, R.layout.widget_schedule)
            val locale = Locale.forLanguageTag("ru")
            val dayName = displayDate.format(DateTimeFormatter.ofPattern("EEEE", locale))
                .replaceFirstChar { it.titlecase(locale) }
            val dayDate = displayDate.format(DateTimeFormatter.ofPattern("d MMMM", locale))
            views.setTextViewText(R.id.widget_day_name, dayName)
            views.setTextViewText(R.id.widget_day_date, dayDate)
            views.setTextViewText(R.id.widget_week, "НЕДЕЛЯ $week")
            views.setTextColor(R.id.widget_day_name, palette.surfaceText)
            views.setTextColor(R.id.widget_day_date, palette.surfaceText)
            views.setTextColor(R.id.widget_week, palette.eventDateText)
            views.setTextColor(R.id.widget_calendar_title, palette.eventDateText)
            views.setTextColor(R.id.widget_no_classes_text, palette.pillText)
            views.setTextColor(R.id.widget_schedule_more_text, palette.pillText)
            views.setTextColor(R.id.widget_events_empty, palette.pillText)
            applyTextSizes(context, views, sizeMode, denseSchedule = !sizeMode.isExpanded && plan.lessons.size >= 4)

            views.setInt(R.id.widget_surface, "setColorFilter", palette.surface)
            (lessonIds.map { it.surface } + R.id.widget_no_classes_surface + R.id.widget_schedule_more_surface)
                .forEach { views.setInt(it, "setColorFilter", palette.pill) }
            lessonIds.flatMap { listOf(it.timeSurface, it.roomSurface) }
                .forEach { views.setInt(it, "setColorFilter", palette.heading) }
            lessonIds.forEach { row ->
                views.setTextColor(row.time, palette.eventDateText)
                views.setTextColor(row.title, palette.pillText)
                views.setTextColor(row.room, palette.eventDateText)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val headingTint = ColorStateList.valueOf(palette.heading)
                listOf(R.id.widget_week, R.id.widget_calendar_title).forEach { viewId ->
                    views.setColorStateList(viewId, "setBackgroundTintList", headingTint)
                }
            }
            views.setInt(R.id.widget_divider, "setBackgroundColor", ColorUtils.blendARGB(palette.surface, palette.pill, 0.5f))
            views.setContentDescription(
                R.id.widget_schedule_panel,
                "Расписание на ${displayDate.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", locale))} · неделя $week",
            )
            views.setEmptyView(R.id.widget_events_list, R.id.widget_events_empty)

            bindDay(views, plan, lessonIds, R.id.widget_no_classes, sizeMode, palette)

            if (includeClickIntents) {
                views.setOnClickPendingIntent(R.id.widget_schedule_panel, appPendingIntent(context))
                views.setOnClickPendingIntent(R.id.widget_schedule_header, appPendingIntent(context))
                views.setOnClickPendingIntent(
                    R.id.widget_calendar_title,
                    calendarPendingIntent(context, now.toLocalDate()),
                )
                views.setOnClickPendingIntent(R.id.widget_root, appPendingIntent(context))
                views.setOnClickPendingIntent(R.id.widget_calendar_panel, calendarPendingIntent(context, now.toLocalDate()))
                if (appWidgetId != null) attachCalendarCollection(context, views, appWidgetId)
            }
            return views
        }

        private fun attachCalendarCollection(context: Context, views: RemoteViews, appWidgetId: Int) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val config = ScheduleStore.load(context)
                val palette = WidgetColors.resolve(context, config)
                val items = RemoteViews.RemoteCollectionItems.Builder()
                    .setHasStableIds(true)
                    .setViewTypeCount(1)
                if (!CalendarEvents.hasPermission(context)) {
                    items.addItem(Long.MIN_VALUE, eventRowRemoteViews(context, null, "Разреши доступ к календарю в приложении", palette))
                } else {
                    val events = upcomingCalendarEvents(context)
                    if (events.isEmpty()) {
                        items.addItem(Long.MIN_VALUE, eventRowRemoteViews(context, null, "На ближайшие 7 дней событий нет", palette))
                    } else {
                        events.forEach { event ->
                            items.addItem(event.id xor event.beginMillis, eventRowRemoteViews(context, event, null, palette))
                        }
                    }
                }
                views.setRemoteAdapter(R.id.widget_events_list, items.build())
            } else {
                val serviceIntent = Intent(context, CalendarEventWidgetService::class.java)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                serviceIntent.data = Uri.parse(serviceIntent.toUri(Intent.URI_INTENT_SCHEME))
                setLegacyRemoteAdapter(views, serviceIntent)
            }
            views.setPendingIntentTemplate(R.id.widget_events_list, eventPendingIntentTemplate(context, appWidgetId))
        }

        @Suppress("DEPRECATION")
        private fun setLegacyRemoteAdapter(views: RemoteViews, intent: Intent) {
            views.setRemoteAdapter(R.id.widget_events_list, intent)
        }

        @Suppress("DEPRECATION")
        private fun notifyLegacyCollection(manager: AppWidgetManager, appWidgetId: Int) {
            manager.notifyAppWidgetViewDataChanged(appWidgetId, R.id.widget_events_list)
        }

        private fun applyTextSizes(
            context: Context,
            views: RemoteViews,
            sizeMode: WidgetSizeMode,
            denseSchedule: Boolean,
        ) {
            val lessonSize = when (sizeMode) {
                WidgetSizeMode.COMPACT -> if (denseSchedule) 10f else 12f
                WidgetSizeMode.EXPANDED -> 14f
                WidgetSizeMode.LARGE -> 16f
            }
            val roomSize = when (sizeMode) {
                WidgetSizeMode.COMPACT -> if (denseSchedule) 9f else 10f
                WidgetSizeMode.EXPANDED -> 12f
                WidgetSizeMode.LARGE -> 13f
            }
            val dayNameSize = when (sizeMode) {
                WidgetSizeMode.COMPACT -> 12f
                WidgetSizeMode.EXPANDED -> 15f
                WidgetSizeMode.LARGE -> 17f
            }
            views.setTextViewTextSize(R.id.widget_day_name, TypedValue.COMPLEX_UNIT_SP, dayNameSize)
            views.setTextViewTextSize(
                R.id.widget_day_date,
                TypedValue.COMPLEX_UNIT_SP,
                when (sizeMode) {
                    WidgetSizeMode.COMPACT -> 10f
                    WidgetSizeMode.EXPANDED -> 11f
                    WidgetSizeMode.LARGE -> 12f
                },
            )
            views.setTextViewTextSize(R.id.widget_week, TypedValue.COMPLEX_UNIT_SP, if (sizeMode.isExpanded) 9f else 8f)
            views.setTextViewTextSize(
                R.id.widget_calendar_title,
                TypedValue.COMPLEX_UNIT_SP,
                when (sizeMode) {
                    WidgetSizeMode.COMPACT -> 9f
                    WidgetSizeMode.EXPANDED -> 10f
                    WidgetSizeMode.LARGE -> 11f
                },
            )
            views.setTextViewTextSize(R.id.widget_no_classes_text, TypedValue.COMPLEX_UNIT_SP, lessonSize)
            views.setTextViewTextSize(R.id.widget_schedule_more_text, TypedValue.COMPLEX_UNIT_SP, if (sizeMode.isExpanded) 13f else 11f)
            views.setViewPadding(
                R.id.widget_events_list,
                0,
                2.dpToPixels(context),
                0,
                2.dpToPixels(context),
            )
            val lessonVerticalPadding = when (sizeMode) {
                WidgetSizeMode.COMPACT -> 0
                WidgetSizeMode.EXPANDED -> 2
                WidgetSizeMode.LARGE -> 5
            }.dpToPixels(context)
            val chipVerticalPadding = when (sizeMode) {
                WidgetSizeMode.COMPACT -> 0
                WidgetSizeMode.EXPANDED -> 2
                WidgetSizeMode.LARGE -> 3
            }.dpToPixels(context)
            lessonIds.forEach { row ->
                views.setTextViewTextSize(row.time, TypedValue.COMPLEX_UNIT_SP, lessonSize)
                views.setTextViewTextSize(row.title, TypedValue.COMPLEX_UNIT_SP, lessonSize)
                views.setTextViewTextSize(row.room, TypedValue.COMPLEX_UNIT_SP, roomSize)
                views.setInt(row.title, "setMaxLines", if (sizeMode.isExpanded) 2 else 1)
                views.setViewPadding(row.content, 3.dpToPixels(context), lessonVerticalPadding, 3.dpToPixels(context), lessonVerticalPadding)
                views.setViewPadding(row.time, 5.dpToPixels(context), chipVerticalPadding, 5.dpToPixels(context), chipVerticalPadding)
                views.setViewPadding(row.room, 4.dpToPixels(context), chipVerticalPadding, 4.dpToPixels(context), chipVerticalPadding)
            }
        }

        private fun bindDay(
            views: RemoteViews,
            plan: ru.student.schedulewidget.data.DayPlan,
            lessonIds: List<LessonViewIds>,
            emptyMessageId: Int,
            sizeMode: WidgetSizeMode,
            palette: ru.student.schedulewidget.data.WidgetPalette,
        ) {
            val hasClasses = !plan.noClasses && plan.lessons.isNotEmpty()
            views.setViewVisibility(emptyMessageId, if (hasClasses) View.GONE else View.VISIBLE)
            val visibleLessonCount = minOf(sizeMode.lessonCapacity, lessonIds.size)
            lessonIds.forEachIndexed { index, viewId ->
                val lesson = plan.lessons.getOrNull(index.takeIf { it < visibleLessonCount } ?: -1)
                if (!hasClasses || lesson == null) {
                    views.setViewVisibility(viewId.row, View.GONE)
                } else {
                    val title = lesson.title.trim()
                    val room = lesson.room.trim()
                    views.setTextViewText(viewId.time, "${lesson.start}–${lesson.end}")
                    views.setTextViewText(viewId.title, title)
                    views.setViewVisibility(viewId.title, if (title.isEmpty()) View.GONE else View.VISIBLE)
                    views.setTextViewText(viewId.room, room)
                    views.setViewVisibility(viewId.room, if (room.isEmpty()) View.GONE else View.VISIBLE)
                    views.setViewVisibility(viewId.roomChip, if (room.isEmpty()) View.GONE else View.VISIBLE)
                    views.setViewVisibility(viewId.row, View.VISIBLE)
                }
            }
            val remaining = (plan.lessons.size - visibleLessonCount).coerceAtLeast(0)
            if (hasClasses && !sizeMode.isExpanded && remaining > 0) {
                val noun = when {
                    remaining % 100 in 11..14 -> "ПАР"
                    remaining % 10 == 1 -> "ПАРА"
                    remaining % 10 in 2..4 -> "ПАРЫ"
                    else -> "ПАР"
                }
                views.setTextViewText(R.id.widget_schedule_more_text, "ЕЩЁ $remaining $noun")
                views.setTextColor(R.id.widget_schedule_more_text, palette.pillText)
                views.setViewVisibility(R.id.widget_schedule_more, View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.widget_schedule_more, View.GONE)
            }
        }

        fun upcomingCalendarEvents(context: Context): List<CalendarEvent> {
            if (!CalendarEvents.hasPermission(context)) return emptyList()
            val config = ScheduleStore.load(context)
            val zone = ZoneId.systemDefault()
            return CalendarEvents.upcoming(context)
                .sortedWith(compareBy<CalendarEvent> { it.beginMillis }.thenBy { it.endMillis })
                .filterNot { event -> duplicatesLesson(event, config, zone) }
        }

        private fun duplicatesLesson(
            event: CalendarEvent,
            config: ScheduleConfig,
            zone: ZoneId,
        ): Boolean {
            val eventStart = Instant.ofEpochMilli(event.beginMillis).atZone(zone)
            val eventDate = eventStart.toLocalDate()
            val eventPlan = config.plan(ScheduleEngine.weekFor(eventDate, config), eventDate.dayOfWeek)
            if (eventPlan.noClasses || eventPlan.lessons.isEmpty()) return false
            val eventTitle = normalizeMatchText(event.title)
            val eventLocation = normalizeMatchText(event.location)

            return eventPlan.lessons.any { lesson ->
                val lessonTitle = normalizeMatchText(lesson.title)
                val exactTitle = lessonTitle.isNotEmpty() && eventTitle == lessonTitle
                val similarTitle = titlesReferToSameLesson(eventTitle, lessonTitle)
                if (event.allDay) return@any exactTitle || similarTitle

                val expectedStart = eventDate.atTime(ScheduleEngine.parseTime(lesson.start))
                    .atZone(zone).toInstant().toEpochMilli()
                if (abs(event.beginMillis - expectedStart) > CLASS_START_TOLERANCE_MS) {
                    return@any false
                }
                val expectedEnd = eventDate.atTime(ScheduleEngine.parseTime(lesson.end))
                    .atZone(zone).toInstant().toEpochMilli()
                val endMatches = abs(event.endMillis - expectedEnd) <= CLASS_END_TOLERANCE_MS
                val room = normalizeMatchText(lesson.room)
                val sameRoom = room.isNotEmpty() && eventLocation.contains(room)

                exactTitle || (endMatches && (similarTitle || sameRoom))
            }
        }

        private fun titlesReferToSameLesson(first: String, second: String): Boolean {
            if (first.isEmpty() || second.isEmpty()) return false
            val firstWords = first.split(' ').filter { it.length >= 3 }.toSet()
            val secondWords = second.split(' ').filter { it.length >= 3 }.toSet()
            if (firstWords.isEmpty() || secondWords.isEmpty()) return false
            val matchingWords = firstWords.count { a ->
                secondWords.any { b ->
                    a == b || (minOf(a.length, b.length) >= 5 && (a.startsWith(b) || b.startsWith(a)))
                }
            }
            val largerTitleWordCount = maxOf(firstWords.size, secondWords.size)
            return matchingWords >= 2 && matchingWords * 5 >= largerTitleWordCount * 4
        }

        private fun normalizeMatchText(value: String): String = value
            .lowercase(Locale.ROOT)
            .replace('ё', 'е')
            .replace(nonWordCharacters, " ")
            .trim()
            .replace(repeatedWhitespace, " ")

        private fun Int.dpToPixels(context: Context): Int =
            (this * context.resources.displayMetrics.density).roundToInt()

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

        private fun eventPendingIntentTemplate(context: Context, appWidgetId: Int): PendingIntent {
            val intent = Intent(context, CalendarEventClickActivity::class.java)
            return PendingIntent.getActivity(
                context,
                2_000 + appWidgetId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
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
