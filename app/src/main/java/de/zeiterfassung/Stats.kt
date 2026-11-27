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

    /** Startsaldo: gilt ab Beginn von [startDate]; frühere Tage zählen nicht zum Gesamtsaldo. */
    fun startDate(ctx: Context): LocalDate? =
        sp(ctx).getString("start_date", null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    fun startSaldo(ctx: Context): Long = sp(ctx).getLong("start_saldo", 0L)

    fun saveStart(ctx: Context, date: LocalDate?, saldoMin: Long) {
        val e = sp(ctx).edit()
        if (date == null) e.remove("start_date").remove("start_saldo")
        else e.putString("start_date", date.toString()).putLong("start_saldo", saldoMin)
        e.apply()
    }

    /** "+12:30", "-3,5", "−2:15", "10" → Minuten mit Vorzeichen. */
    fun parseSigned(s: String): Long? {
        var t = s.trim().replace(" ", "")
        if (t.isEmpty()) return null
        var sign = 1L
        when (t.first()) {
            '-', '−', '–' -> { sign = -1L; t = t.drop(1) }
            '+' -> t = t.drop(1)
        }
        return parseHours(t)?.let { it * sign }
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

/**
 * Gesamtsaldo (Überstundenkonto): Startsaldo + Plus/Minus aller Tage ab dem Startdatum.
 * Ohne Startdatum zählen alle Tage ab 0.
 */
class Balance(days: List<Day>, daily: Long, workdays: Int, private val start: LocalDate?, private val startMin: Long) {
    private val diffs: List<Pair<LocalDate, Long>> = days
        .filter { start == null || !it.date.isBefore(start) }
        .mapNotNull { d -> Stats.dayDiff(d, daily, workdays)?.let { d.date to it } }
        .sortedBy { it.first }

    /** Gesamtsaldo am Ende von [date]; null vor dem Startdatum. */
    fun at(date: LocalDate): Long? {
        if (start != null && date.isBefore(start)) return null
        return startMin + diffs.filter { !it.first.isAfter(date) }.sumOf { it.second }
    }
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

    /** Soll für ein Datum: Tages-Soll an den ersten [workdays] Wochentagen (Mo …), sonst 0. */
    fun sollFor(date: LocalDate, daily: Long, workdays: Int): Long =
        if (date.dayOfWeek.value <= workdays) daily else 0L

    /** Gutschrift für Urlaub: ganzer Tag = Tages-Soll, halber Tag = halbes Soll, Gleittag = 0. */
    fun credit(d: Day, daily: Long): Long = when (d.absence) {
        Absence.VACATION -> daily
        Absence.HALF -> daily / 2
        else -> 0L
    }

    /** Angerechnete Zeit eines Tages: Arbeit + Urlaubsgutschrift. */
    fun value(d: Day, daily: Long): Long = d.netMin + credit(d, daily)

    /** Plus/Minus eines Tages gegenüber seinem Soll (null = Tag zählt nicht). */
    fun dayDiff(d: Day, daily: Long, workdays: Int): Long? {
        if (daily <= 0 || d.open) return null
        if (!d.worked && d.absence == Absence.NONE) return null
        return value(d, daily) - sollFor(d.date, daily, workdays)
    }

    private fun counted(d: Day) = (d.worked || d.absence != Absence.NONE) && !d.open

    /** Abschnitt für einen Zeitraum (Monat, 6 Monate). */
    private fun section(sb: StringBuilder, list: List<Day>, daily: Long, workdays: Int, weeklyMin: Long) {
        val worked = list.filter { it.worked }
        val total = list.sumOf { value(it, daily) }
        sb.append("  Summe ${Fmt.dur(total)} h · ${worked.size} Arbeits${tage(worked.size).lowercase()}\n")
        if (worked.isNotEmpty()) {
            // Ø pro Arbeitstag: Arbeit (+ Gutschrift bei halbem Urlaub), ganze Urlaubs-/Gleittage zählen nicht mit
            val avg = worked.sumOf { value(it, daily) } / worked.size
            sb.append("  Ø ${Fmt.dur(avg)} h/Tag")
            if (daily > 0) sb.append("  (${signed(avg - daily)})")
            sb.append("\n")
        }
        val weeks = list.map { weekKey(it.date) }.distinct().size
        if (weeks > 0) {
            val perWeek = total / weeks
            sb.append("  Ø ${Fmt.dur(perWeek)} h/Woche")
            if (weeklyMin > 0) sb.append("  (${signed(perWeek - weeklyMin)})")
            sb.append("\n")
        }
        if (daily > 0) {
            val saldo = list.sumOf { dayDiff(it, daily, workdays) ?: 0L }
            sb.append("  Saldo ${signed(saldo)} h\n")
        }
        absenceLine(list)?.let { sb.append("  $it\n") }
    }

    private fun absenceLine(list: List<Day>): String? {
        val v = list.count { it.absence == Absence.VACATION }
        val h = list.count { it.absence == Absence.HALF }
        val f = list.count { it.absence == Absence.FLEX }
        val parts = ArrayList<String>()
        if (v + h > 0) parts.add("Urlaub ${days(v + h * 0.5)}")
        if (f > 0) parts.add("Gleittage $f")
        return if (parts.isEmpty()) null else parts.joinToString(" · ")
    }

    /** 2 → "2", 2.5 → "2,5" */
    private fun days(x: Double): String =
        if (x % 1.0 == 0.0) x.toLong().toString() else String.format(Locale.GERMANY, "%.1f", x)

    /**
     * Statistik-Text. Gezählt werden abgeschlossene Arbeitstage sowie Urlaubs- und Gleittage.
     * Abschnitte ohne Daten werden weggelassen.
     */
    fun text(all: List<Day>, weeklyMin: Long, workdays: Int, today: LocalDate = LocalDate.now()): String {
        val relevant = all.filter { counted(it) }
        if (relevant.isEmpty()) return "Noch keine abgeschlossenen Arbeitstage."

        val daily = if (workdays > 0) weeklyMin / workdays else 0L
        val sb = StringBuilder()

        // --- Diese Woche
        val mon = today.with(DayOfWeek.MONDAY)
        val sun = mon.plusDays(6)
        val wk = relevant.filter { it.date >= mon && it.date <= sun }
        val wTotal = wk.sumOf { value(it, daily) }
        val wCredit = wk.sumOf { credit(it, daily) }
        sb.append("Diese Woche (KW ${today.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)})\n")
        sb.append("  Ist   ${Fmt.dur(wTotal)} h")
        if (weeklyMin > 0) sb.append(" von ${Fmt.dur(weeklyMin)} h")
        sb.append("\n")
        if (wCredit > 0) sb.append("  davon Urlaub ${Fmt.dur(wCredit)} h\n")
        if (weeklyMin > 0) {
            // Gleittage verbrauchen Soll ohne Ist → bleibt als offene Zeit sichtbar
            val rest = weeklyMin - wTotal
            sb.append(if (rest > 0) "  noch ${Fmt.dur(rest)} h offen\n" else "  Soll erreicht (${signed(-rest)})\n")
        }
        val wWorked = wk.filter { it.worked }
        if (wWorked.isNotEmpty()) {
            val avg = wWorked.sumOf { value(it, daily) } / wWorked.size
            sb.append("  ${wWorked.size} ${tage(wWorked.size)} · Ø ${Fmt.dur(avg)} h/Tag")
            if (daily > 0) sb.append("  (${signed(avg - daily)})")
            sb.append("\n")
        }
        if (daily > 0 && wk.isNotEmpty()) {
            sb.append("  Saldo ${signed(wk.sumOf { dayDiff(it, daily, workdays) ?: 0L })} h\n")
        }
        absenceLine(wk)?.let { sb.append("  $it\n") }

        // --- Aktueller Monat
        val ym = YearMonth.from(today)
        val mo = relevant.filter { YearMonth.from(it.date) == ym }
        if (mo.isNotEmpty()) {
            sb.append("\n${ym.month.getDisplayName(TextStyle.FULL, Locale.GERMANY)} ${ym.year}\n")
            section(sb, mo, daily, workdays, weeklyMin)
        }

        // --- Letzte 6 Monate (nur wenn Daten vorhanden)
        val from = today.minusMonths(6).plusDays(1)
        val six = relevant.filter { it.date >= from && it.date <= today }
        if (six.isNotEmpty()) {
            val first = six.minOf { it.date }
            sb.append("\nLetzte 6 Monate")
            if (first > from.plusDays(6)) sb.append(" (Daten ab ${Fmt.csvDate(first)})")
            sb.append("\n")
            section(sb, six, daily, workdays, weeklyMin)
        }

        // --- Urlaub im laufenden Jahr (auch geplanter Urlaub)
        val year = all.filter { it.date.year == today.year }
        val vac = year.count { it.absence == Absence.VACATION } + year.count { it.absence == Absence.HALF } * 0.5
        val flex = year.count { it.absence == Absence.FLEX }
        if (vac > 0 || flex > 0) {
            sb.append("\nJahr ${today.year}\n")
            if (vac > 0) {
                val past = year.filter { it.date <= today }
                val taken = past.count { it.absence == Absence.VACATION } + past.count { it.absence == Absence.HALF } * 0.5
                sb.append("  Urlaub ${days(vac)} ${if (vac == 1.0) "Tag" else "Tage"} eingetragen")
                if (taken < vac) sb.append(" (${days(taken)} genommen)")
                sb.append("\n")
            }
            if (flex > 0) sb.append("  Gleittage $flex\n")
        }

        if (weeklyMin > 0) {
            sb.append("\nSoll: ${Fmt.dur(weeklyMin)} h/Woche = ${Fmt.dur(daily)} h/Tag ($workdays Tage)")
        }
        return sb.toString().trimEnd()
    }
}
