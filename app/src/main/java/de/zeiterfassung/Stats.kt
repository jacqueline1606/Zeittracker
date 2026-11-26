package de.zeiterfassung

import android.content.Context
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.time.temporal.IsoFields
import java.util.Locale

/** Einstellungen: Soll-Wochenarbeitszeit und Arbeitstage pro Woche. */
object Prefs {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun weeklyMin(ctx: Context): Long = sp(ctx).getLong("weekly_min", 40 * 60L)
    fun workdays(ctx: Context): Int = sp(ctx).getInt("workdays", 5)

    /** Soll pro Arbeitstag in Minuten (0 = kein Soll). */
    fun dailyMin(ctx: Context): Long {
        val wd = workdays(ctx)
        return if (wd > 0) weeklyMin(ctx) / wd else 0L
    }

    /** Gesetzliche Pausenregelung aktiv? (Standard: ja) */
    fun legalPause(ctx: Context): Boolean = sp(ctx).getBoolean("legal_pause", true)

    /** Eigene Regeln (gespeichert als "360:30;540:45"). Vorbelegt mit der gesetzlichen Regelung. */
    fun customRules(ctx: Context): List<PauseRule> {
        val raw = sp(ctx).getString("pause_rules", null) ?: return Calc.LEGAL_RULES
        return raw.split(';').mapNotNull { part ->
            val p = part.split(':')
            val a = p.getOrNull(0)?.toLongOrNull()
            val m = p.getOrNull(1)?.toLongOrNull()
            if (a != null && m != null) PauseRule(a, m) else null
        }.sortedBy { it.afterMin }
    }

    /** Die Regeln, die tatsächlich gerechnet werden. */
    fun activeRules(ctx: Context): List<PauseRule> =
        if (legalPause(ctx)) Calc.LEGAL_RULES else customRules(ctx)

    fun save(ctx: Context, weeklyMin: Long, workdays: Int, legal: Boolean, rules: List<PauseRule>) {
        sp(ctx).edit()
            .putLong("weekly_min", weeklyMin)
            .putInt("workdays", workdays)
            .putBoolean("legal_pause", legal)
            .putString("pause_rules", rules.sortedBy { it.afterMin }.joinToString(";") { "${it.afterMin}:${it.pauseMin}" })
            .apply()
    }

    /** "40", "38,5", "38.5" oder "38:30" → Minuten. */
    fun parseHours(s: String): Long? {
        val t = s.trim().replace(" ", "")
        if (t.isEmpty()) return null
        Regex("""^(\d{1,3}):(\d{1,2})$""").matchEntire(t)?.let {
            val m = it.groupValues[2].toLong()
            return if (m < 60) it.groupValues[1].toLong() * 60 + m else null
        }
        val d = t.replace(',', '.').toDoubleOrNull() ?: return null
        return if (d in 0.0..168.0) Math.round(d * 60) else null
    }

    fun hoursText(min: Long): String =
        if (min % 60 == 0L) (min / 60).toString()
        else String.format(Locale.GERMANY, "%.2f", min / 60.0).trimEnd('0').trimEnd(',')
}

object Stats {

    fun signed(min: Long): String = when {
        min > 0 -> "+" + Fmt.dur(min)
        min < 0 -> "−" + Fmt.dur(-min)
        else -> "±0:00"
    }

    private fun tage(n: Int) = if (n == 1) "Tag" else "Tage"

    private fun weekKey(d: LocalDate) =
        d.get(IsoFields.WEEK_BASED_YEAR) * 100 + d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)

    /**
     * Statistik-Text. Gezählt werden nur Tage mit abgeschlossener Arbeitszeit.
     * Abschnitte ohne Daten werden weggelassen.
     */
    fun text(all: List<Day>, weeklyMin: Long, workdays: Int, today: LocalDate = LocalDate.now()): String {
        val worked = all.filter { it.grossMin > 0 }
        if (worked.isEmpty()) return "Noch keine abgeschlossenen Arbeitstage."

        val daily = if (workdays > 0) weeklyMin / workdays else 0L
        fun diff(min: Long, soll: Long) = if (soll > 0) "  (${signed(min - soll)})" else ""

        val sb = StringBuilder()

        // --- Diese Woche
        val mon = today.with(DayOfWeek.MONDAY)
        val sun = mon.plusDays(6)
        val wk = worked.filter { it.date >= mon && it.date <= sun }
        val wTotal = wk.sumOf { it.netMin }
        sb.append("Diese Woche (KW ${today.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)})\n")
        sb.append("  Ist   ${Fmt.dur(wTotal)} h")
        if (weeklyMin > 0) sb.append(" von ${Fmt.dur(weeklyMin)} h")
        sb.append("\n")
        if (weeklyMin > 0) {
            val rest = weeklyMin - wTotal
            sb.append(if (rest > 0) "  noch ${Fmt.dur(rest)} h offen\n" else "  Soll erreicht (${signed(-rest)})\n")
        }
        if (wk.isNotEmpty()) {
            val avg = wTotal / wk.size
            sb.append("  ${wk.size} ${tage(wk.size)} · Ø ${Fmt.dur(avg)} h/Tag${diff(avg, daily)}\n")
        }

        // --- Aktueller Monat
        val ym = YearMonth.from(today)
        val mo = worked.filter { YearMonth.from(it.date) == ym }
        if (mo.isNotEmpty()) {
            val total = mo.sumOf { it.netMin }
            val avg = total / mo.size
            val perWeek = total / mo.map { weekKey(it.date) }.distinct().size
            sb.append("\n${ym.month.getDisplayName(TextStyle.FULL, Locale.GERMANY)} ${ym.year}\n")
            sb.append("  Summe ${Fmt.dur(total)} h · ${mo.size} ${tage(mo.size)}\n")
            sb.append("  Ø ${Fmt.dur(avg)} h/Tag${diff(avg, daily)}\n")
            sb.append("  Ø ${Fmt.dur(perWeek)} h/Woche${diff(perWeek, weeklyMin)}\n")
        }

        // --- Letzte 6 Monate (nur wenn Daten vorhanden)
        val from = today.minusMonths(6).plusDays(1)
        val six = worked.filter { it.date >= from && it.date <= today }
        if (six.isNotEmpty()) {
            val total = six.sumOf { it.netMin }
            val avg = total / six.size
            val perWeek = total / six.map { weekKey(it.date) }.distinct().size
            val first = six.minOf { it.date }
            sb.append("\nLetzte 6 Monate")
            if (first > from.plusDays(6)) sb.append(" (Daten ab ${Fmt.csvDate(first)})")
            sb.append("\n")
            sb.append("  ${six.size} ${tage(six.size)} · Summe ${Fmt.dur(total)} h\n")
            sb.append("  Ø ${Fmt.dur(avg)} h/Tag${diff(avg, daily)}\n")
            sb.append("  Ø ${Fmt.dur(perWeek)} h/Woche${diff(perWeek, weeklyMin)}\n")
        }

        if (weeklyMin > 0) {
            sb.append("\nSoll: ${Fmt.dur(weeklyMin)} h/Woche = ${Fmt.dur(daily)} h/Tag ($workdays Tage)")
        }
        return sb.toString().trimEnd()
    }
}
