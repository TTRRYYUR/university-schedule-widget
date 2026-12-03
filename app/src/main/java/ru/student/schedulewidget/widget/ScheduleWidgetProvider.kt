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
import android.os.Bundle
import android.os.Build
import android.provider.CalendarContract
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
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
import ru.student.schedulewidget.data.WidgetTheme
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
            R.id.widget_event_4,
        )

        private const val EXPANDED_HEIGHT_DP = 110f
        private const val LARGE_HEIGHT_DP = 160f
        private const val CLASS_START_TOLERANCE_MS = 5 * 60 * 1000L
        private const val CLASS_END_TOLERANCE_MS = 15 * 60 * 1000L
        private val nonWordCharacters = Regex("[^\\p{L}\\p{N}]+")
        private val repeatedWhitespace = Regex("\\s+")

        private data class LessonViewIds(
            val row: Int,
            val time: Int,
            val title: Int,
            val room: Int,
        )

        private enum class WidgetSizeMode(
            val isExpanded: Boolean,
            val lessonCapacity: Int,
            val eventCapacity: Int,
        ) {
            COMPACT(isExpanded = false, lessonCapacity = 4, eventCapacity = 2),
            EXPANDED(isExpanded = true, lessonCapacity = 4, eventCapacity = 3),
            LARGE(isExpanded = true, lessonCapacity = 4, eventCapacity = 4),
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
            appWidgetIds.forEach { id -> manager.updateAppWidget(id, responsiveViews(context, manager, id)) }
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
                        buildViews(context, modeForHeight(size.height))
                    }
                    return RemoteViews(viewsBySize)
                }
            }
            val height = maxOf(
                options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0),
                options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0),
            )
            return buildViews(context, modeForHeight(height.toFloat()))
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
        ): RemoteViews {
            val config = ScheduleStore.load(context)
            val zone = ZoneId.systemDefault()
            val now = java.time.LocalDateTime.now(zone)
            val displayDate = ScheduleEngine.currentDisplayDate(now, zone, config)
            val week = ScheduleEngine.weekFor(displayDate, config)
            val plan = config.plan(week, displayDate.dayOfWeek)
            val accent = accentColor(context, config.theme)
            val views = RemoteViews(context.packageName, R.layout.widget_schedule)
            val rowColor = ColorUtils.blendARGB(Color.WHITE, accent, 0.16f)
            val headingColor = ColorUtils.blendARGB(Color.WHITE, accent, 0.25f)
            val surfaceColor = ColorUtils.blendARGB(Color.parseColor("#F7F8F3"), accent, 0.04f)
            val locale = Locale.forLanguageTag("ru")
            val dayDatePattern = "EEEE, d.MM"
            val dayDate = displayDate.format(DateTimeFormatter.ofPattern(dayDatePattern, locale))
                .replaceFirstChar { it.titlecase(locale) }
            views.setTextViewText(R.id.widget_day_date, dayDate)
            views.setTextViewText(R.id.widget_week, "НЕДЕЛЯ $week")
            views.setTextColor(R.id.widget_week, accent)
            views.setTextColor(R.id.widget_calendar_title, accent)
            applyTextSizes(context, views, sizeMode, denseSchedule = !sizeMode.isExpanded && plan.lessons.size >= 4)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val rowTint = ColorStateList.valueOf(rowColor)
                val headingTint = ColorStateList.valueOf(headingColor)
                (lessonIds.map { it.row } + eventIds + R.id.widget_no_classes + R.id.widget_schedule_more +
                    R.id.widget_event_more).forEach { viewId ->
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

            bindDay(views, plan, lessonIds, R.id.widget_no_classes, sizeMode, accent)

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
                    .filterNot { event -> duplicatesLesson(event, config, zone) }
                val eventCapacity = sizeMode.eventCapacity
                val visibleEventCount = if (events.size > eventCapacity) eventCapacity - 1 else minOf(events.size, eventCapacity)
                eventIds.forEachIndexed { index, viewId ->
                    val event = events.getOrNull(index.takeIf { it < visibleEventCount } ?: -1)
                    if (event == null) {
                        val showEmptyMessage = events.isEmpty() && index == 0
                        if (showEmptyMessage) views.setTextViewText(viewId, "Нет событий")
                        views.setViewVisibility(viewId, if (showEmptyMessage) View.VISIBLE else View.GONE)
                    } else {
                        views.setTextViewText(viewId, styledEventLabel(event, zone, accent, multiLine = sizeMode.isExpanded))
                        views.setViewVisibility(viewId, View.VISIBLE)
                        if (includeClickIntents) {
                            views.setOnClickPendingIntent(
                                viewId,
                                eventPendingIntent(context, event.id, event.beginMillis, event.endMillis),
                            )
                        }
                    }
                }
                if (events.size > eventCapacity) {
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
            val eventSize = when (sizeMode) {
                WidgetSizeMode.COMPACT -> 11f
                WidgetSizeMode.EXPANDED -> 12f
                WidgetSizeMode.LARGE -> 12f
            }
            val daySize = when (sizeMode) {
                WidgetSizeMode.COMPACT -> if (denseSchedule) 10f else 11f
                WidgetSizeMode.EXPANDED -> 14f
                WidgetSizeMode.LARGE -> 16f
            }
            views.setTextViewTextSize(R.id.widget_day_date, TypedValue.COMPLEX_UNIT_SP, daySize)
            val weekSize = when {
                sizeMode.isExpanded -> 12f
                denseSchedule -> 8f
                else -> 9f
            }
            views.setTextViewTextSize(R.id.widget_week, TypedValue.COMPLEX_UNIT_SP, weekSize)
            views.setTextViewTextSize(R.id.widget_calendar_title, TypedValue.COMPLEX_UNIT_SP, eventSize + 2f)
            views.setTextViewTextSize(R.id.widget_no_classes, TypedValue.COMPLEX_UNIT_SP, lessonSize)
            views.setTextViewTextSize(R.id.widget_schedule_more, TypedValue.COMPLEX_UNIT_SP, if (sizeMode.isExpanded) 13f else 11f)
            views.setTextViewTextSize(R.id.widget_event_more, TypedValue.COMPLEX_UNIT_SP, eventSize)
            val lessonVerticalPadding = when (sizeMode) {
                WidgetSizeMode.COMPACT -> 0
                WidgetSizeMode.EXPANDED -> 2
                WidgetSizeMode.LARGE -> 5
            }.dpToPixels(context)
            lessonIds.forEach { row ->
                views.setTextViewTextSize(row.time, TypedValue.COMPLEX_UNIT_SP, lessonSize)
                views.setTextViewTextSize(row.title, TypedValue.COMPLEX_UNIT_SP, lessonSize)
                views.setTextViewTextSize(row.room, TypedValue.COMPLEX_UNIT_SP, roomSize)
                views.setViewPadding(row.row, 6.dpToPixels(context), lessonVerticalPadding, 6.dpToPixels(context), lessonVerticalPadding)
            }
            val eventVerticalPadding = when (sizeMode) {
                WidgetSizeMode.COMPACT -> 1
                WidgetSizeMode.EXPANDED -> 1
                WidgetSizeMode.LARGE -> 2
            }.dpToPixels(context)
            eventIds.forEach {
                views.setTextViewTextSize(it, TypedValue.COMPLEX_UNIT_SP, eventSize)
                views.setInt(it, "setMaxLines", if (sizeMode.isExpanded) 2 else 1)
                views.setViewPadding(it, 8.dpToPixels(context), eventVerticalPadding, 8.dpToPixels(context), eventVerticalPadding)
            }
            views.setViewPadding(
                R.id.widget_event_more,
                8.dpToPixels(context),
                eventVerticalPadding,
                8.dpToPixels(context),
                eventVerticalPadding,
            )
        }

        private fun bindDay(
            views: RemoteViews,
            plan: ru.student.schedulewidget.data.DayPlan,
            lessonIds: List<LessonViewIds>,
            emptyMessageId: Int,
            sizeMode: WidgetSizeMode,
            accent: Int,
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
                    views.setTextViewText(viewId.title, title.takeIf(String::isNotEmpty)?.let { "· $it" }.orEmpty())
                    views.setViewVisibility(viewId.title, if (title.isEmpty()) View.GONE else View.VISIBLE)
                    views.setTextViewText(viewId.room, room.takeIf(String::isNotEmpty)?.let { "· $it" }.orEmpty())
                    views.setViewVisibility(viewId.room, if (room.isEmpty()) View.GONE else View.VISIBLE)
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
                views.setTextViewText(R.id.widget_schedule_more, "ЕЩЁ $remaining $noun")
                views.setTextColor(R.id.widget_schedule_more, accent)
                views.setViewVisibility(R.id.widget_schedule_more, View.VISIBLE)
            } else {
                views.setViewVisibility(R.id.widget_schedule_more, View.GONE)
            }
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

        private fun styledEventLabel(event: CalendarEvent, zone: ZoneId, accent: Int, multiLine: Boolean): CharSequence {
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
            val prefix = listOf(dateLabel, time).filter(String::isNotBlank).joinToString(if (multiLine) "  ·  " else " ")
            val titleSeparator = if (multiLine) "\n" else "  ·  "
            val label = "$prefix$titleSeparator$title"
            val styled = SpannableString(label)
            styled.setSpan(ForegroundColorSpan(accent), 0, dateLabel.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            styled.setSpan(StyleSpan(Typeface.BOLD), 0, dateLabel.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            styled.setSpan(RelativeSizeSpan(0.9f), 0, dateLabel.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (time.isNotEmpty()) {
                val timeStart = dateLabel.length + if (multiLine) 5 else 1
                styled.setSpan(
                    ForegroundColorSpan(Color.parseColor("#707070")),
                    timeStart,
                    timeStart + time.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
                styled.setSpan(RelativeSizeSpan(0.9f), timeStart, timeStart + time.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            val titleStart = prefix.length + titleSeparator.length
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
