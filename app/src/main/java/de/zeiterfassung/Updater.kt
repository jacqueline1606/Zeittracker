package de.zeiterfassung

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Infos zur neuesten Version aus apk/version.json im Repo. */
data class UpdateInfo(val versionCode: Long, val versionName: String, val notes: String)

/**
 * Prüft beim Öffnen der App (höchstens alle 6 Stunden) bzw. auf Knopfdruck,
 * ob auf GitHub eine neuere Version liegt. Es wird nur eine kleine Textdatei gelesen –
 * kein Hintergrunddienst, nichts läuft, wenn die App zu ist.
 */
object Updater {
    private const val BASE = "https://raw.githubusercontent.com/jacqueline1606/Zeittracker/zeiterfassung/apk/"
    const val APK_URL = "https://github.com/jacqueline1606/Zeittracker/raw/zeiterfassung/apk/Zeiterfassung.apk"
    private const val INTERVAL_MS = 6 * 60 * 60 * 1000L

    private fun sp(ctx: Context) = ctx.getSharedPreferences("update", Context.MODE_PRIVATE)

    @Suppress("DEPRECATION")
    fun installedCode(ctx: Context): Long {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
    }

    fun installedName(ctx: Context): String =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"

    /** Zuletzt gefundenes Update (auch ohne erneuten Abruf), falls neuer als installiert. */
    fun cached(ctx: Context): UpdateInfo? {
        val p = sp(ctx)
        val code = p.getLong("code", 0L)
        if (code <= installedCode(ctx)) return null
        return UpdateInfo(code, p.getString("name", "") ?: "", p.getString("notes", "") ?: "")
    }

    /**
     * [force] = true: sofort prüfen (Knopf). Ergebnis auf dem UI-Thread:
     * UpdateInfo bei neuerer Version, null wenn aktuell, Exception bei Fehler.
     */
    fun check(ctx: Context, force: Boolean, cb: (Result<UpdateInfo?>) -> Unit) {
        val app = ctx.applicationContext
        val p = sp(app)
        if (!force && System.currentTimeMillis() - p.getLong("checked", 0L) < INTERVAL_MS) {
            cb(Result.success(cached(app)))
            return
        }
        val main = Handler(Looper.getMainLooper())
        Thread {
            val result = runCatching {
                val conn = (URL(BASE + "version.json?t=" + System.currentTimeMillis()).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8000
                    readTimeout = 8000
                    useCaches = false
                }
                try {
                    if (conn.responseCode != 200) {
                        throw IllegalStateException(
                            if (conn.responseCode == 404) "Update-Info nicht erreichbar (Repo privat?)"
                            else "Server antwortet mit ${conn.responseCode}"
                        )
                    }
                    val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    UpdateInfo(json.getLong("versionCode"), json.optString("versionName"), json.optString("notes"))
                } finally {
                    conn.disconnect()
                }
            }.map { info ->
                p.edit()
                    .putLong("checked", System.currentTimeMillis())
                    .putLong("code", info.versionCode)
                    .putString("name", info.versionName)
                    .putString("notes", info.notes)
                    .apply()
                if (info.versionCode > installedCode(app)) info else null
            }
            main.post { cb(result) }
        }.start()
    }

    /** Abschnitt aus changelog.txt für eine Version ("1.11"). */
    fun changelog(ctx: Context, versionName: String): String? = runCatching {
        val text = ctx.assets.open("changelog.txt").bufferedReader().use { it.readText() }
        text.split(Regex("\\n\\s*\\n")).map { it.trim() }
            .firstOrNull { it.lineSequence().firstOrNull()?.trim() == versionName }
            ?.lineSequence()?.drop(1)?.joinToString("\n")
    }.getOrNull()

    /** true genau einmal nach einem Update (nicht bei Erstinstallation). */
    fun justUpdated(ctx: Context): Boolean {
        val p = sp(ctx)
        val seen = p.getLong("seen", 0L)
        val now = installedCode(ctx)
        if (seen == now) return false
        p.edit().putLong("seen", now).apply()
        return seen != 0L
    }
}
