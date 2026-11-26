package de.example.zeittracker

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Green = Color(0xFF2E7D32)
private val Red = Color(0xFFC62828)
private val dayFmt = DateTimeFormatter.ofPattern("EEEE, dd.MM.yyyy", Locale.GERMAN)

class MainActivity : ComponentActivity() {
    private var tick by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val store = Store(this)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { TrackerScreen(store, tick) } } }
    }

    // Widget kann im Hintergrund gestempelt haben -> neu laden
    override fun onResume() {
        super.onResume()
        tick++
    }
}

private data class Row(val start: Long, val end: Long?, val isBreak: Boolean)

@Composable
fun TrackerScreen(store: Store, tick: Int) {
    val ctx = LocalContext.current
    var snap by remember { mutableStateOf(store.snapshot()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var showSettings by remember { mutableStateOf(false) }

    LaunchedEffect(tick) { snap = store.snapshot() }
    LaunchedEffect(Unit) {
        while (true) { now = System.currentTimeMillis(); delay(1000) }
    }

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

    fun act(block: () -> Unit) {
        block()
        snap = store.snapshot()
        TimeWidget.refresh(ctx)
    }

    val running = snap.work.firstOrNull { it.end == null }
    val openBreak = snap.breaks.firstOrNull { it.end == null }
    val today = LocalDate.now(zone)
    val ts = snap.dayStats(today, now)
    val weekStart = today.minusDays(today.dayOfWeek.value - 1L)
    val weekNet = (0..6).sumOf { snap.dayStats(weekStart.plusDays(it.toLong()), now).net }

    Column(
        Modifier.fillMaxSize().statusBarsPadding().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row {
                TextButton(onClick = { saveCsv.launch("zeiten_$today.csv") }) { Text("CSV speichern") }
                TextButton(onClick = { shareCsv() }) { Text("CSV teilen") }
            }
            TextButton(onClick = { showSettings = true }) { Text("⚙ Pause") }
        }
        Text(
            when {
                openBreak != null -> "Pause seit ${openBreak.start.toTime()}"
                running != null -> "Eingestempelt seit ${running.start.toTime()}"
                else -> "Ausgestempelt"
            }
        )
        Text(formatDuration(ts.net, seconds = true), fontSize = 48.sp, fontWeight = FontWeight.Bold)
        Text("heute netto  ·  Pause ${formatDuration(ts.breakMs)} (${ts.kind})")
        Text("Woche netto: ${formatDuration(weekNet)}")
        Spacer(Modifier.height(12.dp))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = { act { store.clockIn() } },
                enabled = running == null,
                colors = ButtonDefaults.buttonColors(containerColor = Green),
                modifier = Modifier.weight(1f).height(56.dp)
            ) { Text("Einstempeln") }
            Button(
                onClick = { act { store.clockOut() } },
                enabled = running != null,
                colors = ButtonDefaults.buttonColors(containerColor = Red),
                modifier = Modifier.weight(1f).height(56.dp)
            ) { Text("Ausstempeln") }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = { act { if (openBreak != null) store.endBreak() else store.startBreak() } },
            enabled = running != null,
            modifier = Modifier.fillMaxWidth()
        ) { Text(if (openBreak != null) "Pause beenden" else "Pause starten (eigene Pause stempeln)") }

        Spacer(Modifier.height(8.dp))
        val days = snap.work.map { it.start.toDate() }.distinct().sortedDescending()
        LazyColumn(Modifier.fillMaxSize()) {
            days.forEach { day ->
                val st = snap.dayStats(day, now)
                val rows = (snap.work.filter { it.start.toDate() == day }.map { Row(it.start, it.end, false) } +
                        snap.breaks.filter { it.start.toDate() == day }.map { Row(it.start, it.end, true) })
                    .sortedByDescending { it.start }
                val disabled = day in snap.noBreakDays

                item(key = "h$day") {
                    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(day.format(dayFmt), fontWeight = FontWeight.Bold)
                            Text(formatDuration(st.net), fontWeight = FontWeight.Bold)
                        }
                        Text(
                            "Brutto ${formatDuration(st.gross)} · Pause ${formatDuration(st.breakMs)} (${st.kind})",
                            fontSize = 12.sp
                        )
                        TextButton(onClick = { act { store.setNoBreak(day, !disabled) } }) {
                            Text(if (disabled) "Pause wieder aktivieren" else "Pause für diesen Tag deaktivieren")
                        }
                        HorizontalDivider()
                    }
                }
                items(rows, key = { "${it.isBreak}${it.start}" }) { r ->
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            (if (r.isBreak) "Pause  " else "") +
                                    "${r.start.toTime()} – ${r.end?.toTime() ?: "läuft"}",
                            color = if (r.isBreak) Color.Gray else Color.Unspecified
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(formatDuration((r.end ?: now) - r.start))
                            TextButton(onClick = {
                                act { if (r.isBreak) store.deleteBreak(r.start) else store.deleteWork(r.start) }
                            }) { Text("✕") }
                        }
                    }
                }
            }
        }
    }

    if (showSettings) {
        var minutes by remember { mutableIntStateOf(snap.breakMinutes) }
        var threshold by remember { mutableIntStateOf(snap.thresholdMinutes) }
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text("Automatische Pause") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Stepper("Pause: $minutes Min", { minutes = (minutes - 5).coerceAtLeast(0) }, { minutes = (minutes + 5).coerceAtMost(120) })
                    Stepper("ab ${formatDuration(threshold * 60_000L)}", { threshold = (threshold - 30).coerceAtLeast(60) }, { threshold = (threshold + 30).coerceAtMost(720) })
                    Text("Gestempelte Pausen ersetzen die Automatik. Pause 0 Min = Automatik aus.", fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { act { store.saveSettings(minutes, threshold) }; showSettings = false }) { Text("Speichern") }
            },
            dismissButton = { TextButton(onClick = { showSettings = false }) { Text("Abbrechen") } }
        )
    }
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
            OutlinedButton(onClick = onMinus) { Text("−") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = onPlus) { Text("+") }
        }
    }
}
