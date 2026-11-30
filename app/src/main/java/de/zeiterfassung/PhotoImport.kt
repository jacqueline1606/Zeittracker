package de.zeiterfassung

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Ergebnis der Texterkennung: gefundene Zeilen + Rohtext (für Hinweise). */
data class Scan(val rows: List<ImportRow>, val rawText: String)

/**
 * Foto eines Stundenzettels (Handschrift, Ausdruck, Bildschirm) → Arbeitszeiten.
 *
 * 1. Foto verkleinern (dämpft Moiré bei Bildschirmfotos) und Drehung aus EXIF übernehmen.
 * 2. Texterkennung (Google ML Kit, offline).
 * 3. In jeder erkannten Textzeile Daten und Uhrzeiten per tolerantem Suchmuster finden –
 *    Störzeichen („—_17:00“, „16.11.2026.“) und typische Verwechsler (g→9, O→0, l→1 …) werden abgefangen.
 * 4. Jedes Datum ist ein Anker; jede Uhrzeit gehört zum Datum mit dem kleinsten Höhenabstand
 *    (auch wenn Spalten getrennt erkannt werden oder der Zettel schief ist).
 * 5. Pro Datum: die ersten zwei Zeiten von links = Beginn und Ende.
 *    Datum ohne (zwei) Zeiten wird als unvollständig gemeldet und kann in der Vorschau ergänzt werden.
 */
object PhotoImport {

    private const val MAX_SIDE = 2400

    fun recognize(ctx: Context, uri: Uri, cb: (Result<Scan>) -> Unit) {
        val image = try {
            val (bmp, rotation) = loadBitmap(ctx, uri)
            InputImage.fromBitmap(bmp, rotation)
        } catch (e: Exception) {
            cb(Result.failure(IllegalArgumentException("Foto konnte nicht geladen werden: ${e.message}")))
            return
        }
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        recognizer.process(image)
            .addOnSuccessListener { text ->
                val rows = runCatching { parse(text) }.getOrElse { emptyList() }
                cb(Result.success(Scan(rows, text.text)))
                recognizer.close()
            }
            .addOnFailureListener { e ->
                cb(Result.failure(e))
                recognizer.close()
            }
    }

    // ------------------------------------------------------------ Bild laden

    private fun loadBitmap(ctx: Context, uri: Uri): Pair<Bitmap, Int> {
        val cr = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        val longSide = max(bounds.outWidth, bounds.outHeight)
        if (longSide <= 0) throw IllegalArgumentException("kein Bild")

        var sample = 1
        while (longSide / (sample * 2) >= MAX_SIDE) sample *= 2
        var bmp = cr.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: throw IllegalArgumentException("Bild nicht lesbar")

        val side = max(bmp.width, bmp.height)
        if (side > MAX_SIDE) {
            val f = MAX_SIDE.toFloat() / side
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * f).roundToInt(), (bmp.height * f).roundToInt(), true)
        }

        val rotation = runCatching {
            cr.openInputStream(uri)?.use {
                when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        }.getOrDefault(0)
        return bmp to rotation
    }

    // ------------------------------------------------------------ Auswertung

    private class Anchor(val date: LocalDate, val cy: Float, val x: Float) {
        val times = ArrayList<Pair<Float, LocalTime>>() // x, Uhrzeit
    }

    private class TimeHit(val time: LocalTime, val cy: Float, val x: Float)

    private fun parse(t: Text): List<ImportRow> {
        val anchors = ArrayList<Anchor>()
        val times = ArrayList<TimeHit>()
        val heights = ArrayList<Float>()

        for (block in t.textBlocks) for (line in block.lines) {
            val box = line.boundingBox ?: continue
            heights.add(box.height().toFloat())
            val found = parseText(line.text)
            val len = max(1, line.text.length)
            fun xAt(i: Int) = box.left + box.width() * (i.toFloat() / len)
            val cy = box.exactCenterY()
            found.dates.forEach { (i, d) -> anchors.add(Anchor(d, cy, xAt(i))) }
            found.times.forEach { (i, tm) -> times.add(TimeHit(tm, cy, xAt(i))) }
        }
        if (anchors.isEmpty()) return emptyList()

        val medH = heights.sorted().let { if (it.isEmpty()) 40f else it[it.size / 2] }
        val ys = anchors.map { it.cy }.sorted()
        val gaps = ys.zipWithNext { a, b -> b - a }.filter { it > medH * 0.5f }.sorted()
        val spacing = if (gaps.isEmpty()) medH * 2.5f else gaps[gaps.size / 2]
        val tol = max(spacing * 0.6f, medH * 1.2f)

        for (tm in times) {
            val best = anchors
                .filter { tm.x >= it.x - medH }            // Zeiten stehen rechts vom Datum
                .minByOrNull { abs(tm.cy - it.cy) } ?: continue
            if (abs(tm.cy - best.cy) <= tol) best.times.add(tm.x to tm.time)
        }

        // Gleiches Datum mehrfach erkannt → das mit den meisten Zeiten behalten
        return anchors.groupBy { it.date }.values.map { list -> list.maxByOrNull { it.times.size }!! }
            .map { a ->
                val ts = a.times.sortedBy { it.first }.map { it.second }
                when {
                    ts.size >= 2 && ts[0] != ts[1] -> ImportRow(a.date, ts[0], ts[1])
                    ts.isNotEmpty() -> ImportRow(a.date, ts[0], ts[0], incomplete = true)
                    else -> ImportRow(a.date, LocalTime.MIDNIGHT, LocalTime.MIDNIGHT, incomplete = true)
                }
            }
            .sortedBy { it.date }
    }

    // ------------------------------------------------------------ Text → Datum/Zeiten

    class Found(val dates: List<Pair<Int, LocalDate>>, val times: List<Pair<Int, LocalTime>>)

    private val map = mapOf(
        'o' to '0', 'O' to '0', 'D' to '0', 'Q' to '0',
        'l' to '1', 'I' to '1', 'i' to '1', '|' to '1', '!' to '1', ']' to '1',
        'z' to '2', 'Z' to '2', 's' to '5', 'S' to '5', 'b' to '6', 'G' to '6',
        'B' to '8', 'T' to '7', 'g' to '9', 'q' to '9'
    )
    private const val SEP = """\s?[.,·\-/‹›«»'`´]\s?"""
    private val reDate = Regex("""(?<!\d)(\d{1,2})$SEP(\d{1,2})$SEP(\d{4}|\d{2})(?!\d)""")
    private val reDateNoYear = Regex("""(?<!\d)(\d{1,2})\.(\d{1,2})\.(?!\d)""")
    private val reTime = Regex("""(?<!\d)([01]?\d|2[0-3])\s?[:.;,]\s?([0-5]\d)(?!\d)""")
    private val reTime4 = Regex("""(?<!\d)([01]\d|2[0-3])([0-5]\d)(?!\d)""")

    /** Wörter, die überwiegend aus Ziffern bestehen, von typischen Lesefehlern befreien. */
    private fun clean(s: String): String = s.split(' ').joinToString(" ") { tok ->
        val digits = tok.count { it.isDigit() }
        val alnum = tok.count { it.isLetterOrDigit() }
        if (digits > 0 && digits * 2 >= alnum) tok.map { map[it] ?: it }.joinToString("") else tok
    }

    fun parseText(raw: String): Found {
        val buf = StringBuilder(clean(raw))
        fun blank(r: IntRange) { for (i in r) buf.setCharAt(i, ' ') }
        val dates = ArrayList<Pair<Int, LocalDate>>()
        val times = ArrayList<Pair<Int, LocalTime>>()
        val today = LocalDate.now()

        for (m in reDate.findAll(buf.toString())) {
            val y = m.groupValues[3].toInt().let { if (m.groupValues[3].length == 2) 2000 + it else it }
            val d = runCatching { LocalDate.of(y, m.groupValues[2].toInt(), m.groupValues[1].toInt()) }.getOrNull()
            if (d != null && y in 1990..2100) { dates.add(m.range.first to d); blank(m.range) }
        }
        for (m in reDateNoYear.findAll(buf.toString())) {
            var d = runCatching { LocalDate.of(today.year, m.groupValues[2].toInt(), m.groupValues[1].toInt()) }.getOrNull()
            if (d != null && d.isAfter(today.plusDays(30))) d = d.minusYears(1)
            if (d != null) { dates.add(m.range.first to d); blank(m.range) }
        }
        for (m in reTime.findAll(buf.toString())) {
            times.add(m.range.first to LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt()))
            blank(m.range)
        }
        for (m in reTime4.findAll(buf.toString())) {
            times.add(m.range.first to LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt()))
        }
        return Found(dates, times)
    }
}
