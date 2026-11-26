package de.example.zeittracker

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ColBg = Color(0xFF0E1116)
private val ColCard = Color(0xFF181C24)
private val ColGreen = Color(0xFF2EBD59)
private val ColRed = Color(0xFFE5484D)
private val ColAmber = Color(0xFFF5A524)
private val ColMuted = Color(0xFF8B93A5)
private val ColText = Color(0xFFEDEFF4)
private val ColLine = Color(0xFF2A2F3A)

private val DarkScheme = darkColorScheme(
    primary = ColGreen, onPrimary = Color.White,
    background = ColBg, onBackground = ColText,
    surface = ColBg, onSurface = ColText,
    surfaceVariant = ColCard, onSurfaceVariant = ColMuted
)

private val dayFmt = DateTimeFormatter.ofPattern("EEEE, dd.MM.yyyy", Locale.GERMAN)
private val dateFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")
private val clockFmt = DateTimeFormatter.ofPattern("HH:mm")

class MainActivity : ComponentActivity() {
    private var tick by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        val store = Store(this)
        setContent {
            MaterialTheme(colorScheme = DarkScheme) {
                Surface(Modifier.fillMaxSize(), color = ColBg) { TrackerScreen(store, tick) }
            }
        }
    }

    // Kein Timer: Die Anzeige wird nur beim Oeffnen der App neu geladen.
    override fun onResume() {
        super.onResume()
        tick++
    }
}

private data class Slot(val start: Long, val end: Long?, val isBreak: Boolean)

@Composable
fun TrackerScreen(store: Store, tick: Int) {
    val ctx = LocalContext.current
    var snap by remember { mutableStateOf(store.snapshot()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showSettings by remember { mutableStateOf(false) }
    var manualDate by remember { mutableStateOf<LocalDate?>(null) }

    LaunchedEffect(tick) {
        snap = store.snapshot()
        now = System.currentTimeMillis()
    }

    fun act(block: () -> Unit) {
        block()
        snap = store.snapshot()
        now = System.currentTimeMillis()
        TimeWidget.refresh(ctx)
    }

    val today = LocalDate.now(zone)

    val saveCsv = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            ctx.contentResolver.openOutputStream(uri)?.use {
                it.write(store.snapshot().toCsv(System.currentTimeMillis()).toByteArray(Charsets.UTF_8))
            }
        }
    }

    fun shareCsv() {
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "zeiten.csv")
        file.writeText(store.snapshot().toCsv(System.currentTimeMillis()), Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, "Zeiten teilen"))
    }

    val running = snap.work.firstOrNull { it.end == null }
    val openBreak = snap.breaks.firstOrNull { it.end == null }
    val ts = snap.dayStats(today, now)
    val weekStart = today.minusDays(today.dayOfWeek.value - 1L)
    val weekNet = (0..6).sumOf { snap.dayStats(weekStart.plusDays(it.toLong()), now).net }
    val days = (snap.work.map { it.start.toDate() } + snap.breaks.map { it.start.toDate() })
        .distinct().sortedDescending()

    val statusColor = when {
        openBreak != null -> ColAmber
        running != null -> ColGreen
        else -> ColMuted
    }
    val statusText = when {
        openBreak != null -> "Pause seit ${openBreak.start.toTime()}"
        running != null -> "Eingestempelt seit ${running.start.toTime()}"
        else -> "Ausgestempelt"
    }

    LazyColumn(
        Modifier.fillMaxSize().systemBarsPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Zeittracker", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Row {
                    TextButton(onClick = { saveCsv.launch("zeiten_$today.csv") }) { Text("CSV", color = ColMuted) }
                    TextButton(onClick = { shareCsv() }) { Text("Teilen", color = ColMuted) }
                    TextButton(onClick = { showSettings = true }) { Text("⚙", color = ColMuted, fontSize = 18.sp) }
                }
            }
        }

        item {
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF243350), Color(0xFF151A24))))
                    .padding(20.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(statusColor))
                    Spacer(Modifier.width(8.dp))
                    Text(statusText, color = ColMuted)
                }
                Spacer(Modifier.height(8.dp))
                Text(formatDuration(ts.net), fontSize = 52.sp, fontWeight = FontWeight.Bold)
                Text(
                    "heute netto" + if (running != null) "  ·  Stand ${now.toTime()}" else "",
                    color = ColMuted, fontSize = 13.sp
                )
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth()) {
                    Stat("Brutto", formatDuration(ts.gross), Modifier.weight(1f))
                    Stat("Pause", formatDuration(ts.breakMs), Modifier.weight(1f))
                    Stat("Woche", formatDuration(weekNet), Modifier.weight(1f))
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BigButton("Einstempeln", R.drawable.ic_walk, ColGreen, running == null,
                        { act { store.clockIn() } }, Modifier.weight(1f))
                    BigButton("Ausstempeln", R.drawable.ic_stand, ColRed, running != null,
                        { act { store.clockOut() } }, Modifier.weight(1f))
                }
                OutlinedButton(
                    onClick = { act { if (openBreak != null) store.endBreak() else store.startBreak() } },
                    enabled = running != null,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, if (running != null) ColAmber else ColLine),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text(
                        if (openBreak != null) "Pause beenden" else "Pause starten",
                        color = if (running != null) ColAmber else ColMuted
                    )
                }
            }
        }

        item {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Verlauf", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = { manualDate = today }) { Text("+ Nachtragen", color = ColGreen) }
            }
        }
        if (days.isEmpty()) {
            item { Text("Noch keine Einträge.", color = ColMuted) }
        }
        items(days, key = { it.toString() }) { day ->
            DayCard(
                day, snap, now,
                onAdd = { manualDate = day },
                onToggle = { act { store.setNoBreak(day, day !in snap.noBreakDays) } },
                onDelete = { s -> act { if (s.isBreak) store.deleteBreak(s.start) else store.deleteWork(s.start) } }
            )
        }
    }

    manualDate?.let { d ->
        ManualDialog(
            initialDate = d,
            onSave = { isBreak, date, from, to ->
                val s = date.atTime(from).atZone(zone).toInstant().toEpochMilli()
                val e = date.atTime(to).atZone(zone).toInstant().toEpochMilli()
                act { if (isBreak) store.addBreak(s, e) else store.addWork(s, e) }
                manualDate = null
            },
            onDismiss = { manualDate = null }
        )
    }

    if (showSettings) {
        var minutes by remember { mutableIntStateOf(snap.breakMinutes) }
        var threshold by remember { mutableIntStateOf(snap.thresholdMinutes) }
        AlertDialog(
            onDismissRequest = { showSettings = false },
            containerColor = ColCard,
            title = { Text("Automatische Pause") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Stepper("Pause: $minutes Min",
                        { minutes = (minutes - 5).coerceAtLeast(0) },
                        { minutes = (minutes + 5).coerceAtMost(120) })
                    Stepper("ab ${formatDuration(threshold * 60_000L)}",
                        { threshold = (threshold - 30).coerceAtLeast(60) },
                        { threshold = (threshold + 30).coerceAtMost(720) })
                    Text(
                        "Eingetragene oder gestempelte Pausen ersetzen die Automatik. 0 Min = Automatik aus.",
                        fontSize = 12.sp, color = ColMuted
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { act { store.saveSettings(minutes, threshold) }; showSettings = false }) {
                    Text("Speichern", color = ColGreen)
                }
            },
            dismissButton = { TextButton(onClick = { showSettings = false }) { Text("Abbrechen", color = ColMuted) } }
        )
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, color = ColMuted, fontSize = 12.sp)
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun BigButton(
    label: String, icon: Int, color: Color, enabled: Boolean,
    onClick: () -> Unit, modifier: Modifier
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(20.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = color, contentColor = Color.White,
            disabledContainerColor = Color(0xFF232833), disabledContentColor = ColMuted
        ),
        modifier = modifier.height(84.dp)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(32.dp))
            Text(label, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun DayCard(
    day: LocalDate, snap: Snapshot, now: Long,
    onAdd: () -> Unit, onToggle: () -> Unit, onDelete: (Slot) -> Unit
) {
    val st = snap.dayStats(day, now)
    val slots = (snap.work.filter { it.start.toDate() == day }.map { Slot(it.start, it.end, false) } +
            snap.breaks.filter { it.start.toDate() == day }.map { Slot(it.start, it.end, true) })
        .sortedByDescending { it.start }
    val disabled = day in snap.noBreakDays

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(ColCard).padding(16.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text(day.format(dayFmt), fontWeight = FontWeight.SemiBold)
                Text(
                    "Brutto ${formatDuration(st.gross)} · Pause ${formatDuration(st.breakMs)} (${st.kind})",
                    color = ColMuted, fontSize = 12.sp
                )
            }
            Text(formatDuration(st.net), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = ColGreen)
        }
        Spacer(Modifier.height(8.dp))
        slots.forEach { s ->
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(if (s.isBreak) ColAmber else ColGreen))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        (if (s.isBreak) "Pause  " else "") + "${s.start.toTime()} – ${s.end?.toTime() ?: "läuft"}",
                        color = if (s.isBreak) ColAmber else ColText
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(formatDuration((s.end ?: now) - s.start), color = ColMuted)
                    TextButton(onClick = { onDelete(s) }) { Text("✕", color = ColMuted) }
                }
            }
        }
        Row {
            TextButton(onClick = onAdd) { Text("+ Eintrag", color = ColGreen) }
            TextButton(onClick = onToggle) {
                Text(if (disabled) "Pause wieder an" else "Pause aus", color = ColMuted)
            }
        }
    }
}

@Composable
private fun ManualDialog(
    initialDate: LocalDate,
    onSave: (Boolean, LocalDate, LocalTime, LocalTime) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    var isBreak by remember { mutableStateOf(false) }
    var date by remember { mutableStateOf(initialDate) }
    var from by remember { mutableStateOf(LocalTime.of(8, 0)) }
    var to by remember { mutableStateOf(LocalTime.of(16, 0)) }
    val valid = to.isAfter(from)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ColCard,
        title = { Text("Eintrag nachtragen") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TypeButton("Arbeit", !isBreak, ColGreen, Modifier.weight(1f)) {
                        if (isBreak) { isBreak = false; from = LocalTime.of(8, 0); to = LocalTime.of(16, 0) }
                    }
                    TypeButton("Pause", isBreak, ColAmber, Modifier.weight(1f)) {
                        if (!isBreak) { isBreak = true; from = LocalTime.of(12, 0); to = LocalTime.of(12, 30) }
                    }
                }
                PickerButton("Datum", date.format(dateFmt), Modifier.fillMaxWidth()) {
                    DatePickerDialog(
                        ctx, { _, y, m, d -> date = LocalDate.of(y, m + 1, d) },
                        date.year, date.monthValue - 1, date.dayOfMonth
                    ).show()
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PickerButton("Von", from.format(clockFmt), Modifier.weight(1f)) {
                        TimePickerDialog(ctx, { _, h, m -> from = LocalTime.of(h, m) }, from.hour, from.minute, true).show()
                    }
                    PickerButton("Bis", to.format(clockFmt), Modifier.weight(1f)) {
                        TimePickerDialog(ctx, { _, h, m -> to = LocalTime.of(h, m) }, to.hour, to.minute, true).show()
                    }
                }
                if (!valid) Text("Das Ende muss nach dem Beginn liegen.", color = ColRed, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(isBreak, date, from, to) }, enabled = valid) {
                Text("Speichern", color = if (valid) ColGreen else ColMuted)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen", color = ColMuted) } }
    )
}

@Composable
private fun TypeButton(label: String, selected: Boolean, color: Color, modifier: Modifier, onClick: () -> Unit) {
    if (selected) {
        Button(
            onClick = onClick, modifier = modifier, shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White)
        ) { Text(label) }
    } else {
        OutlinedButton(
            onClick = onClick, modifier = modifier, shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, ColLine)
        ) { Text(label, color = ColMuted) }
    }
}

@Composable
private fun PickerButton(label: String, value: String, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick, modifier = modifier, shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, ColLine)
    ) { Text("$label: $value", color = ColText) }
}

@Composable
private fun Stepper(label: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label)
        Row {
            OutlinedButton(onClick = onMinus, border = BorderStroke(1.dp, ColLine)) { Text("−") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = onPlus, border = BorderStroke(1.dp, ColLine)) { Text("+") }
        }
    }
}
