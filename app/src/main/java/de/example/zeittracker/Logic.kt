package de.example.zeittracker

import android.content.Context
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

data class Entry(val start: Long, val end: Long?)

data class Snapshot(
    val work: List<Entry>,
    val breaks: List<Entry>,
    val noBreakDays: Set<LocalDate>,
    val breakMinutes: Int,      // automatische Pause, Standard 30
    val thresholdMinutes: Int   // ab dieser Arbeitszeit, Standard 6h
)

data class DayStats(val gross: Long, val breakMs: Long, val net: Long, val kind: String)

val zone: ZoneId = ZoneId.systemDefault()
private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")

fun Long.toDate(): LocalDate = Instant.ofEpochMilli(this).atZone(zone).toLocalDate()
fun Long.toTime(): String = Instant.ofEpochMilli(this).atZone(zone).format(timeFmt)
fun Entry.millis(now: Long) = (end ?: now) - start

fun formatDuration(ms: Long, seconds: Boolean = false): String {
    val s = ms.coerceAtLeast(0) / 1000
    val h = s / 3600
    val m = (s % 3600) / 60
    return if (seconds) "%d:%02d:%02d".format(h, m, s % 60) else "%d:%02d h".format(h, m)
}

/**
 * Pausenregel pro Tag:
 *  1. Tag auf "Pause deaktiviert" -> keine Pause
 *  2. Es wurden Pausen gestempelt -> nur diese zaehlen (ersetzen die Automatik)
 *  3. sonst automatisch: Brutto > Schwelle (6h) -> 30 Min
 */
fun Snapshot.dayStats(date: LocalDate, now: Long): DayStats {
    val gross = work.filter { it.start.toDate() == date }.sumOf { it.millis(now) }
    if (date in noBreakDays) return DayStats(gross, 0, gross, "deaktiviert")
    val stamped = breaks.filter { it.start.toDate() == date }.sumOf { it.millis(now) }
    val (b, kind) = when {
        stamped > 0 -> stamped to "gestempelt"
        gross > thresholdMinutes * 60_000L -> breakMinutes * 60_000L to "automatisch"
        else -> 0L to "keine"
    }
    val bm = minOf(b, gross)
    return DayStats(gross, bm, gross - bm, kind)
}

class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("zeiten", Context.MODE_PRIVATE)

    private fun read(key: String): List<Entry> =
        (p.getString(key, "") ?: "").lines().mapNotNull { line ->
            val parts = line.split(",")
            val start = parts[0].toLongOrNull() ?: return@mapNotNull null
            Entry(start, parts.getOrNull(1)?.toLongOrNull())
        }.sortedByDescending { it.start }

    private fun write(key: String, list: List<Entry>) {
        p.edit().putString(key, list.joinToString("\n") { "${it.start},${it.end ?: ""}" }).apply()
    }

    fun snapshot() = Snapshot(
        work = read("entries"),
        breaks = read("breaks"),
        noBreakDays = (p.getString("nobreak", "") ?: "").split(",")
            .mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }.toSet(),
        breakMinutes = p.getInt("breakMinutes", 30),
        thresholdMinutes = p.getInt("thresholdMinutes", 360)
    )

    fun clockIn() {
        val w = read("entries")
        if (w.none { it.end == null }) write("entries", w + Entry(System.currentTimeMillis(), null))
    }

    fun clockOut() {
        val t = System.currentTimeMillis()
        write("entries", read("entries").map { if (it.end == null) it.copy(end = t) else it })
        write("breaks", read("breaks").map { if (it.end == null) it.copy(end = t) else it })
    }

    fun startBreak() {
        if (read("entries").any { it.end == null } && read("breaks").none { it.end == null })
            write("breaks", read("breaks") + Entry(System.currentTimeMillis(), null))
    }

    fun endBreak() {
        val t = System.currentTimeMillis()
        write("breaks", read("breaks").map { if (it.end == null) it.copy(end = t) else it })
    }

    fun deleteWork(start: Long) = write("entries", read("entries").filter { it.start != start })
    fun deleteBreak(start: Long) = write("breaks", read("breaks").filter { it.start != start })

    // Nachtraege (vergessenes Stempeln)
    fun addWork(start: Long, end: Long) = write("entries", read("entries") + Entry(start, end))
    fun addBreak(start: Long, end: Long) = write("breaks", read("breaks") + Entry(start, end))

    fun setNoBreak(date: LocalDate, disabled: Boolean) {
        val set = snapshot().noBreakDays.let { if (disabled) it + date else it - date }
        p.edit().putString("nobreak", set.joinToString(",")).apply()
    }

    fun saveSettings(breakMinutes: Int, thresholdMinutes: Int) {
        p.edit().putInt("breakMinutes", breakMinutes).putInt("thresholdMinutes", thresholdMinutes).apply()
    }
}

private fun hm(ms: Long): String {
    val m = ms.coerceAtLeast(0) / 60_000
    return "%d:%02d".format(m / 60, m % 60)
}

/** CSV fuer deutsches Excel: Semikolon, Dezimalkomma, UTF-8 mit BOM. Eine Zeile pro Tag. */
fun Snapshot.toCsv(now: Long): String {
    val dateFmt = DateTimeFormatter.ofPattern("dd.MM.yyyy")
    val sb = StringBuilder("\uFEFF")
    sb.append("Datum;Wochentag;Zeiten;Pausen gestempelt;Brutto;Pause (Min);Pausenart;Netto;Netto (Dezimal)\r\n")
    work.map { it.start.toDate() }.distinct().sorted().forEach { day ->
        val st = dayStats(day, now)
        val times = work.filter { it.start.toDate() == day }.sortedBy { it.start }
            .joinToString(" | ") { "${it.start.toTime()}-${it.end?.toTime() ?: "laeuft"}" }
        val brk = breaks.filter { it.start.toDate() == day }.sortedBy { it.start }
            .joinToString(" | ") { "${it.start.toTime()}-${it.end?.toTime() ?: "laeuft"}" }
        sb.append(listOf(
            day.format(dateFmt),
            day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.GERMAN),
            times,
            brk,
            hm(st.gross),
            (st.breakMs / 60_000).toString(),
            st.kind,
            hm(st.net),
            "%.2f".format(Locale.GERMAN, st.net / 3_600_000.0)
        ).joinToString(";")).append("\r\n")
    }
    return sb.toString()
}
