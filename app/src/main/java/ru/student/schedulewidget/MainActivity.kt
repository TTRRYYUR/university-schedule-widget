package ru.student.schedulewidget

import android.Manifest
import android.app.AlarmManager
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.graphics.Color as AndroidColor
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ru.student.schedulewidget.calendar.CalendarEvents
import ru.student.schedulewidget.data.DayPlan
import ru.student.schedulewidget.data.Lesson
import ru.student.schedulewidget.data.ScheduleConfig
import ru.student.schedulewidget.data.ScheduleStore
import ru.student.schedulewidget.data.WidgetTheme
import ru.student.schedulewidget.data.WidgetColors
import ru.student.schedulewidget.widget.ScheduleWidgetProvider
import ru.student.schedulewidget.widget.WidgetUpdateScheduler
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

class MainActivity : ComponentActivity() {
    private var refreshPermissions: (() -> Unit)? = null

    override fun onResume() {
        super.onResume()
        refreshPermissions?.invoke()
        ScheduleWidgetProvider.refreshAll(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ScheduleSetupScreen(onPermissionRefresh = { refreshPermissions = it }) }
    }
}

@Composable
private fun ScheduleSetupScreen(onPermissionRefresh: ((() -> Unit) -> Unit)) {
    val context = LocalContext.current
    val activity = context as ComponentActivity
    var config by remember { mutableStateOf(ScheduleStore.load(context)) }
    var selectedWeek by remember { mutableStateOf(1) }
    var selectedDay by remember { mutableStateOf(DayOfWeek.MONDAY) }
    val calendarGranted = remember { mutableStateOf(CalendarEvents.hasPermission(context)) }
    val exactAlarmGranted = remember { mutableStateOf(hasExactAlarmAccess(context)) }

    onPermissionRefresh {
        calendarGranted.value = CalendarEvents.hasPermission(context)
        exactAlarmGranted.value = hasExactAlarmAccess(context)
    }

    val calendarPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        calendarGranted.value = granted
        ScheduleWidgetProvider.refreshAll(context)
    }

    LaunchedEffect(Unit) {
        val preferences = context.getSharedPreferences("schedule_widget", Context.MODE_PRIVATE)
        if (!calendarGranted.value && !preferences.getBoolean("calendar_prompt_shown", false)) {
            preferences.edit().putBoolean("calendar_prompt_shown", true).apply()
            calendarPermission.launch(Manifest.permission.READ_CALENDAR)
        }
    }

    LaunchedEffect(config) {
        ScheduleStore.save(context, config)
        kotlinx.coroutines.delay(350)
        ScheduleWidgetProvider.refreshAll(context)
        WidgetUpdateScheduler.scheduleNext(context)
    }

    val colorScheme = lightColorScheme(primary = Color(WidgetColors.resolve(context, config).accent))

    MaterialTheme(colorScheme = colorScheme) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text("Моё расписание", fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Text("Настрой две учебные недели — они будут чередоваться автоматически.", color = MaterialTheme.colorScheme.onSurfaceVariant)

                PermissionCard(
                    calendarGranted = calendarGranted.value,
                    exactAlarmGranted = exactAlarmGranted.value,
                    onCalendarClick = { calendarPermission.launch(Manifest.permission.READ_CALENDAR) },
                    onExactAlarmClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            runCatching {
                                activity.startActivity(
                                    Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                                        data = Uri.parse("package:${activity.packageName}")
                                    },
                                )
                            }.onFailure {
                                Toast.makeText(context, "Открой настройки специальных разрешений вручную", Toast.LENGTH_LONG).show()
                            }
                        } else {
                            exactAlarmGranted.value = true
                        }
                    },
                )

                CycleCard(config = config, onConfigChange = { config = it })

                Text("Расписание занятий", fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = selectedWeek == 1, onClick = { selectedWeek = 1 }, label = { Text("Неделя 1") })
                    FilterChip(selected = selectedWeek == 2, onClick = { selectedWeek = 2 }, label = { Text("Неделя 2") })
                }

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    WEEKDAYS.forEach { (day, short) ->
                        FilterChip(selected = selectedDay == day, onClick = { selectedDay = day }, label = { Text(short) })
                    }
                }

                val dayPlan = config.plan(selectedWeek, selectedDay)
                val nextLesson = suggestedNextLesson(dayPlan.lessons)
                DayEditor(
                    day = selectedDay,
                    plan = dayPlan,
                    nextLesson = nextLesson,
                    onSetNoClasses = {
                        config = config.withPlan(selectedWeek, selectedDay, DayPlan(noClasses = true))
                    },
                    onAddLesson = {
                        if (dayPlan.lessons.size < 4) {
                            config = config.withPlan(
                                selectedWeek,
                                selectedDay,
                                DayPlan(noClasses = false, lessons = dayPlan.lessons + nextLesson),
                            )
                        }
                    },
                    onChangeLesson = { index, lesson ->
                        val lessons = dayPlan.lessons.toMutableList().apply { set(index, lesson) }
                        config = config.withPlan(selectedWeek, selectedDay, DayPlan(noClasses = false, lessons = lessons))
                    },
                    onDeleteLesson = { index ->
                        val lessons = dayPlan.lessons.toMutableList().apply { removeAt(index) }
                        config = config.withPlan(
                            selectedWeek,
                            selectedDay,
                            DayPlan(noClasses = lessons.isEmpty(), lessons = lessons),
                        )
                    },
                )

                ThemeCard(
                    theme = config.theme,
                    onSelect = { selectedTheme ->
                        config = config.copy(theme = selectedTheme, surfaceColorHex = null, pillColorHex = null)
                    },
                )
                WidgetColorSettings(
                    theme = config.theme,
                    surfaceColorHex = config.surfaceColorHex,
                    onSurfaceColorChange = { config = config.copy(surfaceColorHex = it) },
                    pillColorHex = config.pillColorHex,
                    onPillColorChange = { config = config.copy(pillColorHex = it) },
                )

                Button(
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    onClick = { requestWidgetPin(context) },
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Text("Добавить виджет на экран", fontSize = 16.sp)
                }
                Text(
                    "Виджет занимает примерно 4 значка по ширине и 1 ряд по высоте. Вверху — день, дата, неделя и напоминания; ниже слева расписание, справа календарь.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun PermissionCard(
    calendarGranted: Boolean,
    exactAlarmGranted: Boolean,
    onCalendarClick: () -> Unit,
    onExactAlarmClick: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Доступы", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            Text(
                if (calendarGranted) "✓ Samsung Calendar подключён" else "Нужен доступ к событиям календаря",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!calendarGranted) OutlinedButton(onClick = onCalendarClick) { Text("Разрешить календарь") }
            Text(
                if (exactAlarmGranted) "✓ Точное обновление виджета разрешено" else "Разреши точное обновление в настройках Android",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!exactAlarmGranted) OutlinedButton(onClick = onExactAlarmClick) { Text("Настроить обновление") }
            Text("Уведомления приложение не отправляет — напоминания остаются в Samsung Calendar.", fontSize = 12.sp)
        }
    }
}

@Composable
private fun CycleCard(config: ScheduleConfig, onConfigChange: (ScheduleConfig) -> Unit) {
    val context = LocalContext.current
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Начало чередования недель", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
            Text("Укажи дату, когда началась одна из учебных недель.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = {
                DatePickerDialog(
                    context,
                    { _, year, month, day -> onConfigChange(config.copy(cycleStart = LocalDate.of(year, month + 1, day))) },
                    config.cycleStart.year,
                    config.cycleStart.monthValue - 1,
                    config.cycleStart.dayOfMonth,
                ).show()
            }) {
                Text("Дата: ${config.cycleStart.format(DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.forLanguageTag("ru")))}")
            }
            Text("Какой номер недели был в эту дату?", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = config.cycleStartWeek == 1, onClick = { onConfigChange(config.copy(cycleStartWeek = 1)) })
                Text("Неделя 1")
                RadioButton(selected = config.cycleStartWeek == 2, onClick = { onConfigChange(config.copy(cycleStartWeek = 2)) })
                Text("Неделя 2")
            }
        }
    }
}

@Composable
private fun DayEditor(
    day: DayOfWeek,
    plan: DayPlan,
    nextLesson: Lesson,
    onSetNoClasses: () -> Unit,
    onAddLesson: () -> Unit,
    onChangeLesson: (Int, Lesson) -> Unit,
    onDeleteLesson: (Int) -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("${dayLabel(day)} · до 4 занятий", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            if (plan.noClasses || plan.lessons.isEmpty()) {
                Text("В этот день занятий нет.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                plan.lessons.forEachIndexed { index, lesson ->
                    LessonEditor(index + 1, lesson, onChange = { onChangeLesson(index, it) }, onDelete = { onDeleteLesson(index) })
                }
            }
            if (plan.lessons.size < 4) {
                val suggestionLabel = if (plan.lessons.isEmpty()) "Первое занятие" else "Следующий интервал"
                Text(
                    "$suggestionLabel: ${nextLesson.start}–${nextLesson.end}",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (plan.lessons.size < 4) Button(onClick = onAddLesson) { Text("Добавить пару") }
                if (!plan.noClasses || plan.lessons.isNotEmpty()) {
                    OutlinedButton(onClick = onSetNoClasses) { Text("Занятий нет") }
                }
            }
        }
    }
}

@Composable
private fun LessonEditor(number: Int, lesson: Lesson, onChange: (Lesson) -> Unit, onDelete: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Занятие $number", fontWeight = FontWeight.Medium)
                TextButton(onClick = onDelete) { Text("Удалить") }
            }
            OutlinedTextField(
                value = lesson.title,
                onValueChange = { onChange(lesson.copy(title = it)) },
                label = { Text("Название: предмет, лаба, семестровая…") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                TimeButton("Начало", lesson.start, Modifier.weight(1f)) { onChange(lesson.copy(start = it)) }
                TimeButton("Конец", lesson.end, Modifier.weight(1f)) { onChange(lesson.copy(end = it)) }
            }
            OutlinedTextField(
                value = lesson.room,
                onValueChange = { onChange(lesson.copy(room = it)) },
                label = { Text("Аудитория") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }
    }
}

@Composable
private fun TimeButton(label: String, value: String, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    val context = LocalContext.current
    OutlinedButton(
        modifier = modifier,
        onClick = {
            val parsed = runCatching { LocalTime.parse(value) }.getOrDefault(LocalTime.of(8, 30))
            TimePickerDialog(
                context,
                { _, hour, minute -> onPick(String.format(Locale.ROOT, "%02d:%02d", hour, minute)) },
                parsed.hour,
                parsed.minute,
                true,
            ).show()
        },
    ) {
        Text("$label\n$value", fontSize = 12.sp, lineHeight = 16.sp)
    }
}

@Composable
private fun ThemeCard(theme: WidgetTheme, onSelect: (WidgetTheme) -> Unit) {
    val context = LocalContext.current
    val previews = remember(context) {
        WidgetTheme.entries.associateWith { choice ->
            WidgetColors.resolve(context, ScheduleConfig(theme = choice))
        }
    }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Оформление виджета", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "Автоподбор по обоям или один из пяти готовых стилей.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                WidgetTheme.entries.forEach { choice ->
                    val palette = previews.getValue(choice)
                    Surface(
                        modifier = Modifier.width(150.dp).clickable { onSelect(choice) },
                        color = Color(palette.surface),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(
                            if (theme == choice) 2.dp else 1.dp,
                            if (theme == choice) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(choice.label, color = Color(palette.accent), fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text("Фон виджета", color = Color(palette.surfaceText), fontSize = 10.sp, maxLines = 1)
                            Surface(
                                modifier = Modifier.fillMaxWidth().height(22.dp),
                                color = Color(palette.pill),
                                shape = RoundedCornerShape(7.dp),
                            ) {
                                androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                                    Text("Пара", color = Color(palette.pillText), fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                            Surface(
                                modifier = Modifier.fillMaxWidth().height(22.dp),
                                color = Color(palette.pill),
                                shape = RoundedCornerShape(7.dp),
                            ) {
                                androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                                    Text("Событие", color = Color(palette.pillText), fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
@Composable
private fun WidgetColorSettings(
    theme: WidgetTheme,
    surfaceColorHex: String?,
    onSurfaceColorChange: (String?) -> Unit,
    pillColorHex: String?,
    onPillColorChange: (String?) -> Unit,
) {
    val context = LocalContext.current
    var editing by remember { mutableStateOf<String?>(null) }
    val themePalette = remember(context, theme) {
        WidgetColors.resolve(context, ScheduleConfig(theme = theme))
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        WidgetColorOptionCard(
            title = "Фон виджета",
            selectedColor = surfaceColorHex?.let(WidgetColors::parseHex) ?: themePalette.surface,
            description = if (surfaceColorHex == null) {
                if (theme == WidgetTheme.AUTO) "Подстраивается под обои" else "Цвет выбранной темы"
            } else "Ручной цвет поверх темы",
            actionLabel = if (surfaceColorHex != null) "Цвет темы" else null,
            onAction = { onSurfaceColorChange(null) },
            onChoose = { editing = "Фон виджета" },
        )
        WidgetColorOptionCard(
            title = "Плашки занятий и событий",
            selectedColor = pillColorHex?.let(WidgetColors::parseHex) ?: themePalette.pill,
            description = if (pillColorHex == null) {
                if (theme == WidgetTheme.AUTO) "Подстраивается под обои" else "Цвет выбранной темы"
            } else "Ручной цвет поверх темы",
            actionLabel = if (pillColorHex != null) "Цвет темы" else null,
            onAction = { onPillColorChange(null) },
            onChoose = { editing = "Плашки занятий и событий" },
        )
    }

    editing?.let { title ->
        val isSurface = title == "Фон виджета"
        val selected = if (isSurface) surfaceColorHex else pillColorHex
        val initialColor = selected?.let(WidgetColors::parseHex)
            ?: if (isSurface) themePalette.surface else themePalette.pill
        ColorPickerDialog(
            title = title,
            initialColor = initialColor,
            onDismiss = { editing = null },
            onConfirm = { color ->
                val value = WidgetColors.toHex(color)
                if (isSurface) onSurfaceColorChange(value) else onPillColorChange(value)
                editing = null
            },
        )
    }
}

@Composable
private fun WidgetColorOptionCard(
    title: String,
    selectedColor: Int,
    description: String,
    actionLabel: String?,
    onAction: () -> Unit,
    onChoose: () -> Unit,
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(
                    modifier = Modifier.size(42.dp),
                    color = Color(selectedColor),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {}
                Column {
                    Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(description, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onChoose) { Text("Выбрать цвет") }
                if (actionLabel != null) {
                    Spacer(Modifier.size(6.dp))
                    TextButton(onClick = onAction) { Text(actionLabel) }
                }
            }
        }
    }
}

@Composable
private fun ColorPickerDialog(
    title: String,
    initialColor: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    val hsv = remember(initialColor) { FloatArray(3).also { AndroidColor.colorToHSV(initialColor, it) } }
    var hue by remember(initialColor) { mutableStateOf(hsv[0]) }
    var saturation by remember(initialColor) { mutableStateOf(hsv[1]) }
    var brightness by remember(initialColor) { mutableStateOf(hsv[2]) }
    val selectedColor = AndroidColor.HSVToColor(floatArrayOf(hue, saturation, brightness))
    val swatches = remember {
        listOf(
            "#DDF0D8", "#C5E7BA", "#A9D89A", "#83C879", "#5AAE55", "#31863D",
            "#D9F0EA", "#B7E3D7", "#8BD1C0", "#5DB7A5", "#D8F0F7", "#B9E4F2",
            "#91D0E8", "#6DB5DC", "#DCE7FA", "#BED2F5", "#9AB8E8", "#7898D1",
            "#E8E0F7", "#D4C4EF", "#BBA4E2", "#A783D1", "#F8E3ED", "#F1C6D9",
            "#EBA8C5", "#FCE4D7", "#F8CEB6", "#F4B98F", "#FFF1C9", "#F7DFA0",
            "#F3EDDA", "#E0D9C6", "#D6E0E2", "#B9C9CC", "#FFFFFF", "#CFD3D0",
        ).mapNotNull(WidgetColors::parseHex)
    }

    fun usePreset(color: Int) {
        val components = FloatArray(3)
        AndroidColor.colorToHSV(color, components)
        hue = components[0]
        saturation = components[1]
        brightness = components[2]
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 510.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth().height(38.dp),
                    color = Color(selectedColor),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {}
                Text("Готовые оттенки", fontWeight = FontWeight.Medium)
                swatches.chunked(6).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        row.forEach { color ->
                            Surface(
                                modifier = Modifier.size(34.dp).clickable { usePreset(color) },
                                color = Color(color),
                                shape = CircleShape,
                                border = BorderStroke(
                                    if (selectedColor == color) 3.dp else 1.dp,
                                    if (selectedColor == color) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                ),
                            ) {}
                        }
                    }
                }
                Text("Или выбери оттенок вручную", fontWeight = FontWeight.Medium)
                HueRail(hue = hue, onHueChange = { hue = it })
                ColorField(
                    hue = hue,
                    saturation = saturation,
                    brightness = brightness,
                    onChange = { s, v -> saturation = s; brightness = v },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selectedColor) }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun HueRail(hue: Float, onHueChange: (Float) -> Unit) {
    val hues = listOf(0f, 60f, 120f, 180f, 240f, 300f, 360f)
    val colors = hues.map { value -> Color(AndroidColor.HSVToColor(floatArrayOf(value, 1f, 1f))) }
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    onHueChange((down.position.x / size.width * 360f).coerceIn(0f, 360f))
                    down.consume()
                    do {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (change.pressed) {
                            onHueChange((change.position.x / size.width * 360f).coerceIn(0f, 360f))
                            change.consume()
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
    ) {
        drawRoundRect(
            brush = Brush.horizontalGradient(colors),
            cornerRadius = CornerRadius(size.height / 2f, size.height / 2f),
        )
        val x = hue / 360f * size.width
        drawCircle(Color.White, radius = size.height * 0.43f, center = Offset(x, size.height / 2f))
        drawCircle(Color.Black, radius = size.height * 0.43f, center = Offset(x, size.height / 2f), style = Stroke(width = 2.dp.toPx()))
    }
}

@Composable
private fun ColorField(
    hue: Float,
    saturation: Float,
    brightness: Float,
    onChange: (Float, Float) -> Unit,
) {
    val pureHue = Color(AndroidColor.HSVToColor(floatArrayOf(hue, 1f, 1f)))
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(150.dp)
            .pointerInput(Unit) {
                fun choose(x: Float, y: Float) {
                    onChange(
                        (x / size.width).coerceIn(0f, 1f),
                        (1f - y / size.height).coerceIn(0f, 1f),
                    )
                }
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    choose(down.position.x, down.position.y)
                    down.consume()
                    do {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: break
                        if (change.pressed) {
                            choose(change.position.x, change.position.y)
                            change.consume()
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
    ) {
        val radius = CornerRadius(14.dp.toPx(), 14.dp.toPx())
        drawRoundRect(
            brush = Brush.horizontalGradient(listOf(Color.White, pureHue)),
            cornerRadius = radius,
        )
        drawRoundRect(
            brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black)),
            cornerRadius = radius,
        )
        val position = Offset(saturation * size.width, (1f - brightness) * size.height)
        drawCircle(Color.White, radius = 9.dp.toPx(), center = position)
        drawCircle(Color.Black, radius = 9.dp.toPx(), center = position, style = Stroke(width = 2.dp.toPx()))
    }
}

private data class LessonTimeSlot(val start: LocalTime, val end: LocalTime)

private val STANDARD_LESSON_SLOTS = listOf(
    LessonTimeSlot(LocalTime.of(8, 30), LocalTime.of(10, 0)),
    LessonTimeSlot(LocalTime.of(10, 10), LocalTime.of(11, 40)),
    LessonTimeSlot(LocalTime.of(11, 50), LocalTime.of(13, 20)),
    LessonTimeSlot(LocalTime.of(13, 40), LocalTime.of(15, 10)),
    LessonTimeSlot(LocalTime.of(15, 20), LocalTime.of(16, 50)),
    LessonTimeSlot(LocalTime.of(17, 0), LocalTime.of(18, 30)),
)

private fun suggestedNextLesson(lessons: List<Lesson>): Lesson {
    val previousEnd = lessons.lastOrNull()?.end
        ?.let { value -> runCatching { LocalTime.parse(value) }.getOrNull() }
    val nextSlot = if (previousEnd == null) {
        STANDARD_LESSON_SLOTS.first()
    } else {
        val completedSlotIndex = STANDARD_LESSON_SLOTS.indexOfLast { it.end == previousEnd }
        if (completedSlotIndex >= 0) {
            STANDARD_LESSON_SLOTS.getOrNull(completedSlotIndex + 1)
        } else {
            STANDARD_LESSON_SLOTS.firstOrNull { slot ->
                !slot.start.isBefore(previousEnd.plusMinutes(10))
            }
        } ?: LessonTimeSlot(previousEnd.plusMinutes(10), previousEnd.plusMinutes(100))
    }

    return Lesson(
        title = "",
        start = formatTime(nextSlot.start),
        end = formatTime(nextSlot.end),
        room = "",
    )
}

private fun formatTime(time: LocalTime): String =
    String.format(Locale.ROOT, "%02d:%02d", time.hour, time.minute)

private val WEEKDAYS = listOf(
    DayOfWeek.MONDAY to "ПН",
    DayOfWeek.TUESDAY to "ВТ",
    DayOfWeek.WEDNESDAY to "СР",
    DayOfWeek.THURSDAY to "ЧТ",
    DayOfWeek.FRIDAY to "ПТ",
    DayOfWeek.SATURDAY to "СБ",
)

private fun dayLabel(day: DayOfWeek): String = when (day) {
    DayOfWeek.MONDAY -> "Понедельник"
    DayOfWeek.TUESDAY -> "Вторник"
    DayOfWeek.WEDNESDAY -> "Среда"
    DayOfWeek.THURSDAY -> "Четверг"
    DayOfWeek.FRIDAY -> "Пятница"
    DayOfWeek.SATURDAY -> "Суббота"
    DayOfWeek.SUNDAY -> "Воскресенье"
}

private fun hasExactAlarmAccess(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
    return (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()
}

private fun requestWidgetPin(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
        Toast.makeText(context, "Добавь виджет через меню виджетов рабочего стола", Toast.LENGTH_LONG).show()
        return
    }
    val manager = AppWidgetManager.getInstance(context)
    val provider = ComponentName(context, ScheduleWidgetProvider::class.java)
    if (manager.isRequestPinAppWidgetSupported) {
        val preview = ScheduleWidgetProvider.buildPinPreview(context)
        val extras = Bundle().apply { putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, preview) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            runCatching {
                manager.setWidgetPreview(provider, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN, preview)
            }
        }
        val accepted = manager.requestPinAppWidget(provider, extras, null)
        if (!accepted) Toast.makeText(context, "Добавь виджет через меню виджетов рабочего стола", Toast.LENGTH_LONG).show()
    } else {
        Toast.makeText(context, "Зажми экран и выбери «Виджеты» → «Расписание и календарь»", Toast.LENGTH_LONG).show()
    }
}
