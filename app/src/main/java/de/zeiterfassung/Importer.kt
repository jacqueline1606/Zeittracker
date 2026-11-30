package de.zeiterfassung

import android.content.Context
import android.net.Uri
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.time.LocalDate
import java.time.LocalTime
import java.util.zip.ZipInputStream
import kotlin.math.floor
import kotlin.math.roundToInt

/** Eine importierte Arbeitszeit. */
data class ImportRow(
    val date: LocalDate,
    val start: LocalTime,
    val end: LocalTime,
    val incomplete: Boolean = false // Foto: Datum erkannt, Zeiten fehlen → in der Vorschau ergänzen
)

/** Tabellenzelle: Text und – bei Excel-Zahlen – der Zahlenwert. */
data class Cell(val text: String, val num: Double? = null)

/**
 * Liest CSV- oder Excel-Dateien (.xlsx) und sucht pro Zeile Datum, Beginn und Ende.
 *
 * 1. Gibt es eine Kopfzeile mit „Datum“ + „Beginn/Start/Von/Kommen“ + „Ende/Bis/Gehen“,
 *    werden genau diese Spalten benutzt.
 * 2. Sonst: in jeder Zeile die erste Zelle mit Datum und danach die ersten zwei Uhrzeiten.
 */
object Importer {

    fun read(ctx: Context, uri: Uri): List<ImportRow> {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IllegalArgumentException("Datei konnte nicht gelesen werden")
        if (bytes.size >= 4 && bytes[0] == 0xD0.toByte() && bytes[1] == 0xCF.toByte() &&
            bytes[2] == 0x11.toByte() && bytes[3] == 0xE0.toByte()
        ) {
            throw IllegalArgumentException(
                "Das alte Excel-Format (.xls) wird nicht unterstützt. " +
                    "Bitte in Excel als .xlsx oder .csv speichern."
            )
        }
        val sheets = if (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            Xlsx.sheets(bytes)
        } else {
            listOf(CsvReader.parse(decode(bytes)))
        }
        return sheets.flatMap { extract(it) }
            .distinct()
            .sortedWith(compareBy<ImportRow>({ it.date }, { it.start }))
    }

    // ------------------------------------------------------------ Erkennung

    private val headDate = Regex("""^(datum|date|tag|arbeitstag)\b.*""")
    private val headStart = Regex("""^(arbeits)?(beginn|start|anfang|von|kommen|kommt|ankunft|ein|einstempeln|eingestempelt)\b.*""")
    private val headEnd = Regex("""^(arbeits)?(ende|end|bis|gehen|geht|feierabend|aus|ausstempeln|ausgestempelt)\b.*""")

    fun extract(rows: List<List<Cell>>, useHeaders: Boolean = true): List<ImportRow> {
        val result = ArrayList<ImportRow>()
        var dateCol = -1
        var startCol = -1
        var endCol = -1

        for (row in rows) {
            // Kopfzeile?
            val heads = row.map { it.text.trim().lowercase() }
            val d = heads.indexOfFirst { headDate.matches(it) }
            val s = heads.indexOfFirst { headStart.matches(it) }
            val e = heads.indexOfFirst { headEnd.matches(it) }
            if (useHeaders && d >= 0 && s >= 0 && e >= 0 && s != e) {
                dateCol = d; startCol = s; endCol = e
                continue
            }

            val parsed = if (dateCol >= 0) byColumns(row, dateCol, startCol, endCol) else byGuess(row)
            if (parsed != null && parsed.start != parsed.end) result.add(parsed)
        }
        return result
    }

    private fun byColumns(row: List<Cell>, dc: Int, sc: Int, ec: Int): ImportRow? {
        val date = row.getOrNull(dc)?.let { parseDate(it) } ?: return null
        val start = row.getOrNull(sc)?.let { parseTime(it, allowDateTime = true) } ?: return null
        val end = row.getOrNull(ec)?.let { parseTime(it, allowDateTime = true) } ?: return null
        return ImportRow(date, start, end)
    }

    private fun byGuess(row: List<Cell>): ImportRow? {
        var date: LocalDate? = null
        var dateIdx = -1
        for ((i, c) in row.withIndex()) {
            val d = parseDate(c)
            if (d != null) { date = d; dateIdx = i; break }
        }
        if (date == null) return null
        val times = ArrayList<LocalTime>(2)
        for (i in (dateIdx + 1) until row.size) {
            parseTime(row[i], allowDateTime = false)?.let { times.add(it) }
            if (times.size == 2) break
        }
        return if (times.size == 2) ImportRow(date, times[0], times[1]) else null
    }

    // ------------------------------------------------------------ Datum / Uhrzeit

    private val reDe = Regex("""(\d{1,2})\.(\d{1,2})\.(\d{2,4})""")
    private val reIso = Regex("""(\d{4})-(\d{1,2})-(\d{1,2})""")
    private val reSlash = Regex("""(\d{1,2})/(\d{1,2})/(\d{2,4})""")
    private val reTime = Regex("""^(\d{1,2})[:.](\d{2})(?::(\d{2}))?\s*(uhr|h)?$""")
    private val excelEpoch: LocalDate = LocalDate.of(1899, 12, 30)

    fun parseDate(c: Cell): LocalDate? {
        c.num?.let { n ->
            // Excel-Seriennummer (ca. 1954 – 2119)
            return if (n >= 20000 && n < 80000) excelEpoch.plusDays(floor(n).toLong()) else null
        }
        val t = c.text.trim()
        if (t.isEmpty()) return null
        return try {
            reDe.find(t)?.let { m ->
                val (d, mo, y) = m.destructured
                LocalDate.of(year(y), mo.toInt(), d.toInt())
            } ?: reIso.find(t)?.let { m ->
                val (y, mo, d) = m.destructured
                LocalDate.of(y.toInt(), mo.toInt(), d.toInt())
            } ?: reSlash.find(t)?.let { m ->
                var a = m.groupValues[1].toInt()
                var b = m.groupValues[2].toInt()
                if (b > 12 && a <= 12) { val x = a; a = b; b = x } // US-Format m/d/y
                LocalDate.of(year(m.groupValues[3]), b, a)
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun year(y: String): Int = y.toInt().let { if (y.length <= 2) 2000 + it else it }

    fun parseTime(c: Cell, allowDateTime: Boolean): LocalTime? {
        c.num?.let { n ->
            if (n < 0) return null
            if (!allowDateTime && (n >= 1 || n == 0.0)) return null // 0 = meist leere Zahl, nicht Mitternacht
            val frac = n - floor(n)
            val min = (frac * 1440).roundToInt().coerceIn(0, 1439)
            return LocalTime.of(min / 60, min % 60)
        }
        val t = c.text.trim().lowercase()
        reTime.matchEntire(t)?.let { m ->
            val h = m.groupValues[1].toInt()
            val mi = m.groupValues[2].toInt()
            return if (h <= 23 && mi <= 59) LocalTime.of(h, mi) else null
        }
        if (allowDateTime) {
            // z. B. "26.11.2026 08:15" – Uhrzeit am Ende
            Regex("""(\d{1,2}):(\d{2})(?::\d{2})?\s*$""").find(t)?.let { m ->
                val h = m.groupValues[1].toInt()
                val mi = m.groupValues[2].toInt()
                if (h <= 23 && mi <= 59) return LocalTime.of(h, mi)
            }
        }
        return null
    }

    // ------------------------------------------------------------ Text-Kodierung

    private fun decode(bytes: ByteArray): String {
        var b = bytes
        if (b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte()) {
            b = b.copyOfRange(3, b.size)
        }
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(b)).toString()
        } catch (e: CharacterCodingException) {
            String(b, Charset.forName("windows-1252")) // typisches Excel-CSV unter Windows
        }
    }
}

/** Einfacher CSV-Parser mit Anführungszeichen; Trennzeichen ; , oder Tab wird erkannt. */
object CsvReader {
    fun parse(text: String): List<List<Cell>> {
        val sep = detectSeparator(text)
        val rows = ArrayList<List<Cell>>()
        var row = ArrayList<Cell>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { field.append('"'); i++ } else quoted = false
                } else field.append(ch)
            } else when (ch) {
                '"' -> quoted = true
                sep -> { row.add(Cell(field.toString())); field.setLength(0) }
                '\r' -> {}
                '\n' -> {
                    row.add(Cell(field.toString())); field.setLength(0)
                    rows.add(row); row = ArrayList()
                }
                else -> field.append(ch)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row.add(Cell(field.toString())); rows.add(row) }
        return rows
    }

    private fun detectSeparator(text: String): Char {
        val sample = text.lineSequence().filter { it.isNotBlank() }.take(10).joinToString("\n")
        val counts = listOf(';', '\t', ',').associateWith { c -> sample.count { it == c } }
        return counts.maxByOrNull { it.value }?.takeIf { it.value > 0 }?.key ?: ';'
    }
}

/** Minimaler .xlsx-Leser (ZIP + XML), liest alle Tabellenblätter. */
object Xlsx {
    fun sheets(bytes: ByteArray): List<List<List<Cell>>> {
        val files = HashMap<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            var e = z.nextEntry
            while (e != null) {
                val n = e.name
                if (n == "xl/sharedStrings.xml" || (n.startsWith("xl/worksheets/sheet") && n.endsWith(".xml"))) {
                    files[n] = z.readBytes()
                }
                e = z.nextEntry
            }
        }
        val shared = files["xl/sharedStrings.xml"]?.let { sharedStrings(it) } ?: emptyList()
        val names = files.keys.filter { it.startsWith("xl/worksheets/") }
            .sortedBy { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        if (names.isEmpty()) throw IllegalArgumentException("Keine Tabelle in der Excel-Datei gefunden")
        return names.map { sheet(files.getValue(it), shared) }
    }

    private fun parser(bytes: ByteArray): XmlPullParser =
        Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            setInput(ByteArrayInputStream(bytes), "UTF-8")
        }

    private fun sharedStrings(bytes: ByteArray): List<String> {
        val list = ArrayList<String>()
        val p = parser(bytes)
        var sb: StringBuilder? = null
        var inT = false
        var inPhonetic = false
        loop@ while (true) {
            when (p.next()) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "si" -> sb = StringBuilder()
                    "t" -> inT = true
                    "rPh" -> inPhonetic = true
                }
                XmlPullParser.TEXT -> if (inT && !inPhonetic) sb?.append(p.text)
                XmlPullParser.END_TAG -> when (p.name) {
                    "si" -> { list.add(sb?.toString() ?: ""); sb = null }
                    "t" -> inT = false
                    "rPh" -> inPhonetic = false
                }
                XmlPullParser.END_DOCUMENT -> break@loop
            }
        }
        return list
    }

    private fun sheet(bytes: ByteArray, shared: List<String>): List<List<Cell>> {
        val rows = ArrayList<List<Cell>>()
        val p = parser(bytes)
        var row: MutableList<Cell>? = null
        var col = 0
        var type: String? = null
        val value = StringBuilder()
        var inValue = false
        loop@ while (true) {
            when (p.next()) {
                XmlPullParser.START_TAG -> when (p.name) {
                    "row" -> row = ArrayList()
                    "c" -> {
                        col = colIndex(p.getAttributeValue(null, "r")) ?: (row?.size ?: 0)
                        type = p.getAttributeValue(null, "t")
                        value.setLength(0)
                    }
                    "v", "t" -> inValue = true
                }
                XmlPullParser.TEXT -> if (inValue) value.append(p.text)
                XmlPullParser.END_TAG -> when (p.name) {
                    "v", "t" -> inValue = false
                    "c" -> {
                        val r = row ?: continue@loop
                        val raw = value.toString()
                        val cell = when (type) {
                            "s" -> Cell(shared.getOrElse(raw.trim().toIntOrNull() ?: -1) { "" })
                            "str", "inlineStr", "b", "e" -> Cell(raw)
                            else -> Cell(raw, raw.trim().toDoubleOrNull())
                        }
                        while (r.size < col) r.add(Cell(""))
                        r.add(cell)
                    }
                    "row" -> { row?.let { rows.add(it) }; row = null }
                }
                XmlPullParser.END_DOCUMENT -> break@loop
            }
        }
        return rows
    }

    /** "B12" → 1 */
    private fun colIndex(ref: String?): Int? {
        if (ref.isNullOrEmpty()) return null
        var n = 0
        for (ch in ref) {
            if (ch in 'A'..'Z') n = n * 26 + (ch - 'A' + 1) else break
        }
        return if (n > 0) n - 1 else null
    }
}
