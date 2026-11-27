package de.zeiterfassung

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.max

/** Ergebnis der Texterkennung: Zeilen als Zellen + Rohtext (für Hinweise). */
data class Scan(val rows: List<List<Cell>>, val rawText: String)

/**
 * Foto eines Stundenzettels → Tabellenzeilen.
 * Die Texterkennung (Google ML Kit) läuft vollständig auf dem Gerät.
 * Wörter werden anhand ihrer Höhe im Bild zu Zeilen gruppiert und von links nach rechts sortiert;
 * danach greift dieselbe Erkennung wie beim CSV-Import (erstes Datum + zwei Uhrzeiten pro Zeile).
 */
object PhotoImport {

    fun recognize(ctx: Context, uri: Uri, cb: (Result<Scan>) -> Unit) {
        val image = try {
            InputImage.fromFilePath(ctx, uri) // berücksichtigt die Drehung des Fotos
        } catch (e: Exception) {
            cb(Result.failure(IllegalArgumentException("Foto konnte nicht geladen werden: ${e.message}")))
            return
        }
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        recognizer.process(image)
            .addOnSuccessListener { text ->
                cb(Result.success(Scan(rows(text), text.text)))
                recognizer.close()
            }
            .addOnFailureListener { e ->
                cb(Result.failure(e))
                recognizer.close()
            }
    }

    private class Word(val text: String, val cy: Float, val h: Float, val left: Float)

    private fun rows(t: Text): List<List<Cell>> {
        val words = ArrayList<Word>()
        for (block in t.textBlocks) for (line in block.lines) for (el in line.elements) {
            val r = el.boundingBox ?: continue
            words.add(Word(el.text, r.exactCenterY(), r.height().toFloat(), r.left.toFloat()))
        }
        if (words.isEmpty()) return emptyList()

        // Zu Zeilen gruppieren: gleiche Höhe im Bild (Toleranz ~ halbe Zeichenhöhe)
        words.sortBy { it.cy }
        val lines = ArrayList<MutableList<Word>>()
        for (w in words) {
            val cur = lines.lastOrNull()
            if (cur != null) {
                val cy = cur.map { it.cy }.average().toFloat()
                val h = cur.map { it.h }.average().toFloat()
                if (abs(w.cy - cy) < max(h, w.h) * 0.6f) { cur.add(w); continue }
            }
            lines.add(mutableListOf(w))
        }
        return lines.map { line ->
            line.sortedBy { it.left }
                .flatMap { split(clean(it.text)) }
                .map { Cell(it) }
        }
    }

    private val isoDate = Regex("""^\d{4}-\d{1,2}-\d{1,2}$""")
    private val noYear = Regex("""^(\d{1,2})\.(\d{1,2})\.$""")

    /** Typische Lesefehler in Zahlen korrigieren (O→0, l/I→1 …) und Datum ohne Jahr ergänzen. */
    private fun clean(raw: String): String {
        var s = raw.trim().trimEnd(',', ';')
        val digits = s.count { it.isDigit() }
        if (digits > 0 && digits * 2 >= s.count { it.isLetterOrDigit() }) {
            s = s.map {
                when (it) {
                    'O', 'o', 'D' -> '0'
                    'l', 'I', '|', 'i' -> '1'
                    'S' -> '5'
                    'B' -> '8'
                    else -> it
                }
            }.joinToString("")
        }
        noYear.matchEntire(s)?.let { m ->
            val today = LocalDate.now()
            val d = m.groupValues[1].toInt()
            val mo = m.groupValues[2].toInt()
            var year = today.year
            runCatching { if (LocalDate.of(year, mo, d).isAfter(today.plusDays(30))) year-- }
            s = "$d.$mo.$year"
        }
        return s
    }

    /** "8:00-16:30" → ["8:00", "16:30"] (ISO-Datum bleibt zusammen). */
    private fun split(s: String): List<String> {
        if (s.isEmpty()) return emptyList()
        if (isoDate.matches(s)) return listOf(s)
        return s.split('-', '–', '—').map { it.trim() }.filter { it.isNotEmpty() }
    }
}
