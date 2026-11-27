package de.zeiterfassung

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.text.InputType
import android.widget.EditText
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
    private lateinit var todayStamps: LinearLayout
    private lateinit var pauseSwitch: Switch
    private lateinit var dayList: LinearLayout
    private lateinit var statsText: TextView
    private var pendingCsv: String? = null
    private var photoUri: android.net.Uri? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        db = Db.get(this)

        status = findViewById(R.id.status)
        todayText = findViewById(R.id.todayText)
        todayStamps = findViewById(R.id.todayStamps)
        status.setOnClickListener { editLast() }
        photoUri = savedInstanceState?.getString(KEY_PHOTO)?.let { android.net.Uri.parse(it) }
        if (savedInstanceState == null) handleIntent(intent)
        pauseSwitch = findViewById(R.id.pauseSwitch)
        dayList = findViewById(R.id.dayList)
        statsText = findViewById(R.id.statsText)

        findViewById<View>(R.id.btnSettings).setOnClickListener { showSettings() }

        findViewById<View>(R.id.btnIn).setOnClickListener { stampNow(Stamp.IN) }
        findViewById<View>(R.id.btnOut).setOnClickListener { stampNow(Stamp.OUT) }
        findViewById<View>(R.id.btnManual).setOnClickListener { manualEntry(null) }
        findViewById<View>(R.id.btnExport).setOnClickListener { exportCsv() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        photoUri?.let { outState.putString(KEY_PHOTO, it.toString()) } // Kamera-App kann unsere App beenden
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** Aus dem Widget: direkt den letzten Stempel korrigieren. */
    private fun handleIntent(i: Intent?) {
        if (i != null && i.getBooleanExtra(EXTRA_EDIT_LAST, false)) {
            i.removeExtra(EXTRA_EDIT_LAST)
            editLast()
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

    private fun loadDays(): List<Day> =
        Calc.days(db.all(), db.pauseDisabledDays(), Prefs.activeRules(this), db.absences())

    private fun refresh() {
        val days = loadDays()
        val last = db.last()
        status.text = when {
            last == null -> "Noch keine Stempel"
            last.type == Stamp.IN -> "Eingestempelt seit ${Fmt.timeRel(last.ts)}   ✎"
            else -> "Ausgestempelt seit ${Fmt.timeRel(last.ts)}   ✎"
        }

        val today = LocalDate.now()
        val d = days.firstOrNull { it.date == today }
        val daily = Prefs.dailyMin(this)
        todayText.text = d?.let { Fmt.summary(it) + sollLine(it, daily) } ?: "Heute noch nichts erfasst."
        fillStampList(todayStamps, d?.stamps.orEmpty(), today)
        statsText.text = Stats.text(days, Prefs.weeklyMin(this), Prefs.workdays(this), today)
        // Schieberegler setzen, ohne den Listener auszulösen
        pauseSwitch.setOnCheckedChangeListener(null)
        pauseSwitch.isChecked = !db.isPauseDisabled(today)
        pauseSwitch.text = if (pauseSwitch.isChecked) "Auto-Pause heute" else "Auto-Pause heute (aus)"
        pauseSwitch.setOnCheckedChangeListener { _, checked ->
            db.setPauseDisabled(LocalDate.now(), !checked)
            changed()
        }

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
        if (d.stamps.isEmpty()) {
            top.addView(text(Absence.short(d.absence), 16f, ABS, bold = true))
        } else {
            top.addView(text("${Fmt.dur(d.netMin)} h", 16f, TEXT, bold = true))
        }
        box.addView(top)
        val daily = Prefs.dailyMin(this)
        val workdays = Prefs.workdays(this)

        var span = if (d.start != null) {
            Fmt.time(d.start) + " – " + (d.end?.let { Fmt.timeRel(it, d.date) } ?: "offen") +
                "   ·   " + Fmt.pauseShort(d)
        } else Absence.name(d.absence)
        if (d.absence != Absence.NONE && d.stamps.isNotEmpty()) span += "   ·   ${Absence.short(d.absence)}"
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, 0)
        }
        bottom.addView(text(span, 13f, if (d.stamps.isEmpty()) ABS else DIM), LinearLayout.LayoutParams(0, WRAP, 1f))
        Stats.dayDiff(d, daily, workdays)?.let { diff ->
            bottom.addView(text(Stats.signed(diff), 13f, if (diff >= 0) GREEN else RED))
        }
        box.addView(bottom)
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
        content.addView(
            text(
                if (d.absence != Absence.NONE) "${Absence.name(d.absence)}  ·  antippen zum Ändern"
                else "Urlaub / Gleitzeit eintragen …", 15f, ABS
            ).apply {
                setPadding(0, dp(8), 0, dp(8))
                setOnClickListener {
                    dialog?.dismiss()
                    chooseAbsence(listOf(date)) { showDay(date) }
                }
            }
        )
        if (d.stamps.isNotEmpty()) content.addView(text("Stempel antippen zum Bearbeiten", 12f, DIM))

        d.stamps.forEach { s ->
            val color = if (s.type == Stamp.IN) GREEN else RED
            val row = text("${Fmt.type(s.type)}     ${Fmt.timeRel(s.ts, date)}     ✎", 18f, color).apply {
                setPadding(0, dp(10), 0, dp(10))
                setOnClickListener {
                    dialog?.dismiss()
                    editStamp(s) { showDay(it) }
                }
            }
            content.addView(row)
        }

        val daily = Prefs.dailyMin(this)
        val summary = text(Fmt.summary(d) + sollLine(d, daily), 14f, TEXT).apply {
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
                loadDays().firstOrNull { it.date == date }?.let { summary.text = Fmt.summary(it) + sollLine(it, daily) }
            }
        }
        if (d.stamps.isNotEmpty()) content.addView(sw)

        val scroll = ScrollView(this).apply { addView(content) }
        dialog = AlertDialog.Builder(this)
            .setTitle(Fmt.date(date))
            .setView(scroll)
            .setPositiveButton("Schließen", null)
            .setNeutralButton("Stempel hinzufügen") { _, _ -> manualEntry(date) }
            .show()
    }

    /**
     * Ein Fenster zum Korrigieren eines Stempels: Ein/Aus, Datum, Uhrzeit, Löschen.
     * [after] wird nach Speichern/Löschen/Abbrechen aufgerufen (z. B. Tagesansicht wieder öffnen).
     */
    private fun editStamp(s: Stamp, after: ((LocalDate) -> Unit)? = null) {
        val orig = Fmt.ldt(s.ts)
        var date = orig.toLocalDate()
        var time = orig.toLocalTime().withSecond(0).withNano(0)
        var type = s.type

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }

        // Ein / Aus
        val typeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnIn = Button(this)
        val btnOut = Button(this)
        fun paintType() {
            listOf(btnIn to Stamp.IN, btnOut to Stamp.OUT).forEach { (b, t) ->
                val sel = type == t
                b.setTextColor(if (!sel) DIM else if (t == Stamp.IN) GREEN else RED)
                b.text = (if (sel) "● " else "○ ") + (if (t == Stamp.IN) "Ein" else "Aus")
            }
        }
        listOf(btnIn to Stamp.IN, btnOut to Stamp.OUT).forEachIndexed { i, (b, t) ->
            b.isAllCaps = false
            b.textSize = 16f
            b.setBackgroundResource(R.drawable.btn_bg)
            b.stateListAnimator = null
            b.setOnClickListener { type = t; paintType() }
            typeRow.addView(b, LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                if (i == 0) marginEnd = dp(6) else marginStart = dp(6)
            })
        }
        paintType()
        box.addView(typeRow)

        // Datum + Uhrzeit
        fun pickerButton() = Button(this).apply {
            isAllCaps = false
            textSize = 18f
            setTextColor(TEXT)
            setBackgroundResource(R.drawable.btn_bg)
            stateListAnimator = null
        }
        box.addView(text("Datum", 13f, DIM).apply { setPadding(0, dp(16), 0, dp(4)) })
        val btnDate = pickerButton().apply { text = Fmt.date(date) }
        btnDate.setOnClickListener { pickDate(date) { date = it; btnDate.text = Fmt.date(it) } }
        box.addView(btnDate, LinearLayout.LayoutParams(MATCH, WRAP))

        box.addView(text("Uhrzeit", 13f, DIM).apply { setPadding(0, dp(12), 0, dp(4)) })
        val btnTime = pickerButton().apply { text = time.toString() }
        btnTime.setOnClickListener { pickTime("Uhrzeit", time) { time = it; btnTime.text = it.toString() } }
        box.addView(btnTime, LinearLayout.LayoutParams(MATCH, WRAP))

        box.addView(
            text("Vorher: ${Fmt.type(s.type)} ${Fmt.date(orig.toLocalDate())} ${Fmt.time(s.ts)}", 12f, DIM)
                .apply { setPadding(0, dp(12), 0, 0) }
        )

        AlertDialog.Builder(this)
            .setTitle("Stempel korrigieren")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Speichern") { _, _ ->
                db.update(s.id, Fmt.millis(date.atTime(time)), type)
                changed()
                toast("Gespeichert: ${Fmt.type(type)} ${time}")
                after?.invoke(date)
            }
            .setNeutralButton("Löschen") { _, _ ->
                AlertDialog.Builder(this)
                    .setMessage("Stempel „${Fmt.type(s.type)} ${Fmt.time(s.ts)}“ wirklich löschen?")
                    .setPositiveButton("Löschen") { _, _ ->
                        db.delete(s.id); changed(); toast("Gelöscht")
                        after?.invoke(orig.toLocalDate())
                    }
                    .setNegativeButton("Abbrechen") { _, _ -> editStamp(s, after) }
                    .show()
            }
            .setNegativeButton("Abbrechen") { _, _ -> after?.invoke(orig.toLocalDate()) }
            .show()
    }

    /** Letzten Stempel korrigieren (Statuszeile, Widget). */
    private fun editLast() {
        val last = db.last()
        if (last == null) toast("Noch keine Stempel") else editStamp(last)
    }

    /** Stempel als antippbare Zeilen (Startseite „Heute“). */
    private fun fillStampList(box: LinearLayout, stamps: List<Stamp>, day: LocalDate) {
        box.removeAllViews()
        stamps.forEach { s ->
            box.addView(text("${Fmt.type(s.type)}   ${Fmt.timeRel(s.ts, day)}   ✎", 16f, if (s.type == Stamp.IN) GREEN else RED).apply {
                setPadding(0, dp(6), 0, dp(6))
                setOnClickListener { editStamp(s) }
            })
        }
    }

    // ---------------------------------------------------------------- Manuell

    private fun manualEntry(preset: LocalDate?) {
        val opts = arrayOf(
            "Arbeitszeit (Beginn + Ende)", "Nur Einstempeln", "Nur Ausstempeln",
            if (preset == null) "Urlaub (ein oder mehrere Tage)" else "Urlaub",
            "Halber Urlaubstag", "Gleitzeittag"
        )
        AlertDialog.Builder(this)
            .setTitle("Manuell eintragen")
            .setItems(opts) { _, which ->
                if (which >= 3) {
                    val type = when (which) {
                        3 -> Absence.VACATION
                        4 -> Absence.HALF
                        else -> Absence.FLEX
                    }
                    enterAbsence(type, preset)
                    return@setItems
                }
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

    // ---------------------------------------------------------------- Urlaub / Gleitzeit

    /** Neue Abwesenheit: Urlaub auch über einen Zeitraum, halber Tag und Gleittag für ein Datum. */
    private fun enterAbsence(type: Int, preset: LocalDate?) {
        if (preset != null) {
            saveAbsence(listOf(preset), type)
            return
        }
        if (type != Absence.VACATION) {
            toast("Datum für ${Absence.name(type)} wählen")
            pickDate(LocalDate.now()) { saveAbsence(listOf(it), type) }
            return
        }
        toast("Erster Urlaubstag")
        pickDate(LocalDate.now()) { from ->
            toast("Letzter Urlaubstag")
            pickDate(from) { to ->
                if (to.isBefore(from)) {
                    toast("Ende liegt vor dem Beginn")
                } else {
                    val workdays = Prefs.workdays(this)
                    val all = generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.toList()
                    // Bei Zeiträumen nur Arbeitstage (z. B. Mo–Fr), einzelner Tag immer
                    val selected = if (all.size == 1) all else all.filter { it.dayOfWeek.value <= workdays }
                    if (selected.isEmpty()) toast("Keine Arbeitstage im Zeitraum") else saveAbsence(selected, type)
                }
            }
        }
    }

    private fun saveAbsence(days: List<LocalDate>, type: Int) {
        db.setAbsence(days, type)
        changed()
        if (days.size == 1) {
            toast("${Absence.name(type)} eingetragen")
            showDay(days.first())
        } else {
            val n = days.size
            toast("Urlaub eingetragen: $n Arbeitstage (${Fmt.csvDate(days.first())} – ${Fmt.csvDate(days.last())})")
        }
    }

    /** Auswahl im Tagesdialog: Art ändern oder entfernen. */
    private fun chooseAbsence(days: List<LocalDate>, after: () -> Unit) {
        val opts = arrayOf("Urlaub", "Halber Urlaubstag", "Gleitzeittag", "Entfernen")
        AlertDialog.Builder(this)
            .setTitle("Abwesenheit")
            .setItems(opts) { _, which ->
                val type = when (which) {
                    0 -> Absence.VACATION
                    1 -> Absence.HALF
                    2 -> Absence.FLEX
                    else -> Absence.NONE
                }
                db.setAbsence(days, type)
                changed()
                if (loadDays().any { it.date == days.first() }) after()
            }
            .setNegativeButton("Abbrechen") { _, _ -> after() }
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
        if (requestCode == REQ_IMPORT) {
            data?.data?.takeIf { resultCode == RESULT_OK }?.let { runImport(it) }
            return
        }
        if (requestCode == REQ_PHOTO) {
            photoUri?.takeIf { resultCode == RESULT_OK }?.let { runPhotoImport(it) }
            return
        }
        if (requestCode == REQ_GALLERY) {
            data?.data?.takeIf { resultCode == RESULT_OK }?.let { runPhotoImport(it) }
            return
        }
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

    // ---------------------------------------------------------------- Einstellungen

    private fun sollLine(d: Day, daily: Long): String {
        val diff = Stats.dayDiff(d, daily, Prefs.workdays(this)) ?: return ""
        val soll = Stats.sollFor(d.date, daily, Prefs.workdays(this))
        val credit = Stats.credit(d, daily)
        return buildString {
            append(if (d.stamps.isEmpty()) "\n\n" else "\n")
            if (credit > 0) append("Gutschr ${Fmt.dur(credit)} h\n")
            append("Soll    ${Fmt.dur(soll)} h  (${Stats.signed(diff)})")
        }
    }

    private fun showSettings() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), 0)
        }
        box.addView(text("Wochenarbeitszeit (Stunden)", 13f, DIM))
        val weekly = EditText(this).apply {
            setText(Prefs.hoursText(Prefs.weeklyMin(this@MainActivity)))
            inputType = InputType.TYPE_CLASS_TEXT
            hint = "z. B. 40 oder 38,5"
            setTextColor(TEXT)
            setHintTextColor(DIM)
        }
        box.addView(weekly)
        box.addView(text("Arbeitstage pro Woche", 13f, DIM).apply { setPadding(0, dp(12), 0, 0) })
        val days = EditText(this).apply {
            setText(Prefs.workdays(this@MainActivity).toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            setTextColor(TEXT)
        }
        box.addView(days)
        box.addView(text("Daraus ergibt sich das Tages-Soll für das Plus/Minus.\n0 Stunden = kein Soll.", 12f, DIM)
            .apply { setPadding(0, dp(8), 0, 0) })

        // --- Pausenregelung
        box.addView(text("Automatische Pause", 13f, DIM).apply { setPadding(0, dp(20), 0, 0) })
        val legal = Switch(this).apply {
            text = "Gesetzliche Pausenregelung\n30 min ab 6 h · 45 min ab 9 h"
            setTextColor(TEXT)
            textSize = 15f
            minHeight = dp(48)
            isChecked = Prefs.legalPause(this@MainActivity)
            thumbTintList = getColorStateList(R.color.switch_thumb)
            trackTintList = getColorStateList(R.color.switch_track)
        }
        box.addView(legal)

        val custom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        custom.addView(text("Eigene Regeln – gilt jeweils die höchste überschrittene Grenze:", 12f, DIM)
            .apply { setPadding(0, dp(8), 0, dp(4)) })
        val ruleRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        custom.addView(ruleRows)
        Prefs.customRules(this).forEach { addRuleRow(ruleRows, it) }
        custom.addView(Button(this).apply {
            text = "+ Regel hinzufügen"
            isAllCaps = false
            setTextColor(TEXT)
            setBackgroundResource(R.drawable.btn_bg)
            stateListAnimator = null
            setOnClickListener { addRuleRow(ruleRows, null) }
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        custom.visibility = if (legal.isChecked) View.GONE else View.VISIBLE
        legal.setOnCheckedChangeListener { _, on -> custom.visibility = if (on) View.GONE else View.VISIBLE }
        box.addView(custom)

        // --- Einmalige Datenübernahme
        var settingsDialog: AlertDialog? = null
        box.addView(text("Alte Daten übernehmen", 13f, DIM).apply { setPadding(0, dp(20), 0, dp(4)) })
        box.addView(text("Vor dem Übernehmen gibt es immer eine Vorschau zum Prüfen und Korrigieren.", 12f, DIM))
        fun importButton(label: String, action: () -> Unit) = box.addView(Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(TEXT)
            setBackgroundResource(R.drawable.btn_bg)
            stateListAnimator = null
            setOnClickListener { settingsDialog?.dismiss(); action() }
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        importButton("CSV- oder Excel-Datei importieren") { pickImport() }
        importButton("Zettel abfotografieren") { takePhoto() }
        importButton("Foto aus der Galerie") { pickPhoto() }
        box.addView(View(this), LinearLayout.LayoutParams(MATCH, dp(12)))

        settingsDialog = AlertDialog.Builder(this)
            .setTitle("Einstellungen")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Speichern") { _, _ ->
                val w = Prefs.parseHours(weekly.text.toString())
                val wd = days.text.toString().trim().toIntOrNull()
                val rules = readRules(ruleRows)
                if (w == null || wd == null || wd !in 1..7) {
                    toast("Ungültige Eingabe – Stunden z. B. 40 oder 38,5; Tage 1–7")
                } else if (!legal.isChecked && rules == null) {
                    toast("Regel ungültig – ab z. B. 6 oder 5,5 Stunden, Pause 0–180 Minuten")
                } else {
                    Prefs.save(this, w, wd, legal.isChecked, rules ?: Prefs.customRules(this))
                    StampWidget.refreshAll(this)
                    refresh()
                    toast("Gespeichert: ${Fmt.dur(w)} h / Woche")
                }
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    /** Eine Zeile: „ab [__] h  →  [__] min  ✕“ */
    private fun addRuleRow(parent: LinearLayout, rule: PauseRule?) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        fun field(value: String, hintText: String, type: Int) = EditText(this).apply {
            setText(value)
            hint = hintText
            inputType = type
            setTextColor(TEXT)
            setHintTextColor(DIM)
            gravity = android.view.Gravity.CENTER
        }
        row.addView(text("ab ", 15f, TEXT))
        row.addView(
            field(rule?.let { Prefs.hoursText(it.afterMin) } ?: "", "Std.", InputType.TYPE_CLASS_TEXT),
            LinearLayout.LayoutParams(0, WRAP, 1f)
        )
        row.addView(text(" h  →  ", 15f, TEXT))
        row.addView(
            field(rule?.pauseMin?.toString() ?: "", "Min.", InputType.TYPE_CLASS_NUMBER),
            LinearLayout.LayoutParams(0, WRAP, 1f)
        )
        row.addView(text(" min", 15f, TEXT))
        row.addView(text("  ✕", 18f, RED).apply {
            setPadding(dp(8), dp(8), dp(4), dp(8))
            setOnClickListener { parent.removeView(row) }
        })
        parent.addView(row)
    }

    /** Liest alle Regelzeilen; leere Zeilen werden ignoriert, null bei ungültiger Eingabe. */
    private fun readRules(parent: LinearLayout): List<PauseRule>? {
        val rules = ArrayList<PauseRule>()
        for (i in 0 until parent.childCount) {
            val row = parent.getChildAt(i) as LinearLayout
            val hours = (row.getChildAt(1) as EditText).text.toString().trim()
            val mins = (row.getChildAt(3) as EditText).text.toString().trim()
            if (hours.isEmpty() && mins.isEmpty()) continue
            val after = Prefs.parseHours(hours) ?: return null
            val pause = mins.toLongOrNull() ?: return null
            if (pause !in 0..180 || after > 24 * 60) return null
            rules.add(PauseRule(after, pause))
        }
        return rules.distinctBy { it.afterMin }.sortedBy { it.afterMin }
    }

    // ---------------------------------------------------------------- Import

    private fun pickImport() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(
                Intent.EXTRA_MIME_TYPES, arrayOf(
                    "text/csv", "text/comma-separated-values", "text/plain",
                    "application/csv", "application/vnd.ms-excel",
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
                    "application/octet-stream"
                )
            )
        startActivityForResult(i, REQ_IMPORT)
    }

    private fun runImport(uri: android.net.Uri) {
        toast("Datei wird gelesen …")
        Thread {
            val result = runCatching { Importer.read(this, uri) }
            runOnUiThread {
                result.fold(
                    onSuccess = { showImportPreview(it) },
                    onFailure = {
                        AlertDialog.Builder(this)
                            .setTitle("Import fehlgeschlagen")
                            .setMessage(it.message ?: it.toString())
                            .setPositiveButton("OK", null)
                            .show()
                    }
                )
            }
        }.start()
    }

    // ---------------------------------------------------------------- Foto-Import

    private fun takePhoto() {
        try {
            val dir = java.io.File(cacheDir, "photos").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() } // alte Fotos aufräumen
            val file = java.io.File(dir, "zettel_${System.currentTimeMillis()}.jpg")
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.files", file)
            photoUri = uri
            val i = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE)
                .putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
                .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivityForResult(i, REQ_PHOTO)
        } catch (e: Exception) {
            toast("Kamera konnte nicht geöffnet werden – bitte „Foto aus der Galerie“ nutzen")
        }
    }

    private fun pickPhoto() {
        val i = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        startActivityForResult(Intent.createChooser(i, "Foto wählen"), REQ_GALLERY)
    }

    private fun runPhotoImport(uri: android.net.Uri) {
        toast("Text wird erkannt …")
        PhotoImport.recognize(this, uri) { result ->
            result.fold(
                onSuccess = { scan ->
                    val rows = Importer.extract(scan.rows, useHeaders = false)
                        .distinct()
                        .sortedWith(compareBy<ImportRow>({ it.date }, { it.start }))
                    if (rows.isEmpty()) {
                        AlertDialog.Builder(this)
                            .setTitle("Keine Zeiten erkannt")
                            .setMessage(
                                "Auf dem Foto wurden keine Zeilen mit Datum und zwei Uhrzeiten gefunden.\n\n" +
                                    "Tipps: Zettel gerade und formatfüllend fotografieren, gutes Licht, " +
                                    "keine Schatten. Pro Zeile: Datum, Beginn, Ende.\n\n" +
                                    "Erkannter Text (Anfang):\n" + scan.rawText.take(400)
                            )
                            .setPositiveButton("OK", null)
                            .show()
                    } else {
                        showImportPreview(rows, fromPhoto = true)
                    }
                },
                onFailure = {
                    AlertDialog.Builder(this)
                        .setTitle("Texterkennung fehlgeschlagen")
                        .setMessage(it.message ?: it.toString())
                        .setPositiveButton("OK", null)
                        .show()
                }
            )
        }
    }

    // ---------------------------------------------------------------- Vorschau

    /** Vorschau mit allen gefundenen Zeilen – jede Zeile antippen zum Korrigieren oder Entfernen. */
    private fun showImportPreview(found: List<ImportRow>, fromPhoto: Boolean = false) {
        if (found.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("Nichts gefunden")
                .setMessage(
                    "In der Datei wurden keine Zeilen mit Datum, Beginn und Ende erkannt.\n\n" +
                        "Tipp: Spalten mit „Datum“, „Beginn“ und „Ende“ überschreiben, " +
                        "Datum als TT.MM.JJJJ und Zeiten als HH:MM."
                )
                .setPositiveButton("OK", null)
                .show()
            return
        }
        previewDialog(found.toMutableList(), fromPhoto)
    }

    private fun previewDialog(rows: MutableList<ImportRow>, fromPhoto: Boolean) {
        if (rows.isEmpty()) { toast("Keine Zeilen mehr übrig"); return }
        rows.sortWith(compareBy<ImportRow>({ it.date }, { it.start }))
        val existing = loadDays().associateBy { it.date }
        val dates = rows.map { it.date }.toSortedSet()
        val clash = dates.filter { existing[it]?.stamps?.isNotEmpty() == true }
        var dialog: AlertDialog? = null

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(8))
        }
        box.addView(text(buildString {
            append("${rows.size} Arbeitszeiten an ${dates.size} Tagen\n")
            append("${Fmt.csvDate(dates.first())} – ${Fmt.csvDate(dates.last())}")
            if (clash.isNotEmpty()) append("\n${clash.size} Tage haben schon Einträge (markiert mit •)")
            if (fromPhoto) append("\n\nBitte prüfen – Texterkennung kann sich irren.")
            append("\nZeile antippen zum Korrigieren.")
        }, 13f, DIM).apply { setPadding(0, 0, 0, dp(8)) })

        rows.forEachIndexed { i, r ->
            val mark = if (r.date in clash) " •" else ""
            box.addView(text("${Fmt.date(r.date)}   ${r.start} – ${r.end}$mark   ✎", 15f, TEXT).apply {
                typeface = Typeface.MONOSPACE
                setPadding(0, dp(8), 0, dp(8))
                setOnClickListener {
                    dialog?.dismiss()
                    editImportRow(rows, i, fromPhoto)
                }
            })
        }

        val b = AlertDialog.Builder(this)
            .setTitle("Import prüfen")
            .setView(ScrollView(this).apply { addView(box) })
        if (clash.isEmpty()) {
            b.setPositiveButton("Importieren") { _, _ -> doImport(rows, emptyList()) }
        } else {
            b.setPositiveButton("Vorhandene ersetzen") { _, _ ->
                doImport(rows, clash.flatMap { d -> existing.getValue(d).stamps.map { it.id } })
            }
            b.setNeutralButton("Vorhandene überspringen") { _, _ ->
                val skip = clash.toSet()
                doImport(rows.filter { it.date !in skip }, emptyList())
            }
        }
        dialog = b.setNegativeButton("Abbrechen", null).show()
    }

    private fun editImportRow(rows: MutableList<ImportRow>, i: Int, fromPhoto: Boolean) {
        val r = rows[i]
        val opts = arrayOf("Datum ändern", "Beginn ändern (${r.start})", "Ende ändern (${r.end})", "Zeile entfernen")
        AlertDialog.Builder(this)
            .setTitle("${Fmt.date(r.date)}  ${r.start} – ${r.end}")
            .setItems(opts) { _, which ->
                when (which) {
                    0 -> pickDate(r.date) { rows[i] = r.copy(date = it); previewDialog(rows, fromPhoto) }
                    1 -> pickTime("Beginn", r.start) { rows[i] = r.copy(start = it); previewDialog(rows, fromPhoto) }
                    2 -> pickTime("Ende", r.end) { rows[i] = r.copy(end = it); previewDialog(rows, fromPhoto) }
                    else -> { rows.removeAt(i); previewDialog(rows, fromPhoto) }
                }
            }
            .setNegativeButton("Zurück") { _, _ -> previewDialog(rows, fromPhoto) }
            .show()
    }

    private fun doImport(rows: List<ImportRow>, deleteIds: List<Long>) {
        val stamps = ArrayList<Pair<Long, Int>>(rows.size * 2)
        for (r in rows) {
            val endDate = if (r.end.isAfter(r.start)) r.date else r.date.plusDays(1) // über Mitternacht
            stamps.add(Fmt.millis(r.date.atTime(r.start)) to Stamp.IN)
            stamps.add(Fmt.millis(endDate.atTime(r.end)) to Stamp.OUT)
        }
        db.importStamps(deleteIds, stamps)
        changed()
        toast("${rows.size} Arbeitszeiten importiert")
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
        private const val REQ_IMPORT = 43
        private const val REQ_PHOTO = 44
        private const val REQ_GALLERY = 45
        private const val KEY_PHOTO = "photo_uri"
        const val EXTRA_EDIT_LAST = "edit_last"
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private val TEXT = 0xFFE6E6E6.toInt()
        private val DIM = 0xFF8A8A8A.toInt()
        private val GREEN = 0xFF34C759.toInt()
        private val RED = 0xFFFF453A.toInt()
        private val ABS = 0xFF64D2FF.toInt()
    }
}
