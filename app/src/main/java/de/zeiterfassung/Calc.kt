package de.zeiterfassung

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** Pausenregel: bei mehr als [afterMin] Minuten Arbeit werden [pauseMin] Minuten Pause abgezogen. */
data class PauseRule(val afterMin: Long, val pauseMin: Long)

/** Abwesenheitsarten. */
object Absence {
    const val NONE = 0
    const val VACATION = 1      // Urlaub ganzer Tag → Gutschrift = Tages-Soll
    const val HALF = 2          // halber Urlaubstag → Gutschrift = halbes Tages-Soll
    const val FLEX = 3          // Gleitzeittag → keine Gutschrift, Soll wird vom Saldo abgezogen

    fun name(t: Int): String = when (t) {
        VACATION -> "Urlaub"
        HALF -> "Halber Urlaubstag"
        FLEX -> "Gleitzeittag"
        else -> ""
    }

    fun short(t: Int): String = when (t) {
        VACATION -> "Urlaub"
        HALF -> "½ Urlaub"
        FLEX -> "Gleittag"
        else -> ""
    }
}

/** Auswertung eines Tages. Alle Zeiten in Minuten. */
data class Day(
    val date: LocalDate,
    val stamps: List<Stamp>,
    val grossMin: Long,         // Summe aller Ein→Aus-Intervalle
    val stampedBreakMin: Long,  // Lücken zwischen Aus und erneutem Ein
    val autoPauseMin: Long,     // automatisch abgezogene Pause
    val pauseDisabled: Boolean,
    val open: Boolean,          // eingestempelt, aber noch nicht ausgestempelt
    val start: Long?,
    val end: Long?,
    val absence: Int = Absence.NONE
) {
    val worked: Boolean get() = grossMin > 0

    val netMin: Long get() = grossMin - autoPauseMin
    val totalPauseMin: Long get() = stampedBreakMin + autoPauseMin
}

object Calc {
    /** Gesetzliche Regelung: mehr als 6 h → 30 min, mehr als 9 h → 45 min. */
    val LEGAL_RULES = listOf(PauseRule(6 * 60L, 30L), PauseRule(9 * 60L, 45L))

    /**
     * Paart Ein/Aus-Stempel und fasst sie pro Tag zusammen.
     * Ein Aus-Stempel gehört immer zum Tag des zugehörigen Ein-Stempels
     * (Schicht über Mitternacht bleibt ein Tag).
     */
    fun days(
        all: List<Stamp>, noPause: Set<LocalDate>,
        rules: List<PauseRule> = LEGAL_RULES,
        absences: Map<LocalDate, Int> = emptyMap()
    ): List<Day> {
        val stampsByDay = LinkedHashMap<LocalDate, MutableList<Stamp>>()
        val intervals = HashMap<LocalDate, MutableList<LongArray>>()
        var openIn: Stamp? = null

        for (s in all.sortedWith(compareBy<Stamp>({ it.ts }, { it.id }))) {
            val start = openIn
            val day = if (s.type == Stamp.OUT && start != null) Fmt.localDate(start.ts) else Fmt.localDate(s.ts)
            stampsByDay.getOrPut(day) { mutableListOf() }.add(s)
            if (s.type == Stamp.IN) {
                if (start == null) openIn = s          // doppeltes Ein wird ignoriert
            } else if (start != null) {
                intervals.getOrPut(day) { mutableListOf() }.add(longArrayOf(start.ts, s.ts))
                openIn = null
            }                                          // Aus ohne Ein wird ignoriert
        }

        val openDay = openIn?.let { Fmt.localDate(it.ts) }
        val result = stampsByDay.map { (date, list) ->
            build(date, list, intervals[date].orEmpty(), date in noPause, date == openDay, rules)
                .copy(absence = absences[date] ?: Absence.NONE)
        }.toMutableList()
        // Tage, an denen nur eine Abwesenheit eingetragen ist
        val have = result.map { it.date }.toHashSet()
        for ((date, type) in absences) {
            if (date !in have && type != Absence.NONE) {
                result.add(Day(date, emptyList(), 0, 0, 0, date in noPause, false, null, null, type))
            }
        }
        return result.sortedByDescending { it.date }
    }

    private fun build(
        date: LocalDate, list: List<Stamp>, iv: List<LongArray>,
        disabled: Boolean, open: Boolean,
        rules: List<PauseRule>
    ): Day {
        val grossMs = iv.sumOf { it[1] - it[0] }
        var breakMs = 0L
        for (i in 1 until iv.size) breakMs += maxOf(0L, iv[i][0] - iv[i - 1][1])

        val gross = grossMs / 60_000
        val breaks = breakMs / 60_000

        // Pause nach der Regel mit der höchsten überschrittenen Schwelle.
        // Bereits gestempelte Pausen (Aus … Ein) werden angerechnet.
        val required = if (disabled) 0L
        else rules.filter { gross > it.afterMin }.maxByOrNull { it.afterMin }?.pauseMin ?: 0L
        val auto = maxOf(0L, required - breaks)

        return Day(
            date = date,
            stamps = list,
            grossMin = gross,
            stampedBreakMin = breaks,
            autoPauseMin = auto,
            pauseDisabled = disabled,
            open = open,
            start = list.firstOrNull { it.type == Stamp.IN }?.ts,
            end = if (open) null else list.lastOrNull { it.type == Stamp.OUT }?.ts
        )
    }
}

object Fmt {
    private val zone: ZoneId get() = ZoneId.systemDefault()
    private val timeF = DateTimeFormatter.ofPattern("HH:mm")
    private val dateF = DateTimeFormatter.ofPattern("EE, dd.MM.yyyy", Locale.GERMANY)
    private val shortDateTimeF = DateTimeFormatter.ofPattern("dd.MM. HH:mm")
    private val csvDateF = DateTimeFormatter.ofPattern("dd.MM.yyyy")

    fun ldt(ts: Long): LocalDateTime = Instant.ofEpochMilli(ts).atZone(zone).toLocalDateTime()
    fun localDate(ts: Long): LocalDate = ldt(ts).toLocalDate()
    fun millis(t: LocalDateTime): Long = t.atZone(zone).toInstant().toEpochMilli()

    fun time(ts: Long): String = ldt(ts).format(timeF)
    fun date(d: LocalDate): String = d.format(dateF)
    fun csvDate(d: LocalDate): String = d.format(csvDateF)
    fun weekday(d: LocalDate): String = d.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.GERMANY)

    /** Uhrzeit, bei anderem Tag als [ref] mit Datum. */
    fun timeRel(ts: Long, ref: LocalDate = LocalDate.now()): String =
        if (localDate(ts) == ref) time(ts) else ldt(ts).format(shortDateTimeF)

    fun dur(min: Long): String = String.format(Locale.GERMANY, "%d:%02d", min / 60, min % 60)
    fun dec(min: Long): String = String.format(Locale.GERMANY, "%.2f", min / 60.0)

    fun type(t: Int): String = if (t == Stamp.IN) "Ein" else "Aus"
    fun toast(t: Int, ts: Long): String =
        (if (t == Stamp.IN) "Eingestempelt " else "Ausgestempelt ") + time(ts)

    fun summary(d: Day): String = buildString {
        if (d.absence != Absence.NONE) {
            append(Absence.name(d.absence))
            if (d.stamps.isEmpty()) return@buildString
            append("\n\n")
        }
        append("Brutto  ${dur(d.grossMin)} h\n")
        append("Pause   ${dur(d.totalPauseMin)} h")
        if (d.autoPauseMin > 0) append("  (${dur(d.autoPauseMin)} automatisch)")
        if (d.pauseDisabled) append("  (Auto-Pause aus)")
        append("\nNetto   ${dur(d.netMin)} h")
        if (d.open) append("\n\nNoch eingestempelt – offener Block zählt erst nach dem Ausstempeln.")
    }

    fun pauseShort(d: Day): String = when {
        d.pauseDisabled && d.stampedBreakMin == 0L -> "Auto-Pause aus"
        d.pauseDisabled -> "Pause ${dur(d.stampedBreakMin)} (Auto aus)"
        d.totalPauseMin == 0L -> "keine Pause"
        d.autoPauseMin > 0 -> "Pause ${dur(d.totalPauseMin)} (auto)"
        else -> "Pause ${dur(d.totalPauseMin)}"
    }
}

object Csv {
    fun build(days: List<Day>): String {
        val sb = StringBuilder("﻿") // BOM, damit Excel Umlaute richtig liest
        row(sb, listOf(
            "Datum", "Wochentag", "Beginn", "Ende", "Brutto", "Pause gestempelt",
            "Pause automatisch", "Netto", "Netto dezimal", "Auto-Pause deaktiviert", "Abwesenheit", "Stempel"
        ))
        var total = 0L
        for (d in days) {
            total += d.netMin
            row(sb, listOf(
                Fmt.csvDate(d.date),
                Fmt.weekday(d.date),
                d.start?.let { Fmt.time(it) } ?: "",
                d.end?.let { Fmt.time(it) } ?: "",
                Fmt.dur(d.grossMin),
                Fmt.dur(d.stampedBreakMin),
                Fmt.dur(d.autoPauseMin),
                Fmt.dur(d.netMin),
                Fmt.dec(d.netMin),
                if (d.pauseDisabled) "ja" else "nein",
                Absence.name(d.absence),
                d.stamps.joinToString(" | ") { "${Fmt.type(it.type)} ${Fmt.timeRel(it.ts, d.date)}" }
            ))
        }
        row(sb, listOf("", "", "", "", "", "", "Summe", Fmt.dur(total), Fmt.dec(total), "", "", ""))
        return sb.toString()
    }

    private fun row(sb: StringBuilder, cells: List<String>) {
        sb.append(cells.joinToString(";") { it.replace(";", ",") }).append("\r\n")
    }
}
