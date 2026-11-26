package de.zeiterfassung

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.LocalDate

/** Ein einzelner Stempel: Zeitpunkt + Ein/Aus. Mehr wird nicht gespeichert. */
data class Stamp(val id: Long, val ts: Long, val type: Int) {
    companion object {
        const val OUT = 0
        const val IN = 1
    }
}

class Db private constructor(ctx: Context) :
    SQLiteOpenHelper(ctx, "zeiterfassung.db", null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE stamps (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, type INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX idx_stamps_ts ON stamps(ts)")
        // Tage, an denen die automatische Pause deaktiviert ist (yyyy-MM-dd)
        db.execSQL("CREATE TABLE no_pause (day TEXT PRIMARY KEY)")
        createAbsences(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createAbsences(db)
    }

    /** Urlaub / halber Urlaub / Gleitzeittag – höchstens ein Eintrag pro Tag. */
    private fun createAbsences(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS absences (day TEXT PRIMARY KEY, type INTEGER NOT NULL)")
    }

    fun absences(): Map<LocalDate, Int> =
        readableDatabase.rawQuery("SELECT day, type FROM absences", null).use { c ->
            val map = HashMap<LocalDate, Int>()
            while (c.moveToNext()) map[LocalDate.parse(c.getString(0))] = c.getInt(1)
            map
        }

    fun setAbsence(days: Collection<LocalDate>, type: Int) {
        val w = writableDatabase
        w.beginTransaction()
        try {
            for (d in days) {
                if (type == Absence.NONE) {
                    w.delete("absences", "day=?", arrayOf(d.toString()))
                } else {
                    w.insertWithOnConflict(
                        "absences", null,
                        ContentValues().apply { put("day", d.toString()); put("type", type) },
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                }
            }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
    }

    fun add(ts: Long, type: Int): Long =
        writableDatabase.insert("stamps", null, values(ts, type))

    fun update(id: Long, ts: Long, type: Int) {
        writableDatabase.update("stamps", values(ts, type), "id=?", arrayOf(id.toString()))
    }

    fun delete(id: Long) {
        writableDatabase.delete("stamps", "id=?", arrayOf(id.toString()))
    }

    fun all(): List<Stamp> =
        readableDatabase.rawQuery("SELECT id, ts, type FROM stamps ORDER BY ts, id", null).use { c ->
            val list = ArrayList<Stamp>(c.count)
            while (c.moveToNext()) list.add(Stamp(c.getLong(0), c.getLong(1), c.getInt(2)))
            list
        }

    /** Import in einer Transaktion: erst [deleteIds] löschen, dann [stamps] (ts, type) einfügen. */
    fun importStamps(deleteIds: Collection<Long>, stamps: List<Pair<Long, Int>>) {
        val w = writableDatabase
        w.beginTransaction()
        try {
            deleteIds.forEach { w.delete("stamps", "id=?", arrayOf(it.toString())) }
            stamps.forEach { (ts, type) -> w.insert("stamps", null, values(ts, type)) }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
    }

    fun last(): Stamp? =
        readableDatabase.rawQuery("SELECT id, ts, type FROM stamps ORDER BY ts DESC, id DESC LIMIT 1", null).use { c ->
            if (c.moveToFirst()) Stamp(c.getLong(0), c.getLong(1), c.getInt(2)) else null
        }

    fun isPauseDisabled(day: LocalDate): Boolean =
        readableDatabase.rawQuery("SELECT 1 FROM no_pause WHERE day=?", arrayOf(day.toString())).use { it.moveToFirst() }

    fun setPauseDisabled(day: LocalDate, disabled: Boolean) {
        if (disabled) {
            writableDatabase.insertWithOnConflict(
                "no_pause", null, ContentValues().apply { put("day", day.toString()) },
                SQLiteDatabase.CONFLICT_IGNORE
            )
        } else {
            writableDatabase.delete("no_pause", "day=?", arrayOf(day.toString()))
        }
    }

    fun pauseDisabledDays(): Set<LocalDate> =
        readableDatabase.rawQuery("SELECT day FROM no_pause", null).use { c ->
            val set = HashSet<LocalDate>()
            while (c.moveToNext()) set.add(LocalDate.parse(c.getString(0)))
            set
        }

    private fun values(ts: Long, type: Int) = ContentValues().apply {
        put("ts", ts)
        put("type", type)
    }

    companion object {
        @Volatile
        private var instance: Db? = null

        fun get(ctx: Context): Db =
            instance ?: synchronized(this) {
                instance ?: Db(ctx.applicationContext).also { instance = it }
            }
    }
}
