# Zeiterfassung (Android)

Einfache Stempeluhr: Knopf drücken → Zeitstempel wird gespeichert. Kein Hintergrunddienst, kein Timer, nichts zählt hoch.

## Installieren
1. Ordner in **Android Studio** öffnen (File → Open → Ordner `Zeiterfassung`).
2. Gradle-Sync abwarten (lädt Android-Plugin und SDK 35 einmalig herunter).
3. Handy per USB (Entwicklermodus + USB-Debugging) anschließen → ▶ **Run**.
   Oder: Build → Build App Bundle(s)/APK(s) → Build APK(s) → APK aufs Handy kopieren und installieren.

Voraussetzung: Android 8.0 oder neuer.

## Funktionen
- **Grün = Einstempeln, Rot = Ausstempeln** – in der App und im Widget.
- **Widget** „Stempeluhr“: lange auf den Homescreen drücken → Widgets → Zeiterfassung. Zeigt den letzten Stempel; Tipp auf den Text öffnet die App.
- **Manuell eintragen**: ganze Arbeitszeit (Beginn + Ende) oder einzelne Ein-/Aus-Stempel, beliebiges Datum.
- **Bearbeiten**: Tag im Verlauf antippen → Stempel antippen → Uhrzeit/Datum ändern, Ein↔Aus tauschen, löschen.
- **Automatische Pause**: mehr als 6 h → 30 min, mehr als 9 h → 45 min.
  Selbst gestempelte Pausen (Aus … Ein) werden angerechnet, es wird also nicht doppelt abgezogen.
- **Pause abschalten**: Knopf „Auto-Pause heute“ auf dem Startbildschirm, für andere Tage der Schalter im Tagesdetail.
- **CSV-Export**: dieser Monat / letzter Monat / alles. Semikolon-getrennt mit UTF-8-BOM, öffnet sich direkt in Excel.
  Spalten: Datum; Wochentag; Beginn; Ende; Brutto; Pause gestempelt; Pause automatisch; Netto; Netto dezimal; Auto-Pause deaktiviert; Stempel – plus eine Summenzeile.

## Regeln der Auswertung
- Ein + Aus ergeben einen Arbeitsblock. Doppeltes „Ein“ oder „Aus“ ohne Gegenstück wird ignoriert (bleibt aber sichtbar zum Korrigieren).
- Schichten über Mitternacht zählen zum Tag des Einstempelns.
- Ein noch offener Block (eingestempelt, nicht ausgestempelt) wird erst nach dem Ausstempeln gezählt.

Daten liegen lokal in einer SQLite-Datenbank auf dem Gerät.
