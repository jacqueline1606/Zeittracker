package de.zeiterfassung

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

class MainActivity : Activity() {

    private lateinit var db: Db
    private lateinit var status: TextView
    private lateinit var todayText: TextView
    private lateinit var btnPauseToday: Button
    private lateinit var dayList: LinearLayout
    private var pendingCsv: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        db = Db.get(this)

        status = findViewById(R.id.status)
        todayText = findViewById(R.id.todayText)
        btnPauseToday = findViewById(R.id.btnPauseToday)
        dayList = findViewById(R.id.dayList)

        findViewById<View>(R.id.btnIn).setOnClickListener { stampNow(Stamp.IN) }
        findViewById<View>(R.id.btnOut).setOnClickListener { stampNow(Stamp.OUT) }
        findViewById<View>(R.id.btnManual).setOnClickListener { manualEntry(null) }
        findViewById<View>(R.id.btnExport).setOnClickListener { exportCsv() }
        btnPauseToday.setOnClickListener {
            val today = LocalDate.now()
            db.setPauseDisabled(today, !db.isPauseDisabled(today))
            changed()
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    // ---------------------------------------------------------------- Stempeln

    private fun stampNow(type: Int) {
        val ts = System.currentTimeMillis()
        db.add(ts, type)
        toast(Fmt.toast(type, ts))
        changed()
    }

    private fun changed() {
        refresh()
        StampWidget.refreshAll(this)
    }

    private fun loadDays(): List<Day> = Calc.days(db.all(), db.pauseDisabledDays())

    private fun refresh() {
        val days = loadDays()
        val last = db.last()
        status.text = when {
            last == null -> "Noch keine Stempel"
            last.type == Stamp.IN -> "Eingestempelt seit ${Fmt.timeRel(last.ts)}"
            else -> "Ausgestempelt seit ${Fmt.timeRel(last.ts)}"
        }

        val today = LocalDate.now()
        val d = days.firstOrNull { it.date == today }
        todayText.text = d?.let { Fmt.summary(it) } ?: "Heute noch nichts erfasst."
        btnPauseToday.text =
            if (db.isPauseDisabled(today)) "Auto-Pause heute: AUS  ·  antippen zum Einschalten"
            else "Auto-Pause heute: AN  ·  antippen zum Ausschalten"

        dayList.removeAllViews()
        if (days.isEmpty()) {
            dayList.addView(text("Noch keine Einträge.", 14f, DIM).apply { setPadding(0, dp(12), 0, 0) })
        }
        days.forEach { dayList.addView(dayRow(it)) }
    }

    private fun dayRow(d: Day): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.card_bg)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) }
            setOnClickListener { showDay(d.date) }
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        top.addView(text(Fmt.date(d.date), 16f, TEXT, bold = true), LinearLayout.LayoutParams(0, WRAP, 1f))
        top.addView(text("${Fmt.dur(d.netMin)} h", 16f, TEXT, bold = true))
        box.addView(top)

        val span = if (d.start != null) {
            Fmt.time(d.start) + " – " + (d.end?.let { Fmt.timeRel(it, d.date) } ?: "offen")
        } else "–"
        box.addView(text("$span   ·   ${Fmt.pauseShort(d)}", 13f, DIM).apply { setPadding(0, dp(4), 0, 0) })
        return box
    }

    // ---------------------------------------------------------------- Tagesdetail

    private fun showDay(date: LocalDate) {
        val d = loadDays().firstOrNull { it.date == date } ?: return
        var dialog: AlertDialog? = null

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        content.addView(text("Stempel antippen zum Bearbeiten", 12f, DIM))

        d.stamps.forEach { s ->
            val color = if (s.type == Stamp.IN) GREEN else RED
            val row = text("${Fmt.type(s.type)}     ${Fmt.timeRel(s.ts, date)}", 18f, color).apply {
                setPadding(0, dp(10), 0, dp(10))
                setOnClickListener {
                    dialog?.dismiss()
                    editStamp(s, date)
                }
            }
            content.addView(row)
        }

        val summary = text(Fmt.summary(d), 14f, TEXT).apply {
            typeface = Typeface.MONOSPACE
            setPadding(0, dp(12), 0, dp(12))
        }
        content.addView(summary)

        val sw = Switch(this).apply {
            text = "Automatische Pause an diesem Tag"
            setTextColor(TEXT)
            isChecked = !d.pauseDisabled
            setOnCheckedChangeListener { _, checked ->
                db.setPauseDisabled(date, !checked)
                changed()
                loadDays().firstOrNull { it.date == date }?.let { summary.text = Fmt.summary(it) }
            }
        }
        content.addView(sw)

        val scroll = ScrollView(this).apply { addView(content) }
        dialog = AlertDialog.Builder(this)
            .setTitle(Fmt.date(date))
            .setView(scroll)
            .setPositiveButton("Schließen", null)
            .setNeutralButton("Stempel hinzufügen") { _, _ -> manualEntry(date) }
            .show()
    }

    private fun editStamp(s: Stamp, day: LocalDate) {
        val other = if (s.type == Stamp.IN) "Aus" else "Ein"
        val opts = arrayOf("Uhrzeit ändern", "Datum ändern", "Umwandeln in „$other“", "Löschen")
        AlertDialog.Builder(this)
            .setTitle("${Fmt.type(s.type)} ${Fmt.timeRel(s.ts, day)}")
            .setItems(opts) { _, which ->
                val t = Fmt.ldt(s.ts)
                when (which) {
                    0 -> pickTime("Neue Uhrzeit", t.toLocalTime()) { nt ->
                        db.update(s.id, Fmt.millis(t.toLocalDate().atTime(nt)), s.type)
                        changed(); showDay(day)
                    }
                    1 -> pickDate(t.toLocalDate()) { nd ->
                        db.update(s.id, Fmt.millis(nd.atTime(t.toLocalTime())), s.type)
                        changed(); showDay(nd)
                    }
                    2 -> {
                        db.update(s.id, s.ts, if (s.type == Stamp.IN) Stamp.OUT else Stamp.IN)
                        changed(); showDay(day)
                    }
                    else -> AlertDialog.Builder(this)
                        .setMessage("Diesen Stempel wirklich löschen?")
                        .setPositiveButton("Löschen") { _, _ ->
                            db.delete(s.id); changed(); showDay(day)
                        }
                        .setNegativeButton("Abbrechen") { _, _ -> showDay(day) }
                        .show()
                }
            }
            .setNegativeButton("Abbrechen") { _, _ -> showDay(day) }
            .show()
    }

    // ---------------------------------------------------------------- Manuell

    private fun manualEntry(preset: LocalDate?) {
        val opts = arrayOf("Arbeitszeit (Beginn + Ende)", "Nur Einstempeln", "Nur Ausstempeln")
        AlertDialog.Builder(this)
            .setTitle("Manuell eintragen")
            .setItems(opts) { _, which ->
                val withDate: (LocalDate) -> Unit = { date ->
                    when (which) {
                        0 -> pickTime("Beginn", LocalTime.of(8, 0)) { start ->
                            pickTime("Ende", LocalTime.of(16, 30)) { end ->
                                if (end == start) {
                                    toast("Ende darf nicht gleich Beginn sein")
                                } else {
                                    // Ende vor Beginn → Schicht geht über Mitternacht
                                    val endDate = if (end.isAfter(start)) date else date.plusDays(1)
                                    db.add(Fmt.millis(date.atTime(start)), Stamp.IN)
                                    db.add(Fmt.millis(endDate.atTime(end)), Stamp.OUT)
                                    saved(date)
                                }
                            }
                        }
                        1 -> pickTime("Einstempeln um", LocalTime.now()) { t ->
                            db.add(Fmt.millis(date.atTime(t)), Stamp.IN); saved(date)
                        }
                        else -> pickTime("Ausstempeln um", LocalTime.now()) { t ->
                            db.add(Fmt.millis(date.atTime(t)), Stamp.OUT); saved(date)
                        }
                    }
                }
                if (preset != null) withDate(preset) else pickDate(LocalDate.now(), withDate)
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun saved(date: LocalDate) {
        toast("Eingetragen")
        changed()
        showDay(date)
    }

    private fun pickDate(initial: LocalDate, cb: (LocalDate) -> Unit) {
        DatePickerDialog(
            this, { _, y, m, d -> cb(LocalDate.of(y, m + 1, d)) },
            initial.year, initial.monthValue - 1, initial.dayOfMonth
        ).show()
    }

    private fun pickTime(title: String, initial: LocalTime, cb: (LocalTime) -> Unit) {
        TimePickerDialog(this, { _, h, m -> cb(LocalTime.of(h, m)) }, initial.hour, initial.minute, true)
            .apply { setTitle(title) }
            .show()
    }

    // ---------------------------------------------------------------- CSV

    private fun exportCsv() {
        val opts = arrayOf("Dieser Monat", "Letzter Monat", "Alle Daten")
        AlertDialog.Builder(this)
            .setTitle("CSV exportieren")
            .setItems(opts) { _, which ->
                val ym = YearMonth.now()
                val filter: (LocalDate) -> Boolean
                val name: String
                when (which) {
                    0 -> { filter = { YearMonth.from(it) == ym }; name = "zeiterfassung_$ym.csv" }
                    1 -> {
                        val prev = ym.minusMonths(1)
                        filter = { YearMonth.from(it) == prev }; name = "zeiterfassung_$prev.csv"
                    }
                    else -> { filter = { true }; name = "zeiterfassung_alle.csv" }
                }
                val days = loadDays().filter { filter(it.date) }.sortedBy { it.date }
                if (days.isEmpty()) {
                    toast("Keine Daten in diesem Zeitraum")
                } else {
                    pendingCsv = Csv.build(days)
                    val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("text/csv")
                        .putExtra(Intent.EXTRA_TITLE, name)
                    startActivityForResult(i, REQ_CSV)
                }
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    @Deprecated("Activity-API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_CSV) return
        val csv = pendingCsv
        pendingCsv = null
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null || csv == null) return
        try {
            contentResolver.openOutputStream(uri)?.use { it.write(csv.toByteArray(Charsets.UTF_8)) }
            toast("CSV gespeichert")
        } catch (e: Exception) {
            toast("Fehler beim Speichern: ${e.message}")
        }
    }

    // ---------------------------------------------------------------- Helfer

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQ_CSV = 42
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private val TEXT = 0xFFE6E6E6.toInt()
        private val DIM = 0xFF8A8A8A.toInt()
        private val GREEN = 0xFF34C759.toInt()
        private val RED = 0xFFFF453A.toInt()
    }
}
